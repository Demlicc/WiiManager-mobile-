package com.example.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RawRes
import com.example.R
import com.example.model.LogSeverity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * Pure shuffled-bag playlist helper that plays every track in random order before reshuffling,
 * starts on a random track, and never repeats the same track twice in a row when 2+ tracks exist.
 */
class ShuffledTrackPlaylist<T>(
    tracks: List<T>,
    private val random: Random = Random.Default
) {
    private val uniqueTracks: List<T> = tracks.distinct()
    private val queue: ArrayDeque<T> = ArrayDeque()

    var lastPlayed: T? = null
        private set

    val size: Int
        get() = uniqueTracks.size

    val isEmpty: Boolean
        get() = uniqueTracks.isEmpty()

    fun nextTrack(): T? {
        if (uniqueTracks.isEmpty()) return null
        if (uniqueTracks.size == 1) {
            val single = uniqueTracks[0]
            lastPlayed = single
            return single
        }
        if (queue.isEmpty()) {
            val shuffled = uniqueTracks.shuffled(random).toMutableList()
            val previous = lastPlayed
            if (previous != null && shuffled.first() == previous) {
                val swapIndex = random.nextInt(1, shuffled.size)
                val first = shuffled[0]
                shuffled[0] = shuffled[swapIndex]
                shuffled[swapIndex] = first
            }
            shuffled.forEach { queue.addLast(it) }
        }
        val next = queue.removeFirst()
        lastPlayed = next
        return next
    }
}

/**
 * Manages optional ambient background music automatically discovered from `res/raw/bgm_*`.
 *
 * - Loads persisted enabled/volume state synchronously from [SharedPreferences] before first start
 *   and re-checks on every `ON_RESUME` to prevent Compose/lifecycle race conditions.
 * - Requests proper Android audio focus ([AudioFocusRequest] on API 26+, legacy API on 24–25),
 *   ducks smoothly on transient system sounds, pauses cleanly on external music playback, and
 *   schedules a single delayed retry if audio focus or mixer readiness is transiently unavailable
 *   during cold app launch.
 * - Safely guards all [MediaPlayer] state transitions (`isPrepared`, `OnErrorListener`, stalled
 *   `prepareAsync` recovery) and never disables `KEY_BGM_ENABLED` on transient playback errors.
 */
