package com.example.model

enum class JobOperationType(val label: String) {
    TRANSFER_ORGANIZED("Transfer to Drive"),
    COPY_RAW_UNMODIFIED("1:1 Kopie (unverändert)"),
    CONVERT_ISO_TO_WBFS("ISO → WBFS"),
    CONVERT_WBFS_TO_ISO("WBFS → ISO"),
    CONVERT_ISO_TO_CISO("ISO → CISO"),
    CONVERT_CISO_TO_ISO("CISO → ISO"),
    CONVERT_CISO_TO_WBFS("CISO → WBFS"),
    CONVERT_RVZ_TO_ISO("RVZ / WIA → ISO"),
    CONVERT_RVZ_TO_WBFS("RVZ / WIA → WBFS"),
    CONVERT_GCM_TO_ISO("GCM → ISO (Nintendont)"),
    TRANSFER_RETRO_ROM("Retro ROM → Emulator"),
    EXTRACT_RETRO_ZIP("Archiv entpacken → Emulator"),
    SPLIT_FILE("Split Image"),
    MERGE_PARTS("Merge Split Parts"),
    VERIFY_INTEGRITY("Verify & Hash"),
    RENAME_NORMALIZE("Normalize Name"),
    NATIVE_TRANSCODE("GCZ / Native Encoder"),
    HOMEBREW_INSTALL("Homebrew / .wii Download"),
    WIILOAD_SEND("Wiiload (TCP 4299)"),
    WAD_SPLIT("WAD Split"),
    WAD_MERGE("WAD Merge"),
    WAD_UNPACK("WAD Unpack Contents"),
    WAD_PACK("WAD Pack Contents"),
    CHEAT_EXPORT("Cheat .gct Export")
}

enum class JobStatus(val label: String, val isTerminal: Boolean) {
    QUEUED("Queued", false),
    RUNNING("Running", false),
    COMPLETED("Completed", true),
    FAILED("Failed", true),
    CANCELLED("Cancelled", true)
}

data class BackupJob(
    val id: String,
    val title: String,
    val gameId: String,
    val operation: JobOperationType,
    val sourceSummary: String,
    val targetSummary: String,
    val status: JobStatus = JobStatus.QUEUED,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Double = 0.0,
    val etaSeconds: Long? = null,
    val currentFileName: String = "",
    val stageDescription: String = "",
    val errorMessage: String? = null,
    val resultSummary: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val finishedAtMillis: Long? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (bytesProcessed.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
}

enum class LogSeverity(val label: String) {
    INFO("INFO"),
    SUCCESS("OK"),
    WARNING("WARN"),
    ERROR("ERR")
}

data class LogEntry(
    val id: Long,
    val timestampMillis: Long,
    val severity: LogSeverity,
    val tag: String,
    val message: String,
    val detail: String? = null
)
