package com.example.ftp

import android.net.Uri

data class FtpConnectionConfig(
    val host: String = "",
    val port: Int = DEFAULT_FTP_PORT,
    val username: String = "",
    val password: String = "",
    val passiveMode: Boolean = true
) {
    val effectiveUsername: String
        get() = username.trim().ifBlank { ANONYMOUS_USER }

    val isAnonymous: Boolean
        get() = username.trim().isEmpty()

    companion object {
        const val DEFAULT_FTP_PORT = 21
        const val ANONYMOUS_USER = "anonymous"
    }
}

data class FtpRemoteEntry(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val timestampMs: Long? = null
)

enum class FtpErrorKind {
    INVALID_HOST,
    INVALID_PORT,
    TIMEOUT,
    CONNECTION_REFUSED,
    UNKNOWN_HOST,
    LOGIN_FAILED,
    IO_ERROR
}

sealed interface FtpConnectionStatus {
    data object Disconnected : FtpConnectionStatus
    data object Connecting : FtpConnectionStatus
    data class Connected(
        val host: String,
        val port: Int,
        val username: String,
        val passiveMode: Boolean
    ) : FtpConnectionStatus

    data class Error(
        val kind: FtpErrorKind,
        val detail: String? = null
    ) : FtpConnectionStatus
}

enum class FtpTransferDirection {
    UPLOAD,
    DOWNLOAD
}

data class FtpTransferProgress(
    val direction: FtpTransferDirection,
    val fileName: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val isCancelling: Boolean = false
) {
    val fraction: Float?
        get() = if (totalBytes > 0L) {
            (bytesTransferred.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}

data class PendingFtpUpload(
    val uri: Uri,
    val fileName: String,
    val sizeBytes: Long
)

data class FtpUiState(
    val config: FtpConnectionConfig = FtpConnectionConfig(),
    val status: FtpConnectionStatus = FtpConnectionStatus.Disconnected,
    val currentPath: String = "/",
    val entries: List<FtpRemoteEntry> = emptyList(),
    val isLoadingDirectory: Boolean = false,
    val transfer: FtpTransferProgress? = null,
    val statusBannerMessage: String? = null,
    val statusBannerIsError: Boolean = false
) {
    val isConnected: Boolean
        get() = status is FtpConnectionStatus.Connected

    val isBusy: Boolean
        get() = status is FtpConnectionStatus.Connecting || isLoadingDirectory || transfer != null
}
