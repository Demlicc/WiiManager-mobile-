package com.example.io

import android.content.Context
import android.net.Uri
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.DiscFormat
import com.example.model.DiscPart
import com.example.model.DiscRegion
import com.example.model.GameBackup
import com.example.model.VerificationState
import com.example.tools.EmulatorRomSupport
import java.io.FileInputStream
import java.util.zip.Inflater

object DiscHeaderParser {

    data class ParsedMetadata(
        val format: DiscFormat,
        val system: ConsoleSystem,
        val gameId: String,
        val internalTitle: String,
        val makerCode: String,
        val discNumber: Int,
        val discVersion: Int,
        val region: DiscRegion,
        val virtualDiscSizeBytes: Long,
        val isDualLayer: Boolean,
        val wbfsSectorSizeBytes: Int = 0,
        val wbfsAllocatedBlocks: Int = 0,
        val wbfsTotalBlocks: Int = 0,
        val partitionCount: Int = 0,
        val compressionLabel: String? = null,
        val headerValid: Boolean = false,
        val issues: List<String> = emptyList(),
        val customEmulatorId: String? = null,
        val customEmulatorName: String? = null
    )

    fun parseBackupGroup(
        context: Context,
        parts: List<DiscPart>,
        rootMountUri: Uri,
        relativeFolder: String,
        parentFolderUri: Uri,
        lastModifiedMillis: Long,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): GameBackup {
        val primary = parts.first()
        val totalSize = parts.sumOf { it.sizeBytes }
        val binCompanion = parts.firstOrNull { it.fileName.endsWith(".bin", ignoreCase = true) }
        val meta = parseFromUri(
            context = context,
            uri = Uri.parse(primary.uriString),
            fileName = primary.fileName,
            totalSizeBytes = totalSize,
            relativeFolder = relativeFolder,
            companionBinUri = binCompanion?.let { Uri.parse(it.uriString) },
            customEmulators = customEmulators
        )

        val resolvedSystem = if (meta.system != ConsoleSystem.UNKNOWN) {
            meta.system
        } else {
            inferSystemFromContext(meta.format, primary.fileName, relativeFolder, meta.gameId)
        }

        val resolvedGameId = meta.gameId
            .takeIf { it.length >= 4 }
            ?: if (resolvedSystem.isRetroEmulator) {
                EmulatorRomSupport.generateRetroStableId(resolvedSystem, primary.fileName)
            } else {
                extractGameIdFromPath(primary.fileName, relativeFolder)
                    ?: WiiDiscHeaderParser.generateStableIdFromName(primary.fileName)
            }

        val resolvedRegion = when {
            resolvedSystem.isRetroEmulator -> DiscRegion.FREE
            meta.region != DiscRegion.UNKNOWN -> meta.region
            else -> DiscRegion.fromGameId(resolvedGameId)
        }

        val resolvedMakerCode = if (resolvedSystem.isRetroEmulator) {
            ""
        } else {
            meta.makerCode.ifBlank {
                if (resolvedGameId.length >= 6) resolvedGameId.substring(4, 6) else ""
            }
        }

        val cleanInternalTitle = sanitizeInternalTitle(meta.internalTitle)
        val fallbackTitle = if (resolvedSystem == ConsoleSystem.CUSTOM_EMU) {
            primary.fileName.substringBeforeLast('.').replace('_', ' ').trim().ifBlank { primary.fileName }
        } else {
            extractCleanTitleFromPath(primary.fileName, relativeFolder, resolvedGameId)
        }
        val displayTitle = cleanInternalTitle.ifBlank { fallbackTitle }

        val issues = meta.issues.toMutableList()
        if (totalSize <= 0L) {
            issues.add("Empty file (0 B)")
        }

        // Verify split part index continuity for Nintendo split sets (skip multi-track CUE/BIN)
        if (meta.format != DiscFormat.CUE_BIN) {
            if (parts.isNotEmpty() && parts.first().partIndex > 0) {
                issues.add("Missing split part #0 (primary file missing, found #${parts.first().partIndex} first)")
            } else {
                for (i in parts.indices) {
                    if (parts[i].partIndex != i) {
                        issues.add("Missing split part #$i")
                        break
                    }
                }
            }
        }

        val state = when {
            issues.any {
                it.contains("corrupt", ignoreCase = true) ||
                    it.contains("Missing split", ignoreCase = true) ||
                    it.contains("Truncated", ignoreCase = true) ||
                    it.contains("Empty file", ignoreCase = true)
            } -> VerificationState.WARNING
            meta.headerValid -> VerificationState.HEADER_OK
            else -> VerificationState.WARNING
        }

        val uniqueId = "${rootMountUri}|${primary.uriString}"

        return GameBackup(
            id = uniqueId,
            gameId = resolvedGameId,
            internalTitle = cleanInternalTitle,
            displayTitle = displayTitle,
            makerCode = resolvedMakerCode,
            region = resolvedRegion,
            system = resolvedSystem,
            discNumber = meta.discNumber,
            discVersion = meta.discVersion,
            format = meta.format,
            totalSizeBytes = totalSize,
            virtualDiscSizeBytes = meta.virtualDiscSizeBytes,
            isDualLayer = meta.isDualLayer,
            parts = parts,
            primaryUriString = primary.uriString,
            parentFolderUriString = parentFolderUri.toString(),
            rootMountUriString = rootMountUri.toString(),
            relativeFolderLabel = relativeFolder.ifEmpty { "/" },
            wbfsSectorSizeBytes = meta.wbfsSectorSizeBytes,
            wbfsAllocatedBlocks = meta.wbfsAllocatedBlocks,
            wbfsTotalBlocks = meta.wbfsTotalBlocks,
            partitionCount = meta.partitionCount,
            compressionLabel = meta.compressionLabel,
            verificationState = state,
            lastModifiedMillis = lastModifiedMillis,
            issues = issues,
            customEmulatorId = meta.customEmulatorId,
            customEmulatorName = meta.customEmulatorName
        )
    }

