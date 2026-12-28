package com.example.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.annotation.RawRes
import com.example.R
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
 * - Picks a random initial track and shuffles through all discovered tracks without immediate repeats.
 * - Defaults to enabled (`true`) at 15% volume (`0.15f`) and persists settings via [SharedPreferences].
 * - Pauses automatically when the app leaves the foreground and respects external music playback
 *   ([AudioManager.isMusicActive]) so apps like Spotify are never interrupted.
 */
class BackgroundMusicManager internal constructor(
    context: Context,
    trackResIds: List<Int>,
    random: Random = Random.Default
) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val playlist = ShuffledTrackPlaylist(trackResIds, random)

    private val _isEnabled = MutableStateFlow(prefs.getBoolean(KEY_BGM_ENABLED, DEFAULT_ENABLED))
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    private val _volume = MutableStateFlow(
        clampVolume(prefs.getFloat(KEY_BGM_VOLUME, DEFAULT_VOLUME))
    )
    val volume: StateFlow<Float> = _volume.asStateFlow()

    val trackCount: Int
        get() = playlist.size

    val hasTracks: Boolean
        get() = !playlist.isEmpty

    private var mediaPlayer: MediaPlayer? = null
    private var isPrepared: Boolean = false
    private var isPaused: Boolean = false
    private var isAppInForeground: Boolean = false
    private var playbackToken: Long = 0L

    @Synchronized
    fun onAppResume() {
        isAppInForeground = true
        if (_isEnabled.value) {
            startOrResumeIfAllowed()
        }
    }

    @Synchronized
    fun onAppPause() {
        isAppInForeground = false
        pausePlayback()
    }

    @Synchronized
    fun onAppStop() {
        isAppInForeground = false
        pausePlayback()
    }

    @Synchronized
    fun onAppDestroy(isFinishing: Boolean) {
        if (isFinishing) {
            isAppInForeground = false
            releasePlayer()
        }
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BGM_ENABLED, enabled).apply()
        _isEnabled.value = enabled
        if (enabled) {
            if (isAppInForeground) {
                startOrResumeIfAllowed()
            }
        } else {
            releasePlayer()
        }
    }

    @Synchronized
    fun setVolume(volume: Float) {
        val clamped = clampVolume(volume)
        prefs.edit().putFloat(KEY_BGM_VOLUME, clamped).apply()
        _volume.value = clamped
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            runCatching { mp.setVolume(clamped, clamped) }
        }
    }

    @Synchronized
    fun release() {
        isAppInForeground = false
        releasePlayer()
    }

    private fun startOrResumeIfAllowed() {
        if (!_isEnabled.value || !isAppInForeground || playlist.isEmpty) return

        val existing = mediaPlayer
        if (existing != null) {
            if (isPlayerPlayingSafely(existing)) {
                val vol = _volume.value
                runCatching { existing.setVolume(vol, vol) }
                return
            }
            if (isPrepared && isPaused) {
                if (isExternalMusicActive()) return
                val vol = _volume.value
                val resumed = runCatching {
                    existing.setVolume(vol, vol)
                    existing.start()
                    isPaused = false
                }.isSuccess
                if (resumed) return
                releasePlayer()
            } else if (!isPrepared) {
                // Async prepare already in progress for the current foreground session.
                return
            }
        }

        if (isExternalMusicActive()) return
        playNextTrack(retryOnError = true)
    }

    private fun playNextTrack(retryOnError: Boolean) {
        releasePlayer()
        if (!_isEnabled.value || !isAppInForeground || playlist.isEmpty) return
        if (isExternalMusicActive()) return

        @RawRes val resId = playlist.nextTrack() ?: return
        val token = ++playbackToken
        var player: MediaPlayer? = null
        val started = runCatching {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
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
            mp.setOnErrorListener { _, _, _ ->
                onPlayerError(token, retryOnError)
                true
            }
            mediaPlayer = mp
            isPrepared = false
            isPaused = false
            mp.prepareAsync()
        }.isSuccess

        if (!started) {
            player?.let { safelyDisposePlayer(it) }
            if (mediaPlayer === player) {
                mediaPlayer = null
                isPrepared = false
                isPaused = false
            }
            if (retryOnError && playlist.size > 1) {
                playNextTrack(retryOnError = false)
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
            }
            return
        }
        isPrepared = true
        if (isExternalMusicActive()) {
            isPaused = true
            return
        }
        val vol = _volume.value
        val started = runCatching {
            preparedPlayer.setVolume(vol, vol)
            preparedPlayer.start()
            isPaused = false
        }.isSuccess
        if (!started) {
            releasePlayer()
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
    private fun onPlayerError(token: Long, retryOnError: Boolean) {
        if (token != playbackToken) return
        releasePlayer()
        if (retryOnError && playlist.size > 1 && _isEnabled.value && isAppInForeground) {
            playNextTrack(retryOnError = false)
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
        if (mp != null) {
            safelyDisposePlayer(mp)
        }
    }

    private fun isExternalMusicActive(): Boolean {
        val current = mediaPlayer
        if (current != null && isPlayerPlayingSafely(current)) return false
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

    companion object {
        const val PREFS_NAME = "wii_manager_bgm_prefs"
        const val KEY_BGM_ENABLED = "bgm_enabled"
        const val KEY_BGM_VOLUME = "bgm_volume"
        const val DEFAULT_ENABLED = true
        const val DEFAULT_VOLUME = 0.15f
        const val BGM_PREFIX = "bgm_"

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
