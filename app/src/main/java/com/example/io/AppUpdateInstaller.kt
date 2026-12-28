package com.example.io

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class UpdateCacheCleanupReport(
    val deletedFiles: Int,
    val freedBytes: Long
)

/**
 * Handles in-app GitHub Release APK downloads into cacheDir/wmm_updates/,
 * FileProvider installer launching (including Android 8+ unknown-sources check),
 * and automatic post-install / stale APK cleanup at app startup.
 */
object AppUpdateInstaller {

    const val UPDATES_CACHE_DIR_NAME = "wmm_updates"
    const val STALE_FILE_MAX_AGE_MS = 48L * 60L * 60L * 1000L // 48 hours

    private const val PREFS_NAME = "wmm_update_installer_prefs"
    private const val KEY_PENDING_APK_FILE = "pending_apk_file_name"
    private const val KEY_PENDING_VERSION = "pending_apk_version"
    private const val KEY_PENDING_VERSION_CODE = "pending_apk_version_code"
    private const val KEY_PENDING_TIMESTAMP_MS = "pending_apk_timestamp_ms"
    private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024

    private val versionInFilenameRegex = Regex("(?:^|[^0-9A-Za-z])v?(\\d+\\.\\d+(?:\\.\\d+)*)(?=[^0-9]|$)", RegexOption.IGNORE_CASE)

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun updatesCacheDir(context: Context): File = File(context.cacheDir, UPDATES_CACHE_DIR_NAME)

    fun sanitizeApkFileName(rawName: String): String {
        val base = rawName.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
        if (base.isBlank()) return ""
        return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
    }

    fun extractVersionFromFileName(fileName: String): String? {
        val match = versionInFilenameRegex.find(fileName) ?: return null
        return match.groupValues.getOrNull(1)?.takeIf { AppUpdateChecker.parseSemVer(it) != null }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun createManageUnknownAppSourcesIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    fun recordPendingInstall(
        context: Context,
        apkFileName: String,
        expectedVersion: String,
        expectedVersionCode: Int = -1,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_PENDING_APK_FILE, apkFileName)
            .putString(KEY_PENDING_VERSION, expectedVersion)
            .putInt(KEY_PENDING_VERSION_CODE, expectedVersionCode)
            .putLong(KEY_PENDING_TIMESTAMP_MS, timestampMs)
            .apply()
    }