    private val bracketGameIdRegex = Regex("\\[([A-Za-z0-9]{6})]")
    private val bareGameIdRegex = Regex("^[A-Za-z][A-Za-z0-9]{5}$")
    private val multiExtensionRegex = Regex(
        "\\.(?:nkit\\.(?:iso|gcz)|part\\d+\\.(?:iso|gcm|wbfs|ciso|gcz|wia|rvz)|(?:iso|gcm|ciso|gcz|wia|rvz)\\.\\d+|wbf\\d+|wbfs|iso|gcm|ciso|gcz|wia|rvz|z64|n64|v64|sfc|smc|nes|fds|gba|gb|gbc|md|gen|smd|sms|gg|sg|cue|bin|img|pbp|chd|pce|a26|a78|atr|xex|ws|wsc|ngp|ngc|col|dsk|tap|wad|dol|elf|zip|7z|gz)$",
        RegexOption.IGNORE_CASE
    )
    private val genericFolderNames = setOf(
        "", "/", "wbfs", "games", "roms", "isos", "wii", "gamecube", "gc", "iso", "gcm", "rvz", "wia",
        "not64", "wii64", "snes9xgx", "fceugx", "vbagx", "genplus", "wiisx", "pce", "atari", "arcade",
        "wonderswan", "ngp", "coleco", "c64", "wad", "apps", "homebrew",
        "downloads", "download", "internal", "usb", "sd", "internal / picked"
    )
    private val genericFileNames = setOf("game", "disc1", "disc2", "disc3", "backup", "rom", "image")

    fun extractGameIdFromPath(fileName: String, relativeFolder: String): String? {
        bracketGameIdRegex.find(fileName)?.groupValues?.getOrNull(1)?.let { return it.uppercase() }
        bracketGameIdRegex.find(relativeFolder)?.groupValues?.getOrNull(1)?.let { return it.uppercase() }
        val stem = fileName.replace(multiExtensionRegex, "").trim()
        if (bareGameIdRegex.matches(stem)) {
            return stem.uppercase()
        }
        return null
    }

