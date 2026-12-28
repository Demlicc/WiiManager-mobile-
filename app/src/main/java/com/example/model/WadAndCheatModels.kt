package com.example.model

enum class WadType(val magicValue: Int, val label: String) {
    INSTALLABLE(0x49730000, "Installable WAD (Is)"),
    BOOT2(0x69620000, "Boot2 WAD (ib)"),
    BACKUP(0x426B0000, "Backup WAD (Bk)"),
    UNKNOWN(0, "Unknown WAD");

    companion object {
        fun fromMagic(magic: Int): WadType = entries.firstOrNull { it.magicValue == magic } ?: UNKNOWN
    }
}

enum class WadTitleCategory(val label: String) {
    IOS_SYSTEM("IOS / System Menu"),
    DOWNLOADABLE_CHANNEL("Channel / WiiWare / VC"),
    SYSTEM_CHANNEL("System Channel"),
    DISC_CHANNEL("Disc / Game Channel"),
    DLC("DLC / Add-on Content"),
    HIDDEN_CHANNEL("Hidden / Support Channel"),
    OTHER("Wii Title")
}

data class WadContentRecord(
    val contentIdHex: String,
    val index: Int,
    val typeFlags: Int,
    val sizeBytes: Long,
    val sha1Hex: String
)

data class WadFileInfo(
    val uriString: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val wadType: WadType,
    val titleIdHex: String,
    val shortTitleCode: String,
    val category: WadTitleCategory,
    val region: DiscRegion,
    val titleVersion: Int,
    val requiredIosNumber: Int,
    val certSize: Long,
    val ticketSize: Long,
    val tmdSize: Long,
    val dataSize: Long,
    val footerSize: Long,
    val contents: List<WadContentRecord>,
    val isValid: Boolean,
    val diagnostics: List<String> = emptyList()
)

enum class WadSplitMode(val label: String, val description: String) {
    CHUNK_SPLIT(
        label = "Byte-Chunks (.wad.0 / .wad.1)",
        description = "Teilt große WADs verlustfrei in übertragbare Teildateien"
    ),
    NUS_UNPACK(
        label = "In Wii-Komponenten (.app / .tmd / .tik)",
        description = "Zerlegt das WAD-Containerformat in 64-Byte-ausgerichtete Zertifikat-, Ticket-, TMD- & Content-Dateien"
    )
}

data class CheatEntry(
    val id: String,
    val name: String,
    val codeLines: List<String>,
    val note: String = "",
    val enabled: Boolean = false
) {
    val lineCount: Int get() = codeLines.size
}

data class GameCheatSet(
    val gameId: String,
    val gameTitle: String,
    val entries: List<CheatEntry> = emptyList(),
    val masterEnabled: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val enabledCount: Int get() = entries.count { it.enabled }
    val hasActiveCheats: Boolean get() = masterEnabled && enabledCount > 0
}

data class StorageSpaceInfo(
    val totalBytes: Long,
    val availableBytes: Long
) {
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0L)
}
