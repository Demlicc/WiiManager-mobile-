package com.example.cloud

import com.example.ftp.FtpConnectionConfig
import java.util.Locale

enum class CloudServerProtocol(val label: String, val defaultPort: Int) {
    FTP("FTP", 21),
    WEBDAV_HTTPS("WebDAV (HTTPS)", 443);

    companion object {
        fun fromStored(raw: String?): CloudServerProtocol =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: WEBDAV_HTTPS
    }
}

data class SavedCloudServer(
    val id: String,
    val name: String,
    val protocol: CloudServerProtocol,
    val hostOrUrl: String,
    val port: Int = protocol.defaultPort,
    val username: String = "",
    val password: String = "",
    val startPath: String = "/",
    val passiveMode: Boolean = true
) {
    val effectiveUsername: String
        get() = username.trim().ifBlank {
            if (protocol == CloudServerProtocol.FTP) FtpConnectionConfig.ANONYMOUS_USER else ""
        }
}

data class LinkedCloudSafFolder(
    val id: String,
    val displayName: String,
    val treeUriString: String
)

enum class RemoteSourceKind {
    SAF_CLOUD,
    WEBDAV_HTTPS,
    FTP
}

data class RemoteBrowserFile(
    val id: String,
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val sourceKind: RemoteSourceKind,
    val safUriString: String? = null,
    val downloadUrl: String? = null
) {
    val isSupportedGameOrRom: Boolean
        get() = !isDirectory && CloudSupportedExtensions.isSupported(name)
}

data class CloudDownloadProgress(
    val fileName: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val isCancelling: Boolean = false
) {
    val fraction: Float?
        get() = if (totalBytes > 0L) {
            (bytesDownloaded.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}

sealed interface CloudStorageCheckResult {
    data class EnoughSpace(val availableBytes: Long, val requiredBytes: Long) : CloudStorageCheckResult
    data class InsufficientSpace(val availableBytes: Long, val requiredBytes: Long) : CloudStorageCheckResult
}

object CloudSupportedExtensions {
    val SUPPORTED_EXTENSIONS: Set<String> = setOf(
        ".rvz", ".wia", ".iso", ".wbfs", ".wbf1",
        ".gcz", ".gcm", ".zip", ".7z",
        ".n64", ".z64", ".sfc"
    )

    fun isSupported(fileName: String): Boolean {
        val lower = fileName.trim().lowercase(Locale.US)
        return SUPPORTED_EXTENSIONS.any { lower.endsWith(it) }
    }
}
