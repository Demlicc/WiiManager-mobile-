package com.example.model

enum class StorageSourceType(val label: String, val shortBadge: String) {
    INTERNAL("Interner Speicher", "INTERN"),
    USB_SD("USB / SD-Karte", "USB / SD")
}

data class MountedFolder(
    val uriString: String,
    val displayName: String,
    val addedAtMillis: Long = System.currentTimeMillis(),
    val sourceType: StorageSourceType = StorageSourceType.INTERNAL
)

data class AppSettings(
    val mountedFolders: List<MountedFolder> = emptyList(),
    val targetDriveUri: String? = null,
    val targetDriveName: String? = null,
    val defaultSplitPreset: SplitPreset = SplitPreset.FAT32_4GB,
    val customSplitSizeMb: Int = 2048,
    val scrubEmptyBlocksOnWbfs: Boolean = true,
    val scrubUpdatePartitions: Boolean = false,
    val wbfsSectorShift: Int = 21, // 1 << 21 = 2 MiB (Single Layer standard)
    val ioBufferSizeKb: Int = 4096, // 4 MiB high-throughput streaming buffer
    val defaultConvertWiiIsoToWbfs: Boolean = true,
    val defaultVerifyAfterTransfer: Boolean = false,
    val hasSeenOnboarding: Boolean = false
) {
    fun resolveMaxSplitBytes(): Long {
        return when (defaultSplitPreset) {
            SplitPreset.CUSTOM -> {
                val raw = customSplitSizeMb.coerceAtLeast(64).toLong() * 1024L * 1024L
                // Align to 32 KiB boundary for FAT32/WBFS cluster friendliness
                (raw / 32768L) * 32768L
            }
            else -> defaultSplitPreset.maxBytes
        }
    }
}
