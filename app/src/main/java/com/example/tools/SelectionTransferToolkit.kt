package com.example.tools

import android.content.Context
import android.net.Uri
import com.example.io.BinaryUtils
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.GameBackup
import com.example.model.Mq1Naming
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Mq1PathCheckIssue(
    val title: String,
    val gameId: String,
    val system: ConsoleSystem,
    val currentPath: String,
    val expectedPath: String,
    val reason: String,
    val systemLabel: String = system.label
)

data class Mq1PathCheckReport(
    val targetLabel: String,
    val totalChecked: Int,
    val validCount: Int,
    val issues: List<Mq1PathCheckIssue>
) {
    val invalidCount: Int get() = issues.size
    val allValid: Boolean get() = totalChecked > 0 && issues.isEmpty()
}

/**
 * Encapsulates Selection, Target Layout, Duplicate Detection, Read-Only mq1 Path Auditing,
 * and Batch Reporting tools under the modular Tools toolkit.
 */
object SelectionTransferToolkit {

    private val SAF_DUPLICATE_SUFFIX_REGEX = Regex("\\s\\(\\d+\\)(?:\\.|$)")

    fun buildMq1TargetPathPreview(
        backup: GameBackup,
        targetDriveName: String,
        convertWiiIsoToWbfs: Boolean,
        customFolderName: String? = null,
        customFileBaseName: String? = null,
        settings: AppSettings = AppSettings(),
        extractRetroZip: Boolean? = null,
        autoConvertAndFormat: Boolean = settings.autoConvertAndFormat
    ): String {
        val cleanRoot = targetDriveName.trim().trimEnd('/')

        if (!autoConvertAndFormat) {
            return "$cleanRoot/${backup.primaryFileName} (1:1 unverändert)"
        }

        if (backup.system.isRetroEmulator) {
            val emuSegments = EmulatorRomSupport.resolveTargetSubdir(
                system = backup.system,
                settings = settings,
                treeDocId = null,
                targetRootName = cleanRoot,
                customEmulatorId = backup.customEmulatorId
            )
            val prefix = if (emuSegments.isEmpty()) cleanRoot else "$cleanRoot/${emuSegments.joinToString("/")}"
            val willExtract = extractRetroZip ?: EmulatorRomSupport.shouldExtractZip(backup, settings)
            return if (willExtract && backup.format == DiscFormat.ZIP_ROM) {
                val innerExtRaw = backup.compressionLabel
                    ?.substringAfter("→ ", "")
                    ?.substringBefore(" ")
                    ?.trim()
                    ?.takeIf { it.startsWith(".") }
                val innerExt = if (backup.system == ConsoleSystem.N64 &&
                    (innerExtRaw.equals(".v64", ignoreCase = true) || innerExtRaw.equals(".n64", ignoreCase = true))
                ) {
                    ".z64"
                } else {
                    innerExtRaw
                }
                val base = backup.primaryFileName
                    .removeSuffix(".gz")
                    .removeSuffix(".GZ")
                    .substringBeforeLast('.')
                if (innerExt != null) "$prefix/$base$innerExt" else "$prefix/ (entpackt)"
            } else {
                val outName = if (backup.system == ConsoleSystem.N64) {
                    EmulatorRomSupport.resolveN64TargetFileName(backup.primaryFileName, autoConvertN64ToZ64 = true)
                } else {
                    backup.primaryFileName
                }
                "$prefix/$outName"
            }
        }

        val folder = Mq1Naming.sanitizeName(customFolderName ?: "")
            .ifBlank { Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId) }
        val fileBase = Mq1Naming.sanitizeName(customFileBaseName ?: "")
            .ifBlank { Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle) }

        return if (backup.system == ConsoleSystem.GAMECUBE) {
            val gcName = if (!customFileBaseName.isNullOrBlank()) {
                fileBase
            } else if (backup.discNumber == 0) {
                "game"
            } else {
                "disc${backup.discNumber + 1}"
            }
            // GameCube RVZ, WIA, GCM, CISO and ISO are all written as uncompressed .iso for Nintendont
            val ext = "iso"
            val prefix = if (cleanRoot.equals("games", ignoreCase = true)) cleanRoot else "$cleanRoot/games"
            "$prefix/$folder/$gcName.$ext"
        } else {
            val isRvzOrWia = backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA
            val outExt = when {
                convertWiiIsoToWbfs && (backup.format == DiscFormat.ISO || backup.format == DiscFormat.CISO || isRvzOrWia) -> "wbfs"
                isRvzOrWia -> "iso"
                else -> backup.format.extension.ifBlank { "wbfs" }
            }
            val prefix = if (cleanRoot.equals("wbfs", ignoreCase = true)) cleanRoot else "$cleanRoot/wbfs"
            "$prefix/$folder/$fileBase.$outExt"
        }
    }

    /**
     * Strictly READ-ONLY Path Checker for Wii, GameCube, and active Wii/Custom Emulators:
     * - Wii: `/wbfs/<Titel> [<GAMEID>]/<GAMEID>.wbfs` (plus `.wbf1`, `.wbf2` if split) or `<GAMEID>.iso`
     * - GameCube: `/games/<Titel> [<GAMEID>]/game.iso` (or `disc2.iso` for disc 2+)
     * - Active Emulators: configured target folder (e.g. `/not64/roms/`, `/snes9xgx/roms/`, custom folders)
     * Never modifies, renames, moves, or creates any files or directories.
     */
    fun checkBackupMq1Path(
        backup: GameBackup,
        rootFolderName: String? = null,
        settings: AppSettings = AppSettings()
    ): Mq1PathCheckIssue? {
        if (backup.system.isRetroEmulator) {
            return checkRetroEmulatorPathReadOnly(backup, rootFolderName, settings)
        }

        val isGc = backup.system == ConsoleSystem.GAMECUBE
        val expectedBaseDir = if (isGc) "games" else "wbfs"
        val expectedFolder = Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
        val expectedFileBase = if (isGc) {
            if (backup.discNumber == 0) "game" else "disc${backup.discNumber + 1}"
        } else {
            Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)
        }
        val expectedExt = if (isGc) {
            "iso"
        } else if (backup.format == DiscFormat.ISO) {
            "iso"
        } else {
            "wbfs"
        }
        val expectedPath = "/$expectedBaseDir/$expectedFolder/$expectedFileBase.$expectedExt"

        val relNormalized = backup.relativeFolderLabel.trim().trim('/')
        val segments = relNormalized
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val currentFolderPath = if (segments.isEmpty()) "/" else "/${segments.joinToString("/")}"
        val primaryName = backup.primaryFileName
        val currentPath = if (currentFolderPath == "/") "/$primaryName" else "$currentFolderPath/$primaryName"

        val reasons = mutableListOf<String>()

        if (backup.gameId.length < 4 || backup.gameId.contains('?')) {
            reasons.add("Ungültige oder fehlende Game-ID (${backup.gameId.ifBlank { "leer" }})")
        }

        // Check folder placement against /wbfs/<Title> [<ID>] or /games/<Title> [<ID>]
        val rootAlreadyMatchesBase = rootFolderName.equals(expectedBaseDir, ignoreCase = true)
        val gameFolderSegment: String? = when {
            segments.size >= 2 && segments[segments.size - 2].equals(expectedBaseDir, ignoreCase = true) -> {
                segments.last()
            }
            rootAlreadyMatchesBase && segments.size == 1 -> {
                segments.first()
            }
            else -> null
        }

        if (gameFolderSegment == null) {
            reasons.add("Nicht im Ordner /$expectedBaseDir/<Titel> [${backup.gameId}]/")
        } else {
            if (SAF_DUPLICATE_SUFFIX_REGEX.containsMatchIn(gameFolderSegment)) {
                reasons.add("Ordnername enthält SAF-Duplikat-Zusatz „(1)“")
            }
            val expectedTag = "[${backup.gameId}]"
            if (!gameFolderSegment.endsWith(expectedTag, ignoreCase = true)) {
                reasons.add("Ordnername endet nicht auf $expectedTag")
            }
        }

        // Check format compatibility & file names
        if (isGc) {
            if (backup.format != DiscFormat.ISO) {
                reasons.add("Format ${backup.format.name} statt ISO für Nintendont")
            }
            val expectedGcFile = "$expectedFileBase.iso"
            if (SAF_DUPLICATE_SUFFIX_REGEX.containsMatchIn(primaryName)) {
                reasons.add("Dateiname enthält SAF-Duplikat-Zusatz „(1)“")
            } else if (!primaryName.equals(expectedGcFile, ignoreCase = true)) {
                reasons.add("Dateiname „$primaryName“ statt „$expectedGcFile“")
            }
        } else {
            if (backup.format != DiscFormat.WBFS && backup.format != DiscFormat.ISO) {
                reasons.add("Format ${backup.format.name} nicht direkt bootbar (erwartet WBFS/ISO)")
            } else {
                val partsToCheck = if (backup.parts.isNotEmpty()) backup.parts else emptyList()
                for ((idx, part) in partsToCheck.withIndex()) {
                    if (part.partIndex != idx) {
                        reasons.add("Fehlende Split-Teildatei #$idx")
                        break
                    }
                    if (SAF_DUPLICATE_SUFFIX_REGEX.containsMatchIn(part.fileName)) {
                        reasons.add("Dateiname „${part.fileName}“ enthält SAF-Duplikat-Zusatz „(1)“")
                        break
                    }
                    val expectedPartName = when {
                        backup.format == DiscFormat.WBFS && idx == 0 -> "$expectedFileBase.wbfs"
                        backup.format == DiscFormat.WBFS -> "$expectedFileBase.wbf$idx"
                        partsToCheck.size > 1 -> "$expectedFileBase.iso.$idx"
                        else -> "$expectedFileBase.iso"
                    }
                    if (!part.fileName.equals(expectedPartName, ignoreCase = true)) {
                        reasons.add("Dateiname „${part.fileName}“ statt „$expectedPartName“")
                        break
                    }
                }
            }
        }

        if (reasons.isEmpty()) return null

        return Mq1PathCheckIssue(
            title = backup.displayTitle,
            gameId = backup.gameId,
            system = backup.system,
            currentPath = currentPath,
            expectedPath = expectedPath,
            reason = reasons.joinToString(" • "),
            systemLabel = backup.systemDisplayLabel
        )
    }

    private fun checkRetroEmulatorPathReadOnly(
        backup: GameBackup,
        rootFolderName: String?,
        settings: AppSettings
    ): Mq1PathCheckIssue? {
        val expectedSegments = EmulatorRomSupport.defaultTargetSegments(
            system = backup.system,
            settings = settings,
            customEmulatorId = backup.customEmulatorId
        )
        val expectedDir = "/${expectedSegments.joinToString("/")}"
        val primaryName = backup.primaryFileName
        val expectedPath = "$expectedDir/$primaryName"

        val relSegments = backup.relativeFolderLabel
            .trim()
            .trim('/')
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val rootSegments = rootFolderName.orEmpty()
            .trim()
            .trim('/')
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val combinedSegments = rootSegments + relSegments

        val currentFolderPath = if (relSegments.isEmpty()) "/" else "/${relSegments.joinToString("/")}"
        val currentPath = if (currentFolderPath == "/") "/$primaryName" else "$currentFolderPath/$primaryName"

        val reasons = mutableListOf<String>()

        // Check whether relative path (or root+relative path) contains the expected emulator folder sequence
        val matchesExpectedFolder = containsSegmentSequence(relSegments, expectedSegments) ||
            containsSegmentSequence(combinedSegments, expectedSegments)
        if (!matchesExpectedFolder) {
            reasons.add("Nicht im konfigurierten Emulator-Ordner $expectedDir/")
        }

        if (relSegments.any { SAF_DUPLICATE_SUFFIX_REGEX.containsMatchIn(it) }) {
            reasons.add("Ordnername enthält SAF-Duplikat-Zusatz „(1)“")
        }

        val partsToCheck = if (backup.parts.isNotEmpty()) backup.parts else emptyList()
        val safDupPart = partsToCheck.firstOrNull { SAF_DUPLICATE_SUFFIX_REGEX.containsMatchIn(it.fileName) }
        if (safDupPart != null) {
            reasons.add("Dateiname „${safDupPart.fileName}“ enthält SAF-Duplikat-Zusatz „(1)“")
        }

        if (backup.format == DiscFormat.ZIP_ROM && EmulatorRomSupport.shouldExtractZip(backup, settings)) {
            reasons.add("ZIP-Archiv noch nicht entpackt (Auto-Unzip für ${backup.systemDisplayLabel} aktiv)")
        }

        if (reasons.isEmpty()) return null

        return Mq1PathCheckIssue(
            title = backup.displayTitle,
            gameId = backup.gameId,
            system = backup.system,
            currentPath = currentPath,
            expectedPath = expectedPath,
            reason = reasons.joinToString(" • "),
            systemLabel = backup.systemDisplayLabel
        )
    }

    private fun containsSegmentSequence(haystack: List<String>, needle: List<String>): Boolean {
        if (needle.isEmpty()) return true
        if (haystack.size < needle.size) return false
        for (start in 0..(haystack.size - needle.size)) {
            val match = needle.indices.all { offset ->
                haystack[start + offset].equals(needle[offset], ignoreCase = true)
            }
            if (match) return true
        }
        return false
    }

    fun checkBackupsMq1Paths(
        backups: List<GameBackup>,
        targetLabel: String,
        rootFolderName: String? = null,
        settings: AppSettings = AppSettings()
    ): Mq1PathCheckReport {
        val auditedBackups = backups.filter { backup ->
            (backup.system.isNintendoDisc || backup.system.isRetroEmulator) &&
                settings.isBackupSystemEnabled(backup)
        }
        val issues = auditedBackups.mapNotNull { backup ->
            checkBackupMq1Path(
                backup = backup,
                rootFolderName = rootFolderName ?: backup.mountDisplayName,
                settings = settings
            )
        }
        return Mq1PathCheckReport(
            targetLabel = targetLabel,
            totalChecked = auditedBackups.size,
            validCount = (auditedBackups.size - issues.size).coerceAtLeast(0),
            issues = issues
        )
    }

    fun summarizeStandardDefaults(settings: AppSettings): String {
        val drive = settings.targetDriveName ?: "Zielordner wählen"
        if (!settings.autoConvertAndFormat) {
            return "Ziel: $drive • Auto-Konvertieren: AUS (1:1 unverändert kopieren)"
        }
        val split = settings.defaultSplitPreset.label.substringBefore(" (")
        val sectorMiB = 1 shl (settings.wbfsSectorShift - 20)
        val n64Dir = EmulatorRomSupport.effectiveTargetPathDisplay(ConsoleSystem.N64, settings)
        val scrubDesc = buildList {
            if (settings.defaultConvertWiiIsoToWbfs) add("Wii → WBFS")
            add("GC → game.iso")
            add("N64 → .z64")
            if (settings.autoExtractRetroZipOnTransfer) add("Archive entpacken")
            if (settings.scrubEmptyBlocksOnWbfs) add("Scrub")
            if (settings.scrubUpdatePartitions) add("ohne Update")
        }.joinToString(", ")
        return "Ziel: $drive • Auto: AN ($scrubDesc) • Split: $split • ${sectorMiB} MiB • N64: $n64Dir"
    }

    /**
     * Detects duplicate backups sharing the same Game ID and Disc number across mounted folders.
     */
    fun findDuplicateGameIds(backups: List<GameBackup>): Map<String, List<GameBackup>> {
        return backups
            .filter { it.gameId.length >= 4 && !it.gameId.contains('?') }
            .groupBy { "${it.gameId}_D${it.discNumber}" }
            .filterValues { it.size > 1 }
    }

    fun generateGameListReport(backups: List<GameBackup>, asCsv: Boolean): String {
        val sorted = backups.sortedBy { it.displayTitle.lowercase() }
        return if (asCsv) {
            buildString {
                appendLine("GameID,Title,System,Region,Format,SizeBytes,SizeFormatted,Verification,RelativeFolder")
                sorted.forEach { b ->
                    val safeTitle = "\"${b.displayTitle.replace("\"", "\"\"")}\""
                    val safeFolder = "\"${b.relativeFolderLabel.replace("\"", "\"\"")}\""
                    appendLine(
                        "${b.gameId},$safeTitle,${b.system.label},${b.region.shortCode},${b.format.name},${b.totalSizeBytes},${BinaryUtils.formatByteSize(b.totalSizeBytes)},${b.verificationState.label},$safeFolder"
                    )
                }
            }
        } else {
            buildString {
                appendLine("=== Wii Manager Mobile Game Library (${sorted.size} Backup(s)) ===")
                appendLine("Total Size: ${BinaryUtils.formatByteSize(sorted.sumOf { it.totalSizeBytes })}")
                appendLine()
                sorted.forEach { b ->
                    appendLine("[${b.gameId}] ${b.displayTitle} (${b.system.label} / ${b.region.shortCode})")
                    appendLine("   Format: ${b.format.name} | Size: ${BinaryUtils.formatByteSize(b.totalSizeBytes)} | Status: ${b.verificationState.label} | Folder: ${b.relativeFolderLabel}")
                }
            }
        }
    }

    suspend fun exportGameListToSaf(
        context: Context,
        targetRootUri: Uri,
        backups: List<GameBackup>,
        asCsv: Boolean
    ): String = withContext(Dispatchers.IO) {
        val fileName = if (asCsv) "games_list.csv" else "games_list.txt"
        val mime = if (asCsv) "text/csv" else "text/plain"
        val content = generateGameListReport(backups, asCsv).toByteArray(Charsets.UTF_8)
        val rootDir = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, targetRootUri)
            ?: throw IOException("Zielordner nicht zugreifbar")
        val outDoc = SafTreeHelper.createOrReplaceFile(context, rootDir, fileName, mime)
        try {
            context.contentResolver.openFileDescriptor(outDoc.uri, "w")?.use { pfd ->
                BufferedOutputStream(FileOutputStream(pfd.fileDescriptor)).use { out ->
                    out.write(content)
                    out.flush()
                }
            } ?: throw IOException("Konnte $fileName nicht schreiben")
            fileName
        } catch (t: Throwable) {
            SafTreeHelper.deleteDocumentSafely(context, outDoc.uri)
            throw t
        }
    }
}