class BackgroundMusicManager internal constructor(
    context: Context,
    trackResIds: List<Int>,
    random: Random = Random.Default,
    private val retryDelayMs: Long = STARTUP_RETRY_DELAY_MS,
    private val prepareTimeoutMs: Long = PREPARE_STALL_TIMEOUT_MS,
    private val externalMusicCheck: (() -> Boolean)? = null,
    private val audioFocusRequester: (() -> Int)? = null,
    private val playerFactory: (() -> MediaPlayer)? = null
) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val playlist = ShuffledTrackPlaylist(trackResIds, random)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isEnabled = MutableStateFlow(readEnabledSync())
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    private val _volume = MutableStateFlow(readVolumeSync())
    val volume: StateFlow<Float> = _volume.asStateFlow()

    val trackCount: Int
        get() = playlist.size

    val hasTracks: Boolean
        get() = !playlist.isEmpty

    @Volatile
    private var logCallback: ((LogSeverity, String) -> Unit)? = null
    private val bufferedStartupLogs = ArrayDeque<Pair<LogSeverity, String>>()

    private var mediaPlayer: MediaPlayer? = null
    private var isPrepared: Boolean = false
    private var isPaused: Boolean = false
    private var isAppInForeground: Boolean = false
    private var playbackToken: Long = 0L
    private var prepareStartedAtMs: Long = 0L

    private var hasAudioFocus: Boolean = false
    private var isDucked: Boolean = false
    private var resumeOnFocusGain: Boolean = false
    private var retryAttemptedThisResume: Boolean = false
    private var pendingRetryRunnable: Runnable? = null

    private val mediaAudioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        handleAudioFocusChange(focusChange)
    }

    private var activeFocusRequest: AudioFocusRequest? = null

    @Synchronized
    fun setLogCallback(callback: ((LogSeverity, String) -> Unit)?) {
        logCallback = callback
        if (callback != null && bufferedStartupLogs.isNotEmpty()) {
            while (bufferedStartupLogs.isNotEmpty()) {
                val (sev, msg) = bufferedStartupLogs.removeFirst()
                runCatching { callback(sev, msg) }
            }
        }
    }

    @Synchronized
    fun onAppResume() {
        isAppInForeground = true
        retryAttemptedThisResume = false
        cancelPendingRetry()
        // Re-read synchronously from SharedPreferences so cold start / ON_RESUME never misses enabled state
        syncStateFromPreferences()
        if (_isEnabled.value) {
            startOrResumeIfAllowed(allowDelayedRetry = true)
        }
    }

    @Synchronized
    fun onAppPause() {
        isAppInForeground = false
        cancelPendingRetry()
        resumeOnFocusGain = false
        pausePlayback()
        abandonAudioFocus()
    }

    @Synchronized
    fun onAppStop() {
        isAppInForeground = false
        cancelPendingRetry()
        resumeOnFocusGain = false
        pausePlayback()
        abandonAudioFocus()
    }

    @Synchronized
    fun onAppDestroy(isFinishing: Boolean) {
        if (isFinishing) {
            isAppInForeground = false
            cancelPendingRetry()
            resumeOnFocusGain = false
            releasePlayer()
            abandonAudioFocus()
        }
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BGM_ENABLED, enabled).apply()
        _isEnabled.value = enabled
        cancelPendingRetry()
        if (enabled) {
            retryAttemptedThisResume = false
            resumeOnFocusGain = false
            if (isAppInForeground) {
                startOrResumeIfAllowed(allowDelayedRetry = true)
            }
        } else {
            resumeOnFocusGain = false
            releasePlayer()
            abandonAudioFocus()
        }
    }

    @Synchronized
    fun setVolume(volume: Float) {
        val clamped = clampVolume(volume)
        prefs.edit().putFloat(KEY_BGM_VOLUME, clamped).apply()
        _volume.value = clamped
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            val effective = if (isDucked) clamped * DUCK_VOLUME_FACTOR else clamped
            runCatching { mp.setVolume(effective, effective) }
        }
    }

    @Synchronized
    fun release() {
        isAppInForeground = false
        cancelPendingRetry()
        resumeOnFocusGain = false
        releasePlayer()
        abandonAudioFocus()
    }

    private fun readEnabledSync(): Boolean =
        prefs.getBoolean(KEY_BGM_ENABLED, DEFAULT_ENABLED)

    private fun readVolumeSync(): Float =
        clampVolume(prefs.getFloat(KEY_BGM_VOLUME, DEFAULT_VOLUME))

    private fun syncStateFromPreferences() {
        val storedEnabled = readEnabledSync()
        if (_isEnabled.value != storedEnabled) {
            _isEnabled.value = storedEnabled
        }
        val storedVolume = readVolumeSync()
        if (_volume.value != storedVolume) {
            _volume.value = storedVolume
        }
    }

    private fun startOrResumeIfAllowed(allowDelayedRetry: Boolean) {
        if (!_isEnabled.value || !isAppInForeground || playlist.isEmpty) return

        val existing = mediaPlayer
        if (existing != null) {
            if (isPlayerPlayingSafely(existing)) {
                val vol = effectiveVolume()
                runCatching { existing.setVolume(vol, vol) }
                return
            }
            if (isPrepared) {
                if (isExternalMusicActive()) {
                    handleDeferredStart("External audio active on resume", allowDelayedRetry)
                    return
                }
                if (!ensureAudioFocus(allowDelayedRetry)) return
                val vol = effectiveVolume()
                val resumed = runCatching {
                    existing.setVolume(vol, vol)
                    existing.start()
                    isPaused = false
                    resumeOnFocusGain = false
                }
                if (resumed.isSuccess) return
                emitLog(
                    LogSeverity.WARNING,
                    "MediaPlayer resume failed (${resumed.exceptionOrNull()?.javaClass?.simpleName ?: "error"}) — reinitializing player"
                )
                releasePlayer()
            } else {
                val elapsed = SystemClock.elapsedRealtime() - prepareStartedAtMs
                if (elapsed in 0..prepareTimeoutMs) {
                    // Async prepare is genuinely still in flight for the current foreground session.
                    return
                }
                emitLog(
                    LogSeverity.WARNING,
                    "Previous MediaPlayer prepare stalled (${elapsed}ms) — resetting and restarting"
                )
                releasePlayer()
            }
        }

        if (isExternalMusicActive()) {
            handleDeferredStart("External audio active at startup", allowDelayedRetry)
            return
        }
        if (!ensureAudioFocus(allowDelayedRetry)) return
        playNextTrack(retryOnError = true)
    }

    private fun ensureAudioFocus(allowDelayedRetry: Boolean): Boolean {
        if (hasAudioFocus) return true
        val result = requestAudioFocusInternal()
        return when (result) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                hasAudioFocus = true
                isDucked = false
                true
            }
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                hasAudioFocus = false
                resumeOnFocusGain = true
                handleDeferredStart("Audio focus delayed by system", allowDelayedRetry)
                false
            }
            else -> {
                hasAudioFocus = false
                handleDeferredStart("Audio focus request denied (code=$result)", allowDelayedRetry)
                false
            }
        }
    }

    private fun requestAudioFocusInternal(): Int {
        audioFocusRequester?.let { return it() }
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(mediaAudioAttributes)
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(audioFocusListener, mainHandler)
                    .build()
                activeFocusRequest = request
                audioManager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    audioFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
        }.getOrElse { err ->
            emitLog(LogSeverity.WARNING, "AudioFocus request exception: ${err.message ?: err.javaClass.simpleName}")
            AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus && activeFocusRequest == null) return
        hasAudioFocus = false
        isDucked = false
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(audioFocusListener)
            }
        }
    }

    @Synchronized
    internal fun handleAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                isDucked = false
                val mp = mediaPlayer
                if (mp != null && isPrepared && isPlayerPlayingSafely(mp)) {
                    val vol = _volume.value
                    runCatching { mp.setVolume(vol, vol) }
                } else if (_isEnabled.value && isAppInForeground && (resumeOnFocusGain || isPaused || mp == null)) {
                    resumeOnFocusGain = false
                    startOrResumeIfAllowed(allowDelayedRetry = false)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                isDucked = false
                if (_isEnabled.value && isAppInForeground) {
                    resumeOnFocusGain = true
                }
                pausePlayback()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                val mp = mediaPlayer
                if (mp != null && isPrepared && isPlayerPlayingSafely(mp)) {
                    val ducked = effectiveVolume()
                    runCatching { mp.setVolume(ducked, ducked) }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                isDucked = false
                resumeOnFocusGain = false
                cancelPendingRetry()
                pausePlayback()
            }
        }
    }

    private fun handleDeferredStart(reason: String, allowDelayedRetry: Boolean) {
        if (allowDelayedRetry && !retryAttemptedThisResume) {
            retryAttemptedThisResume = true
            emitLog(LogSeverity.INFO, "BGM start deferred ($reason) — scheduling retry in ${retryDelayMs}ms")
            scheduleDelayedRetry()
        } else {
            emitLog(LogSeverity.WARNING, "BGM start skipped ($reason)")
        }
    }

    private fun scheduleDelayedRetry() {
        cancelPendingRetry()
        val runnable = Runnable {
            synchronized(this) {
                pendingRetryRunnable = null
                if (!_isEnabled.value || !isAppInForeground) return@synchronized
                startOrResumeIfAllowed(allowDelayedRetry = false)
            }
        }
        pendingRetryRunnable = runnable
        mainHandler.postDelayed(runnable, retryDelayMs)
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun playNextTrack(retryOnError: Boolean) {
        releasePlayer()
        if (!_isEnabled.value || !isAppInForeground || playlist.isEmpty) return
        if (isExternalMusicActive()) {
            handleDeferredStart("External audio active before track prepare", allowDelayedRetry = retryOnError)
            return
        }

        @RawRes val resId = playlist.nextTrack() ?: return
        val token = ++playbackToken
        var player: MediaPlayer? = null
        val startResult = runCatching {
            val mp = playerFactory?.invoke() ?: MediaPlayer()
            player = mp
            mp.setAudioAttributes(mediaAudioAttributes)
            val afd = appContext.resources.openRawResourceFd(resId)
                ?: error("Raw audio resource not found: $resId")
            afd.use { descriptor ->
                mp.setDataSource(
                    descriptor.fileDescriptor,
                    descriptor.startOffset,
                    descriptor.length
                )
            }
            mp.isLooping = (playlist.size == 1)
            mp.setOnPreparedListener { prepared ->
                onPlayerPrepared(token, prepared)
            }
            mp.setOnCompletionListener { completed ->
                onTrackCompleted(token, completed)
            }
            mp.setOnErrorListener { _, what, extra ->
                onPlayerError(token, what, extra, retryOnError)
                true
            }
            mediaPlayer = mp
            isPrepared = false
            isPaused = false
            prepareStartedAtMs = SystemClock.elapsedRealtime()
            mp.prepareAsync()
        }

        if (startResult.isFailure) {
            val err = startResult.exceptionOrNull()
            emitLog(
                LogSeverity.WARNING,
                "BGM prepareAsync failed (${err?.javaClass?.simpleName}: ${err?.message ?: "unknown"})"
            )
            player?.let { safelyDisposePlayer(it) }
            if (mediaPlayer === player) {
                mediaPlayer = null
                isPrepared = false
                isPaused = false
                prepareStartedAtMs = 0L
            }
            if (retryOnError) {
                if (playlist.size > 1) {
                    playNextTrack(retryOnError = false)
                } else {
                    handleDeferredStart("MediaPlayer init error", allowDelayedRetry = true)
                }
            }
        }
    }

    @Synchronized
    private fun onPlayerPrepared(token: Long, preparedPlayer: MediaPlayer) {
        if (token != playbackToken || mediaPlayer !== preparedPlayer ||
            !_isEnabled.value || !isAppInForeground
        ) {
            safelyDisposePlayer(preparedPlayer)
            if (mediaPlayer === preparedPlayer) {
                mediaPlayer = null
                isPrepared = false
                isPaused = false
                prepareStartedAtMs = 0L
            }
            return
        }
        isPrepared = true
        if (isExternalMusicActive()) {
            isPaused = true
            handleDeferredStart("External audio became active before start", allowDelayedRetry = true)
            return
        }
        if (!ensureAudioFocus(allowDelayedRetry = true)) {
            isPaused = true
            return
        }
        val vol = effectiveVolume()
        val started = runCatching {
            preparedPlayer.setVolume(vol, vol)
            preparedPlayer.start()
            isPaused = false
            resumeOnFocusGain = false
        }
        if (started.isFailure) {
            val err = started.exceptionOrNull()
            emitLog(
                LogSeverity.WARNING,
                "BGM MediaPlayer.start() failed (${err?.javaClass?.simpleName}: ${err?.message ?: "unknown"})"
            )
            releasePlayer()
            handleDeferredStart("MediaPlayer.start() failed", allowDelayedRetry = true)
        }
    }

    @Synchronized
    private fun onTrackCompleted(token: Long, completedPlayer: MediaPlayer) {
        if (token != playbackToken || mediaPlayer !== completedPlayer) return
        if (playlist.size <= 1) return
        if (_isEnabled.value && isAppInForeground) {
            playNextTrack(retryOnError = true)
        } else {
            releasePlayer()
        }
    }

    @Synchronized
    private fun onPlayerError(token: Long, what: Int, extra: Int, retryOnError: Boolean) {
        if (token != playbackToken) return
        emitLog(LogSeverity.WARNING, "BGM MediaPlayer error (what=$what, extra=$extra) — resetting player")
        releasePlayer()
        // Never disable KEY_BGM_ENABLED on transient player errors; cleanly re-initialize instead
        if (retryOnError && _isEnabled.value && isAppInForeground) {
            if (playlist.size > 1) {
                playNextTrack(retryOnError = false)
            } else {
                handleDeferredStart("MediaPlayer error what=$what", allowDelayedRetry = true)
            }
        }
    }

    private fun pausePlayback() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) {
            releasePlayer()
            return
        }
        if (isPlayerPlayingSafely(mp)) {
            val pausedOk = runCatching {
                mp.pause()
                isPaused = true
            }.isSuccess
            if (!pausedOk) {
                releasePlayer()
            }
        } else {
            isPaused = true
        }
    }

    private fun releasePlayer() {
        playbackToken++
        val mp = mediaPlayer
        mediaPlayer = null
        isPrepared = false
        isPaused = false
        prepareStartedAtMs = 0L
        if (mp != null) {
            safelyDisposePlayer(mp)
        }
    }

    private fun effectiveVolume(): Float {
        val base = _volume.value
        return if (isDucked) base * DUCK_VOLUME_FACTOR else base
    }

    private fun isExternalMusicActive(): Boolean {
        val current = mediaPlayer
        if (current != null && isPlayerPlayingSafely(current)) return false
        externalMusicCheck?.let { return it() }
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        return runCatching { audioManager.isMusicActive }.getOrDefault(false)
    }

    private fun isPlayerPlayingSafely(mp: MediaPlayer): Boolean {
        return runCatching { mp.isPlaying }.getOrDefault(false)
    }

    private fun safelyDisposePlayer(mp: MediaPlayer) {
        runCatching {
            mp.setOnPreparedListener(null)
            mp.setOnCompletionListener(null)
            mp.setOnErrorListener(null)
        }
        runCatching {
            if (mp.isPlaying) {
                mp.stop()
            }
        }
        runCatching { mp.reset() }
        runCatching { mp.release() }
    }

    private fun emitLog(severity: LogSeverity, message: String) {
        val cb = logCallback
        if (cb != null) {
            runCatching { cb(severity, message) }
        } else {
            if (bufferedStartupLogs.size >= 8) {
                bufferedStartupLogs.removeFirst()
            }
            bufferedStartupLogs.addLast(severity to message)
        }
    }

    companion object {
        const val PREFS_NAME = "wii_manager_bgm_prefs"
        const val KEY_BGM_ENABLED = "bgm_enabled"
        const val KEY_BGM_VOLUME = "bgm_volume"
        const val DEFAULT_ENABLED = true
        const val DEFAULT_VOLUME = 0.15f
        const val BGM_PREFIX = "bgm_"
        private const val STARTUP_RETRY_DELAY_MS = 1_200L
        private const val PREPARE_STALL_TIMEOUT_MS = 4_000L
        private const val DUCK_VOLUME_FACTOR = 0.25f

        @Volatile
        private var instance: BackgroundMusicManager? = null

        fun getInstance(context: Context): BackgroundMusicManager {
            return instance ?: synchronized(this) {
                instance ?: BackgroundMusicManager(
                    context = context.applicationContext,
                    trackResIds = discoverBgmTrackResIds()
                ).also { instance = it }
            }
        }

        fun discoverBgmTrackResIds(rawClass: Class<*> = R.raw::class.java): List<Int> {
            return runCatching {
                rawClass.fields
                    .filter { field ->
                        field.name.startsWith(BGM_PREFIX) &&
                            (field.type == Int::class.javaPrimitiveType || field.type == Int::class.java)
                    }
                    .sortedBy { it.name }
                    .mapNotNull { field -> runCatching { field.getInt(null) }.getOrNull() }
                    .filter { it != 0 }
            }.getOrDefault(emptyList())
        }

        fun clampVolume(volume: Float): Float {
            return if (volume.isNaN()) DEFAULT_VOLUME else volume.coerceIn(0f, 1f)
        }
    }
}