    fun clearPendingInstall(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_PENDING_APK_FILE)
            .remove(KEY_PENDING_VERSION)
            .remove(KEY_PENDING_VERSION_CODE)
            .remove(KEY_PENDING_TIMESTAMP_MS)
            .apply()
    }

    /**
     * Streams the APK directly from GitHub's dynamic browser_download_url into cacheDir/wmm_updates/.
     * Clears older cached update APKs before starting the download.
     */
    suspend fun downloadUpdateApk(
        context: Context,
        updateInfo: AppUpdateInfo,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val downloadUrl = updateInfo.apkDownloadUrl
        if (!AppUpdateChecker.isSafeHttpsUrl(downloadUrl)) {
            return@withContext Result.failure(IllegalArgumentException("No valid HTTPS APK download URL"))
        }
        val safeFileName = sanitizeApkFileName(updateInfo.apkFileName)
        if (!AppUpdateChecker.isValidSignedApkAssetName(safeFileName)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid APK asset filename"))
        }

        val dir = updatesCacheDir(context)
        if (!dir.exists() && !dir.mkdirs()) {
            return@withContext Result.failure(IOException("Could not create update cache directory"))
        }

        // Delete any older APKs / partial downloads in wmm_updates before starting
        dir.listFiles()?.forEach { existing ->
            if (existing.isFile) {
                runCatching { existing.delete() }
            }
        }

        val tempFile = File(dir, "$safeFileName.part")
        val targetFile = File(dir, safeFileName)

        try {
            val request = Request.Builder()
                .url(downloadUrl!!.trim())
                .header("User-Agent", AppUpdateChecker.USER_AGENT)
                .header("Accept", "application/octet-stream")
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP ${response.code}"))
                }
                val body = response.body ?: return@withContext Result.failure(IOException("Empty APK body"))
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: updateInfo.apkSizeBytes.coerceAtLeast(0L)
                var totalRead = 0L
                var lastReportedMs = 0L
                val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            output.write(buffer, 0, read)
                            totalRead += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportedMs >= 100L || (totalBytes > 0L && totalRead >= totalBytes)) {
                                lastReportedMs = now
                                onProgress(totalRead, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                if (totalRead <= 4L || !hasZipMagicHeader(tempFile)) {
                    tempFile.delete()
                    return@withContext Result.failure(IOException("Downloaded file is not a valid APK archive"))
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(totalRead, if (totalBytes > 0L) totalBytes else totalRead)
                Result.success(targetFile)
            }
        } catch (ce: CancellationException) {
            runCatching { tempFile.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { tempFile.delete() }
            Result.failure(e)
        }
    }

    /**
     * Records expected version/filename in SharedPreferences and launches Android's package installer
     * using the app's FileProvider URI.
     */
    fun launchApkInstaller(
        context: Context,
        apkFile: File,
        updateInfo: AppUpdateInfo
    ): Boolean {
        if (!apkFile.exists() || !apkFile.isFile) return false
        val archiveVersionCode = readArchiveVersionCode(context, apkFile) ?: -1
        recordPendingInstall(
            context = context,
            apkFileName = apkFile.name,
            expectedVersion = updateInfo.tagName.ifBlank { updateInfo.displayVersion },
            expectedVersionCode = archiveVersionCode
        )
        return runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            true
        }.getOrDefault(false)
    }

    /**
     * Cleans cacheDir/wmm_updates/ on app startup:
     * - Deletes any cached APK whose version <= installed versionName/versionCode (update completed).
     * - Deletes any file older than 48 hours (stale / abandoned downloads).
     * - Deletes leftover .part temporary files at startup.
     */
    suspend fun cleanupCachedUpdateApks(
        context: Context,
        currentVersionName: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        nowMs: Long = System.currentTimeMillis()
    ): UpdateCacheCleanupReport = withContext(Dispatchers.IO) {
        val dir = updatesCacheDir(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pendingFile = prefs.getString(KEY_PENDING_APK_FILE, null)
        val pendingVersion = prefs.getString(KEY_PENDING_VERSION, null)
        val pendingVersionCode = prefs.getInt(KEY_PENDING_VERSION_CODE, -1)

        if (!dir.exists() || !dir.isDirectory) {
            if (!pendingFile.isNullOrBlank()) clearPendingInstall(context)
            return@withContext UpdateCacheCleanupReport(deletedFiles = 0, freedBytes = 0L)
        }

        val currentSemVer = AppUpdateChecker.parseSemVer(currentVersionName)
        var deletedCount = 0
        var freedBytes = 0L

        val files = dir.listFiles().orEmpty()
        for (file in files) {
            if (!file.isFile) continue
            val ageMs = (nowMs - file.lastModified()).coerceAtLeast(0L)
            val isStale = ageMs > STALE_FILE_MAX_AGE_MS
            val isLeftoverPart = file.name.endsWith(".part", ignoreCase = true)

            var isInstalledOrOlder = false
            if (!isStale && !isLeftoverPart && file.name.endsWith(".apk", ignoreCase = true)) {
                val candidateVersionStr = when {
                    pendingFile != null && file.name.equals(pendingFile, ignoreCase = true) && !pendingVersion.isNullOrBlank() ->
                        pendingVersion
                    else -> extractVersionFromFileName(file.name)
                }
                val candidateSemVer = candidateVersionStr?.let { AppUpdateChecker.parseSemVer(it) }
                if (candidateSemVer != null && currentSemVer != null &&
                    AppUpdateChecker.compareSemVer(candidateSemVer, currentSemVer) <= 0
                ) {
                    isInstalledOrOlder = true
                }

                if (!isInstalledOrOlder && pendingFile != null &&
                    file.name.equals(pendingFile, ignoreCase = true) &&
                    pendingVersionCode > 0 &&
                    pendingVersionCode <= currentVersionCode
                ) {
                    isInstalledOrOlder = true
                }

                if (!isInstalledOrOlder && candidateSemVer == null && hasZipMagicHeader(file)) {
                    val archiveInfo = readPackageArchiveInfo(context, file)
                    if (archiveInfo != null) {
                        val archiveCode = extractVersionCode(archiveInfo)
                        val archiveName = archiveInfo.versionName
                        val archiveSemVer = archiveName?.let { AppUpdateChecker.parseSemVer(it) }
                        if (archiveCode > 0L && archiveCode <= currentVersionCode.toLong()) {
                            isInstalledOrOlder = true
                        } else if (archiveSemVer != null && currentSemVer != null &&
                            AppUpdateChecker.compareSemVer(archiveSemVer, currentSemVer) <= 0
                        ) {
                            isInstalledOrOlder = true
                        }
                    }
                }
            }

            if (isStale || isLeftoverPart || isInstalledOrOlder) {
                val fileSize = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    deletedCount++
                    freedBytes += fileSize
                }
            }
        }

        if (!pendingFile.isNullOrBlank() && !File(dir, pendingFile).exists()) {
            clearPendingInstall(context)
        }

        UpdateCacheCleanupReport(deletedFiles = deletedCount, freedBytes = freedBytes)
    }

    private fun hasZipMagicHeader(file: File): Boolean {
        return runCatching {
            file.inputStream().use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                read == 4 &&
                    magic[0] == 0x50.toByte() &&
                    magic[1] == 0x4B.toByte() &&
                    magic[2] == 0x03.toByte() &&
                    magic[3] == 0x04.toByte()
            }
        }.getOrDefault(false)
    }

    private fun readArchiveVersionCode(context: Context, apkFile: File): Int? {
        val info = readPackageArchiveInfo(context, apkFile) ?: return null
        val code = extractVersionCode(info)
        return if (code in 1L..Int.MAX_VALUE.toLong()) code.toInt() else null
    }

    @Suppress("DEPRECATION")
    private fun readPackageArchiveInfo(context: Context, apkFile: File): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractVersionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }
}