    fun extractCleanTitleFromPath(
        fileName: String,
        relativeFolder: String,
        resolvedGameId: String = ""
    ): String {
        val rawFileStem = fileName
            .replace(multiExtensionRegex, "")
            .replace(bracketGameIdRegex, "")
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

        val isGenericFile = rawFileStem.isBlank() ||
            rawFileStem.lowercase() in genericFileNames ||
            (resolvedGameId.isNotBlank() && rawFileStem.equals(resolvedGameId, ignoreCase = true))

        if (isGenericFile) {
            val folderSegment = relativeFolder
                .split('/', '\\')
                .map { it.trim() }
                .lastOrNull { seg ->
                    val low = seg.lowercase()
                    low.isNotEmpty() && low !in genericFolderNames
                }
            if (!folderSegment.isNullOrBlank()) {
                val cleanFolder = folderSegment
                    .replace(bracketGameIdRegex, "")
                    .replace('_', ' ')
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (cleanFolder.isNotBlank()) return cleanFolder
            }
        }

        return rawFileStem.ifBlank { fileName }
    }

    fun sanitizeInternalTitle(raw: String): String {
        val cleaned = raw
            .map { ch -> if (ch.code in 0x20..0x7E || ch.code >= 0xA0) ch else ' ' }
            .joinToString("")
            .replace('\uFFFD', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.any { it.isLetterOrDigit() }) cleaned else ""
    }

    private fun inferSystemFromContext(
        format: DiscFormat,
        fileName: String,
        relativeFolder: String,
        gameId: String
    ): ConsoleSystem {
        if (format == DiscFormat.WBFS) return ConsoleSystem.WII
        val lowerPath = "$relativeFolder/$fileName".lowercase()
        if (lowerPath.contains("/games/") || lowerPath.startsWith("games/") ||
            fileName.equals("game.iso", ignoreCase = true) ||
            fileName.equals("disc2.iso", ignoreCase = true)
        ) {
            return ConsoleSystem.GAMECUBE
        }
        val firstChar = gameId.firstOrNull()?.uppercaseChar()
        return when (firstChar) {
            'R', 'S', 'W' -> ConsoleSystem.WII
            'G', 'D', 'P', 'U' -> ConsoleSystem.GAMECUBE
            else -> ConsoleSystem.UNKNOWN
        }
    }

