package com.example.model

data class DiscPart(
    val uriString: String,
    val fileName: String,
    val sizeBytes: Long,
    val partIndex: Int
)

enum class VerificationState(val label: String) {
    UNVERIFIED("Unverified"),
    HEADER_OK("Header Valid"),
    VERIFIED_FULL("Verified (Hash + Structure)"),
    WARNING("Incomplete / Warning"),
    CORRUPT("Corrupt / Invalid")
}

data class DiscVerificationReport(
    val isValid: Boolean,
    val headerValid: Boolean,
    val splitSetComplete: Boolean,
    val structureValid: Boolean,
    val crc32Hex: String?,
    val sha1Hex: String?,
    val bytesVerified: Long,
    val diagnostics: List<String>
)

data class GameBackup(
    val id: String,
    val gameId: String,
    val internalTitle: String,
    val displayTitle: String,
    val makerCode: String,
    val region: DiscRegion,
    val system: ConsoleSystem,
    val discNumber: Int,
    val discVersion: Int,
    val format: DiscFormat,
    val totalSizeBytes: Long,
    val virtualDiscSizeBytes: Long,
    val isDualLayer: Boolean,
    val parts: List<DiscPart>,
    val primaryUriString: String,
    val parentFolderUriString: String,
    val rootMountUriString: String,
    val relativeFolderLabel: String,
    val wbfsSectorSizeBytes: Int = 0,
    val wbfsAllocatedBlocks: Int = 0,
    val wbfsTotalBlocks: Int = 0,
    val partitionCount: Int = 0,
    val compressionLabel: String? = null,
    val verificationState: VerificationState = VerificationState.UNVERIFIED,
    val lastCrc32Hex: String? = null,
    val lastSha1Hex: String? = null,
    val lastModifiedMillis: Long = 0L,
    val issues: List<String> = emptyList(),
    val sourceType: StorageSourceType = StorageSourceType.INTERNAL,
    val mountDisplayName: String = ""
) {
    val isSplit: Boolean get() = parts.size > 1
    val primaryFileName: String get() = parts.firstOrNull()?.fileName ?: ""
    val discLabel: String get() = "Disc ${discNumber + 1}"
}

enum class LibrarySortOrder(val label: String) {
    TITLE_ASC("Title (A–Z)"),
    TITLE_DESC("Title (Z–A)"),
    GAME_ID_ASC("Game ID"),
    SIZE_DESC("Size (Largest)"),
    SIZE_ASC("Size (Smallest)"),
    FORMAT("Format")
}

enum class SystemFilter(val label: String) {
    ALL("All Systems"),
    WII("Wii"),
    GAMECUBE("GameCube"),
    SPLIT_ONLY("Split Sets"),
    ISSUES_ONLY("Warnings")
}