    fun parseFromUri(
        context: Context,
        uri: Uri,
        fileName: String,
        totalSizeBytes: Long,
        relativeFolder: String = "",
        companionBinUri: Uri? = null,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): ParsedMetadata {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val issues = mutableListOf<String>()

        // 1. Direct unambiguous retro ROM extensions (.z64, .sfc, .nes, .gba, .md, .pbp, .img, .pce, .a26, ...)
        val directRetroSystem = EmulatorRomSupport.systemForDirectExtension(ext)
        if (directRetroSystem != null) {
            val profile = EmulatorRomSupport.profileFor(directRetroSystem)
            val fmt = EmulatorRomSupport.formatForRetroExtension(ext)
            return ParsedMetadata(
                format = fmt,
                system = directRetroSystem,
                gameId = EmulatorRomSupport.generateRetroStableId(directRetroSystem, fileName),
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.FREE,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                compressionLabel = ".${ext.lowercase()} (${profile?.emulatorName ?: directRetroSystem.label})",
                headerValid = totalSizeBytes > 0L,
                issues = if (totalSizeBytes <= 0L) listOf("Empty ROM file (0 B)") else emptyList()
            )
        }

        // 1b. User-defined custom emulator extensions (e.g. .ws, .wsc, .ngp, .col, ...)
        val customMatch = EmulatorRomSupport.findCustomEmulatorForExtension(ext, customEmulators)
        if (customMatch != null) {
            return ParsedMetadata(
                format = DiscFormat.ROM,
                system = ConsoleSystem.CUSTOM_EMU,
                gameId = EmulatorRomSupport.generateRetroStableId(ConsoleSystem.CUSTOM_EMU, fileName, customMatch.id),
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.FREE,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                compressionLabel = ".${ext.lowercase()} (${customMatch.name})",
                headerValid = totalSizeBytes > 0L,
                issues = if (totalSizeBytes <= 0L) listOf("Empty ROM file (0 B)") else emptyList(),
                customEmulatorId = customMatch.id,
                customEmulatorName = customMatch.name
            )
        }

        // 2. Retro ROM / Arcade / Custom Emulator archives (.zip, .7z, .gz)
        if (ext in EmulatorRomSupport.ARCHIVE_EXTENSIONS) {
            val inspection = EmulatorRomSupport.inspectArchiveForRetroRom(
                context = context,
                uri = uri,
                fileName = fileName,
                relativeFolder = relativeFolder,
                customEmulators = customEmulators
            )
            if (inspection.isSupportedRomArchive) {
                return ParsedMetadata(
                    format = DiscFormat.ZIP_ROM,
                    system = inspection.system,
                    gameId = EmulatorRomSupport.generateRetroStableId(
                        inspection.system,
                        fileName,
                        inspection.customEmulatorId
                    ),
                    internalTitle = "",
                    makerCode = "",
                    discNumber = 0,
                    discVersion = 0,
                    region = DiscRegion.FREE,
                    virtualDiscSizeBytes = inspection.totalUncompressedBytes.coerceAtLeast(totalSizeBytes),
                    isDualLayer = false,
                    compressionLabel = inspection.summaryLabel,
                    headerValid = true,
                    issues = emptyList(),
                    customEmulatorId = inspection.customEmulatorId,
                    customEmulatorName = inspection.customEmulatorName
                )
            }
            return ParsedMetadata(
                format = DiscFormat.ZIP_ROM,
                system = ConsoleSystem.UNKNOWN,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                headerValid = false,
                issues = listOf("Archiv enthält kein unterstütztes Retro-/Arcade-ROM")
            )
        }

        // 3. CUE / BIN disc sets (Sega CD vs PlayStation 1)
        if (ext == "cue" || ext == "bin") {
            val probeUri = companionBinUri ?: uri
            val probeBytes = runCatching {
                context.contentResolver.openFileDescriptor(probeUri, "r")?.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).use { fis ->
                        val buf = ByteArray(65_536)
                        val got = readUpTo(fis, buf, buf.size)
                        if (got > 0) buf.copyOf(got) else null
                    }
                }
            }.getOrNull()
            val detectedSystem = EmulatorRomSupport.detectCueBinSystem(probeBytes, fileName, relativeFolder)
            val label = if (detectedSystem == ConsoleSystem.SEGA) {
                "Sega CD (CUE/BIN)"
            } else {
                "PS1 (CUE/BIN)"
            }
            return ParsedMetadata(
                format = DiscFormat.CUE_BIN,
                system = detectedSystem,
                gameId = EmulatorRomSupport.generateRetroStableId(detectedSystem, fileName),
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.FREE,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                compressionLabel = label,
                headerValid = totalSizeBytes > 0L,
                issues = emptyList()
            )
        }

        // 3b. Compressed CHD disc images (Sega CD vs PlayStation 1)
        if (ext == "chd") {
            val detectedSystem = EmulatorRomSupport.detectCueBinSystem(null, fileName, relativeFolder)
            val label = if (detectedSystem == ConsoleSystem.SEGA) {
                "Sega CD (CHD)"
            } else {
                "PS1 (CHD)"
            }
            return ParsedMetadata(
                format = DiscFormat.CHD,
                system = detectedSystem,
                gameId = EmulatorRomSupport.generateRetroStableId(detectedSystem, fileName),
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.FREE,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                compressionLabel = label,
                headerValid = totalSizeBytes > 0L,
                issues = if (totalSizeBytes <= 0L) listOf("Empty CHD file (0 B)") else emptyList()
            )
        }

        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val head = ByteArray(1024)
                    val read = readUpTo(fis, head, head.size)
                    if (read < 64) {
                        return ParsedMetadata(
                            format = DiscFormat.fromExtension(ext),
                            system = ConsoleSystem.UNKNOWN,
                            gameId = "",
                            internalTitle = "",
                            makerCode = "",
                            discNumber = 0,
                            discVersion = 0,
                            region = DiscRegion.UNKNOWN,
                            virtualDiscSizeBytes = totalSizeBytes,
                            isDualLayer = false,
                            issues = listOf("File too small ($read bytes) for valid disc header")
                        )
                    }

                    val magicBE = BinaryUtils.readI32BE(head, 0)
                    val magicLE = BinaryUtils.readI32LE(head, 0)

                    when {
                        magicBE == BinaryUtils.WBFS_MAGIC_BE -> {
                            parseWbfs(fis.channel, head, totalSizeBytes, issues)
                        }
                        magicBE == BinaryUtils.CISO_MAGIC_BE -> {
                            parseCiso(fis.channel, head, totalSizeBytes, issues)
                        }
                        magicBE == BinaryUtils.RVZ_MAGIC_BE || magicBE == BinaryUtils.WIA_MAGIC_BE -> {
                            val fmt = if (magicBE == BinaryUtils.RVZ_MAGIC_BE) DiscFormat.RVZ else DiscFormat.WIA
                            parseWiaOrRvz(fmt, head, fileName, totalSizeBytes, issues)
                        }
                        magicLE == BinaryUtils.GCZ_MAGIC_LE -> {
                            parseGcz(fis.channel, head, totalSizeBytes, issues)
                        }
                        else -> {
                            parseRawIsoOrNkit(fis.channel, head, ext, fileName, relativeFolder, totalSizeBytes, issues)
                        }
                    }
                }
            } ?: ParsedMetadata(
                format = DiscFormat.fromExtension(ext),
                system = ConsoleSystem.UNKNOWN,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                issues = listOf("Failed to open SAF descriptor")
            )
        } catch (e: Exception) {
            ParsedMetadata(
                format = DiscFormat.fromExtension(ext),
                system = ConsoleSystem.UNKNOWN,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                issues = listOf("Header parse error: ${e.message ?: "I/O failure"}")
            )
        }
    }

    private fun parseRawIsoOrNkit(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        ext: String,
        fileName: String,
        relativeFolder: String,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val discInfo = parseNintendoDiscHeader(head, 0)

        // If .iso does NOT carry Wii/GameCube magic, check if it is a PlayStation 1 (WiiSX) ISO image
        if (!discInfo.validMagic && ext == "iso") {
            val ps1Probe = ByteArray(65_536)
            val probeRead = runCatching { readChannelAt(channel, 0L, ps1Probe) }.getOrDefault(0)
            val probeSlice = if (probeRead > 0) ps1Probe.copyOf(probeRead) else head
            if (EmulatorRomSupport.detectPs1IsoHeader(probeSlice, fileName, relativeFolder)) {
                return ParsedMetadata(
                    format = DiscFormat.ISO,
                    system = ConsoleSystem.PS1,
                    gameId = EmulatorRomSupport.generateRetroStableId(ConsoleSystem.PS1, fileName),
                    internalTitle = "",
                    makerCode = "",
                    discNumber = 0,
                    discVersion = 0,
                    region = DiscRegion.FREE,
                    virtualDiscSizeBytes = totalSizeBytes,
                    isDualLayer = false,
                    compressionLabel = "PS1 ISO (WiiSX)",
                    headerValid = true,
                    issues = emptyList()
                )
            }
        }

        val nkitTag = if (head.size >= 0x204) BinaryUtils.readI32BE(head, 0x200) else 0
        val isNkit = nkitTag == BinaryUtils.NKIT_MAGIC_BE
        val format = when {
            isNkit -> DiscFormat.NKIT
            ext == "gcm" -> DiscFormat.GCM
            ext == "iso" -> DiscFormat.ISO
            else -> DiscFormat.fromExtension(ext)
        }

        var partitionCount = 0
        if (discInfo.system == ConsoleSystem.WII) {
            runCatching {
                val pBuf = ByteArray(32)
                if (readChannelAt(channel, 0x40000L, pBuf) == 32) {
                    for (group in 0 until 4) {
                        partitionCount += BinaryUtils.readU32BE(pBuf, group * 8).toInt().coerceIn(0, 64)
                    }
                }
            }
        }

        val isDl = discInfo.system == ConsoleSystem.WII && totalSizeBytes > BinaryUtils.WII_SL_SIZE
        val expectedVirtual = when (discInfo.system) {
            ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
            ConsoleSystem.WII -> if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
            else -> totalSizeBytes
        }

        if (!discInfo.validMagic) {
            val foundWii = if (head.size >= 0x1C) String.format("%08X", BinaryUtils.readI32BE(head, 0x18)) else "EOF"
            val foundGc = if (head.size >= 0x20) String.format("%08X", BinaryUtils.readI32BE(head, 0x1C)) else "EOF"
            issues.add("Unrecognized Wii/GameCube disc magic bytes (0x18=0x$foundWii, 0x1C=0x$foundGc)")
        }

        return ParsedMetadata(
            format = format,
            system = discInfo.system,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = expectedVirtual,
            isDualLayer = isDl,
            partitionCount = partitionCount,
            compressionLabel = when {
                isNkit -> "NKit Scrubbed"
                format == DiscFormat.GCM -> "GCM → Nintendont ISO"
                else -> null
            },
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    private fun parseWbfs(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val nHdSec = BinaryUtils.readU32BE(head, 4)
        val hdSecShift = head[8].toInt() and 0xFF
        val wbfsSecShift = head[9].toInt() and 0xFF

        if (hdSecShift !in 8..16 || wbfsSecShift !in 16..26) {
            issues.add("Invalid WBFS sector shifts (hd=$hdSecShift, wbfs=$wbfsSecShift)")
            return ParsedMetadata(
                format = DiscFormat.WBFS,
                system = ConsoleSystem.WII,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = BinaryUtils.WII_SL_SIZE,
                isDualLayer = false,
                issues = issues
            )
        }

        val hdSecSize = 1 shl hdSecShift
        val wbfsSecSize = 1 shl wbfsSecShift

        // wbfs_disc_info_t begins at offset = hdSecSize
        val discInfoBuf = ByteArray(256)
        val got = readChannelAt(channel, hdSecSize.toLong(), discInfoBuf)
        if (got < 96) {
            issues.add("Truncated WBFS disc header")
        }
        val discInfo = parseNintendoDiscHeader(discInfoBuf, 0)

        // Read wlba_table to determine allocated blocks and SL vs DL geometry
        val slBlocks = ((BinaryUtils.WII_SL_SIZE + wbfsSecSize - 1) / wbfsSecSize).toInt()
        val dlBlocks = ((BinaryUtils.WII_DL_SIZE + wbfsSecSize - 1) / wbfsSecSize).toInt()
        val wlbaBytes = ByteArray(dlBlocks * 2)
        val wlbaRead = readChannelAt(channel, hdSecSize.toLong() + 0x100L, wlbaBytes)

        var allocatedSl = 0
        var allocatedBeyondSl = 0
        var maxWlba = 0
        val countAvailable = wlbaRead / 2
        for (i in 0 until minOf(countAvailable, dlBlocks)) {
            val blockIdx = BinaryUtils.readU16BE(wlbaBytes, i * 2)
            if (blockIdx != 0) {
                if (blockIdx > maxWlba) maxWlba = blockIdx
                if (i < slBlocks) allocatedSl++ else allocatedBeyondSl++
            }
        }

        val isDl = allocatedBeyondSl > 0
        val totalBlocks = if (isDl) dlBlocks else slBlocks
        val allocatedBlocks = allocatedSl + allocatedBeyondSl
        val virtualSize = if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE

        val maxPossibleWbfsBlock = totalSizeBytes / wbfsSecSize.toLong()
        if (maxWlba > maxPossibleWbfsBlock + 1) {
            issues.add("WBFS WLBA block #$maxWlba exceeds container size ($maxPossibleWbfsBlock blocks)")
        }
        if (nHdSec * hdSecSize.toLong() > totalSizeBytes + hdSecSize) {
            issues.add("WBFS header sector count exceeds available file bytes")
        }

        return ParsedMetadata(
            format = DiscFormat.WBFS,
            system = if (discInfo.system == ConsoleSystem.UNKNOWN) ConsoleSystem.WII else discInfo.system,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = virtualSize,
            isDualLayer = isDl,
            wbfsSectorSizeBytes = wbfsSecSize,
            wbfsAllocatedBlocks = allocatedBlocks,
            wbfsTotalBlocks = totalBlocks,
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    private fun parseCiso(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val blockSize = BinaryUtils.readU32LE(head, 4).toInt().coerceAtLeast(1)
        val cisoHeader = ByteArray(BinaryUtils.CISO_HEADER_SIZE)
        val readHdr = readChannelAt(channel, 0L, cisoHeader)
        var usedBlocks = 0
        var highestIndex = 0
        if (readHdr >= BinaryUtils.CISO_HEADER_SIZE) {
            for (i in 0 until BinaryUtils.CISO_MAX_BLOCKS) {
                if (cisoHeader[8 + i].toInt() == 1) {
                    usedBlocks++
                    highestIndex = i
                }
            }
        }

        val discHdr = ByteArray(256)
        readChannelAt(channel, BinaryUtils.CISO_HEADER_SIZE.toLong(), discHdr)
        val discInfo = parseNintendoDiscHeader(discHdr, 0)
        val isDl = discInfo.system == ConsoleSystem.WII && (highestIndex.toLong() * blockSize) > BinaryUtils.WII_SL_SIZE
        val virtualSize = when (discInfo.system) {
            ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
            ConsoleSystem.WII -> if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
            else -> highestIndex.toLong() * blockSize
        }

        val expectedMinSize = BinaryUtils.CISO_HEADER_SIZE.toLong() + usedBlocks.toLong() * blockSize
        if (totalSizeBytes < expectedMinSize) {
            issues.add("Truncated CISO: expected >= ${BinaryUtils.formatByteSize(expectedMinSize)}")
        }

        return ParsedMetadata(
            format = DiscFormat.CISO,
            system = discInfo.system,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = virtualSize,
            isDualLayer = isDl,
            wbfsSectorSizeBytes = blockSize,
            wbfsAllocatedBlocks = usedBlocks,
            wbfsTotalBlocks = if (blockSize > 0) ((virtualSize + blockSize - 1) / blockSize).toInt() else 0,
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    private fun parseWiaOrRvz(
        format: DiscFormat,
        head: ByteArray,
        fileName: String,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val parsed = WiiDiscHeaderParser.parseRvzWiaHeader(head, totalSizeBytes, fileName)
        if (!parsed.isValid) {
            issues.add(parsed.diagnosticError ?: "Invalid RVZ/WIA container header")
        } else if (parsed.diagnosticError != null) {
            issues.add(parsed.diagnosticError)
        }

        val discInfo = if (parsed.discHeadBytes.size >= 0x60) {
            parseNintendoDiscHeader(parsed.discHeadBytes, 0)
        } else {
            DiscHeaderSlice(ConsoleSystem.UNKNOWN, "", "", "", 0, 0, DiscRegion.UNKNOWN, false)
        }

        val sys = when (parsed.discType) {
            1 -> ConsoleSystem.GAMECUBE
            2 -> ConsoleSystem.WII
            else -> discInfo.system
        }
        val virtualSize = when {
            parsed.isoFileSize > 0L -> parsed.isoFileSize
            sys == ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
            sys == ConsoleSystem.WII -> BinaryUtils.WII_SL_SIZE
            else -> totalSizeBytes
        }
        val isDl = sys == ConsoleSystem.WII && virtualSize > BinaryUtils.WII_SL_SIZE
        val gameId = discInfo.gameId.ifBlank { parsed.gameId }
        val makerCode = discInfo.makerCode.ifBlank { if (gameId.length >= 6) gameId.substring(4, 6) else "" }

        return ParsedMetadata(
            format = format,
            system = sys,
            gameId = gameId,
            internalTitle = discInfo.title.ifBlank { parsed.internalTitle },
            makerCode = makerCode,
            discNumber = parsed.discNumber,
            discVersion = parsed.discVersion,
            region = DiscRegion.fromGameId(gameId),
            virtualDiscSizeBytes = virtualSize,
            isDualLayer = isDl,
            partitionCount = parsed.nPart,
            compressionLabel = "${format.name} (${parsed.compressionName})",
            headerValid = parsed.isValid && (discInfo.validMagic || parsed.wiiMagicValid || parsed.gcMagicValid),
            issues = issues
        )
    }

    private fun parseGcz(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        // gcz_header_t (32 bytes LE): magic(4), sub_type(4), comp_data_size(8), data_size(8), block_size(4), num_blocks(4)
        val subType = BinaryUtils.readI32LE(head, 4)
        val dataSize = BinaryUtils.readU64LE(head, 16)
        val blockSize = BinaryUtils.readU32LE(head, 24).toInt()
        val numBlocks = BinaryUtils.readU32LE(head, 28).toInt()

        val sys = when (subType) {
            0 -> ConsoleSystem.GAMECUBE
            1 -> ConsoleSystem.WII
            else -> ConsoleSystem.UNKNOWN
        }

        // Inflate block 0 (zlib) if uncompressed bit (bit 63) is clear, to read real GameID + Title
        var discInfo = DiscHeaderSlice(sys, "", "", "", 0, 0, DiscRegion.UNKNOWN, false)
        runCatching {
            val offsetsTablePos = 32L
            val hashesTablePos = offsetsTablePos + numBlocks.toLong() * 8L
            val dataStartPos = hashesTablePos + numBlocks.toLong() * 4L

            val offBuf = ByteArray(16)
            if (readChannelAt(channel, offsetsTablePos, offBuf) >= 8) {
                val raw0 = BinaryUtils.readU64LE(offBuf, 0)
                val raw1 = if (numBlocks > 1) BinaryUtils.readU64LE(offBuf, 8) else (totalSizeBytes - dataStartPos)
                val isRaw = (raw0 ushr 63) == 1L
                val off0 = raw0 and 0x7FFFFFFFFFFFFFFFL
                val off1 = raw1 and 0x7FFFFFFFFFFFFFFFL
                val compLen = (off1 - off0).toInt().coerceIn(64, 262_144)
                val compBuf = ByteArray(compLen)
                if (readChannelAt(channel, dataStartPos + off0, compBuf) > 64) {
                    if (isRaw) {
                        discInfo = parseNintendoDiscHeader(compBuf, 0)
                    } else {
                        val outBuf = ByteArray(minOf(blockSize.coerceAtLeast(1024), 32_768))
                        val inflater = Inflater()
                        try {
                            inflater.setInput(compBuf)
                            val inflated = inflater.inflate(outBuf)
                            if (inflated >= 0x60) {
                                discInfo = parseNintendoDiscHeader(outBuf, 0)
                            }
                        } finally {
                            inflater.end()
                        }
                    }
                }
            }
        }

        return ParsedMetadata(
            format = DiscFormat.GCZ,
            system = if (discInfo.system != ConsoleSystem.UNKNOWN) discInfo.system else sys,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = if (dataSize > 0L) dataSize else totalSizeBytes,
            isDualLayer = dataSize > BinaryUtils.WII_SL_SIZE,
            compressionLabel = "GCZ Deflate (${blockSize / 1024} KiB blocks)",
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    data class DiscHeaderSlice(
        val system: ConsoleSystem,
        val gameId: String,
        val makerCode: String,
        val title: String,
        val discNumber: Int,
        val discVersion: Int,
        val region: DiscRegion,
        val validMagic: Boolean
    )

    fun parseNintendoDiscHeader(buf: ByteArray, baseOffset: Int): DiscHeaderSlice {
        if (buf.size < baseOffset + 0x60) {
            return DiscHeaderSlice(ConsoleSystem.UNKNOWN, "", "", "", 0, 0, DiscRegion.UNKNOWN, false)
        }
        val rawGameId = BinaryUtils.readNullTerminatedAscii(buf, baseOffset, 6)
            .filter { it.isLetterOrDigit() }
        val makerCode = if (rawGameId.length >= 6) rawGameId.substring(4, 6) else ""
        val discNumber = buf[baseOffset + 6].toInt() and 0xFF
        val discVersion = buf[baseOffset + 7].toInt() and 0xFF
        val wiiMagic = BinaryUtils.readI32BE(buf, baseOffset + 0x18)
        val gcMagic = BinaryUtils.readI32BE(buf, baseOffset + 0x1C)
        val rawTitle = BinaryUtils.readNullTerminatedAscii(buf, baseOffset + 0x20, 64)
        val title = sanitizeInternalTitle(rawTitle)

        val system = when {
            wiiMagic == BinaryUtils.WII_MAGIC -> ConsoleSystem.WII
            gcMagic == BinaryUtils.GC_MAGIC -> ConsoleSystem.GAMECUBE
            else -> ConsoleSystem.UNKNOWN
        }
        val validMagic = system != ConsoleSystem.UNKNOWN
        return DiscHeaderSlice(
            system = system,
            gameId = rawGameId.uppercase(),
            makerCode = makerCode.uppercase(),
            title = title,
            discNumber = discNumber,
            discVersion = discVersion,
            region = DiscRegion.fromGameId(rawGameId),
            validMagic = validMagic
        )
    }

    private fun readUpTo(fis: FileInputStream, dest: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = fis.read(dest, total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readChannelAt(channel: java.nio.channels.FileChannel, pos: Long, dest: ByteArray): Int {
        val bb = java.nio.ByteBuffer.wrap(dest)
        var cursor = pos
        while (bb.hasRemaining()) {
            val n = channel.read(bb, cursor)
            if (n <= 0) break
            cursor += n.toLong()
        }
        return bb.position()
    }
}
