package com.example.repository

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.io.DiscHeaderParser
import com.example.io.SafFileNode
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.DiscPart
import com.example.model.DiscVerificationReport
import com.example.model.GameBackup
import com.example.model.MountedFolder
import com.example.model.VerificationState
import com.example.model.WadFileInfo
import com.example.tools.EmulatorRomSupport
import com.example.tools.WadProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class FolderScanResult(
    val backups: List<GameBackup>,
    val wads: List<WadFileInfo>
)

class BackupLibraryRepository(private val context: Context) {

    private data class SplitGroupKey(
        val parentUri: String,
        val baseKey: String,
        val groupKind: String
    )

    private val wbfsPartRegex = Regex("^(.+)\\.(wbfs|wbf(\\d+))$", RegexOption.IGNORE_CASE)
    private val dotIndexPartRegex = Regex("^(.+\\.(?:nkit\\.(?:iso|gcz)|iso|gcm|ciso|gcz|wia|rvz))\\.(\\d+)$", RegexOption.IGNORE_CASE)
    private val partTagRegex = Regex("^(.+)\\.part(\\d+)\\.(nkit\\.iso|nkit\\.gcz|iso|gcm|wbfs|ciso|gcz|wia|rvz)$", RegexOption.IGNORE_CASE)
    private val supportedSingleExt = setOf("iso", "gcm", "wbfs", "ciso", "gcz", "wia", "rvz", "chd") +
        EmulatorRomSupport.ALL_UNAMBIGUOUS_RETRO_EXTENSIONS +
        EmulatorRomSupport.ARCHIVE_EXTENSIONS

    suspend fun scanMountedFolders(
        folders: List<MountedFolder>,
        settings: AppSettings = AppSettings(),
        onStatusUpdate: (String) -> Unit
    ): FolderScanResult = withContext(Dispatchers.IO) {
        val activeCustom = settings.activeCustomEmulators()
        val customExts = activeCustom.flatMap { it.normalizedExtensions }.toSet()
        val discovered = mutableListOf<GameBackup>()
        val discoveredWads = mutableListOf<WadFileInfo>()
        for (folder in folders) {
            ensureActive()
            onStatusUpdate("Scanning ${folder.displayName}…")
            val rootUri = Uri.parse(folder.uriString)
            val allFiles = SafTreeHelper.scanTreeRecursively(context, rootUri) { rel ->
                onProgressFolderStatus(onStatusUpdate, folder.displayName, rel)
            }

            val grouped = groupDiscFiles(allFiles, customExts)
            for ((_, nodesWithIndex) in grouped) {
                ensureActive()
                val sorted = nodesWithIndex.sortedBy { it.second }
                val firstNode = sorted.first().first
                val parts = sorted.map { (node, idx) ->
                    DiscPart(
                        uriString = node.uri.toString(),
                        fileName = node.name,
                        sizeBytes = node.sizeBytes,
                        partIndex = idx
                    )
                }
                val backup = DiscHeaderParser.parseBackupGroup(
                    context = context,
                    parts = parts,
                    rootMountUri = rootUri,
                    relativeFolder = firstNode.relativeFolder,
                    parentFolderUri = firstNode.parentUri,
                    lastModifiedMillis = sorted.maxOf { it.first.lastModifiedMillis },
                    customEmulators = activeCustom
                ).copy(
                    sourceType = folder.sourceType,
                    mountDisplayName = folder.displayName
                )
                // Skip unrelated ZIP archives (e.g. Homebrew zips, APKs, generic docs)
                if (backup.format == DiscFormat.ZIP_ROM && backup.system == ConsoleSystem.UNKNOWN) {
                    continue
                }
                discovered.add(backup)
            }

            // Detect .wad files automatically for the WAD Manager & Splitter
            allFiles
                .filter { !it.isDirectory && it.name.endsWith(".wad", ignoreCase = true) }
                .forEach { wadNode ->
                    ensureActive()
                    runCatching {
                        WadProcessor.inspectWad(context, wadNode.uri, wadNode.name)
                    }.getOrNull()?.let { discoveredWads.add(it) }
                }
        }
        val dedupedBackups = discovered
            .distinctBy { it.primaryUriString }
            .sortedWith(compareBy<GameBackup> { it.displayTitle.lowercase() }.thenBy { it.gameId })
        val dedupedWads = discoveredWads
            .distinctBy { it.uriString }
            .sortedBy { it.fileName.lowercase() }
        FolderScanResult(
            backups = dedupedBackups,
            wads = dedupedWads
        )
    }

    private fun onProgressFolderStatus(
        onStatusUpdate: (String) -> Unit,
        displayName: String,
        rel: String
    ) {
        onStatusUpdate("$displayName: $rel")
    }

    /**
     * Parses standalone SAF document URIs picked from internal storage / Downloads via OpenMultipleDocuments.
     * Groups any selected split parts (e.g. .wbfs + .wbf1) and extracts real disc metadata.
     */
    suspend fun parsePickedDocumentsForImport(
        uris: List<Uri>,
        settings: AppSettings = AppSettings()
    ): List<GameBackup> = withContext(Dispatchers.IO) {
        val activeCustom = settings.activeCustomEmulators()
        val customExts = activeCustom.flatMap { it.normalizedExtensions }.toSet()
        val nodes = uris.mapNotNull { uri ->
            val doc = DocumentFile.fromSingleUri(context, uri)
            val name = doc?.name ?: uri.lastPathSegment ?: return@mapNotNull null
            val size = doc?.length()?.takeIf { it > 0L } ?: runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            }.getOrDefault(0L)
            SafFileNode(
                uri = uri,
                name = name,
                mimeType = doc?.type ?: "application/octet-stream",
                sizeBytes = size,
                lastModifiedMillis = doc?.lastModified() ?: System.currentTimeMillis(),
                isDirectory = false,
                parentUri = uri,
                relativeFolder = "Internal / Picked"
            )
        }
        // Group split parts sharing the same base name even across DocumentProvider single URIs
        val normalizedForGrouping = nodes.map { it.copy(parentUri = Uri.parse("import://picked")) }
        val grouped = groupDiscFiles(normalizedForGrouping, customExts)
        grouped.values.mapNotNull { nodesWithIndex ->
            val sorted = nodesWithIndex.sortedBy { it.second }
            val firstNode = sorted.first().first
            val detectedSource = SafTreeHelper.detectStorageSourceType(context, firstNode.uri)
            val parts = sorted.map { (node, idx) ->
                DiscPart(
                    uriString = node.uri.toString(),
                    fileName = node.name,
                    sizeBytes = node.sizeBytes,
                    partIndex = idx
                )
            }
            val parsed = DiscHeaderParser.parseBackupGroup(
                context = context,
                parts = parts,
                rootMountUri = Uri.parse("import://picked"),
                relativeFolder = detectedSource.label,
                parentFolderUri = firstNode.parentUri,
                lastModifiedMillis = sorted.maxOf { it.first.lastModifiedMillis },
                customEmulators = activeCustom
            ).copy(
                sourceType = detectedSource,
                mountDisplayName = detectedSource.label
            )
            if (parsed.format == DiscFormat.ZIP_ROM && parsed.system == ConsoleSystem.UNKNOWN) {
                null
            } else {
                parsed
            }
        }
    }

    private fun groupDiscFiles(
        files: List<SafFileNode>,
        customExtensions: Set<String> = emptySet()
    ): Map<SplitGroupKey, List<Pair<SafFileNode, Int>>> {
        val map = LinkedHashMap<SplitGroupKey, MutableList<Pair<SafFileNode, Int>>>()
        val cueNodes = mutableListOf<SafFileNode>()
        val binNodes = mutableListOf<SafFileNode>()

        for (node in files) {
            val name = node.name
            val wbfsMatch = wbfsPartRegex.matchEntire(name)
            if (wbfsMatch != null) {
                val base = wbfsMatch.groupValues[1]
                val indexStr = wbfsMatch.groupValues[3]
                val idx = if (indexStr.isEmpty()) 0 else indexStr.toIntOrNull() ?: 0
                val key = SplitGroupKey(node.parentUri.toString(), base.lowercase(), "WBFS")
                map.getOrPut(key) { mutableListOf() }.add(node to idx)
                continue
            }

            val dotMatch = dotIndexPartRegex.matchEntire(name)
            if (dotMatch != null) {
                val base = dotMatch.groupValues[1]
                val idx = dotMatch.groupValues[2].toIntOrNull() ?: 0
                val key = SplitGroupKey(node.parentUri.toString(), base.lowercase(), "DOT")
                map.getOrPut(key) { mutableListOf() }.add(node to idx)
                continue
            }

            val partMatch = partTagRegex.matchEntire(name)
            if (partMatch != null) {
                val base = "${partMatch.groupValues[1]}.${partMatch.groupValues[3]}"
                val idx = partMatch.groupValues[2].toIntOrNull() ?: 0
                val key = SplitGroupKey(node.parentUri.toString(), base.lowercase(), "PART")
                map.getOrPut(key) { mutableListOf() }.add(node to idx)
                continue
            }

            val ext = name.substringAfterLast('.', "").lowercase()
            when {
                ext == "cue" -> cueNodes.add(node)
                ext == "bin" -> binNodes.add(node)
                ext in supportedSingleExt || ext in customExtensions -> {
                    val key = SplitGroupKey(node.parentUri.toString(), name.lowercase(), "SINGLE")
                    map.getOrPut(key) { mutableListOf() }.add(node to 0)
                }
            }
        }

        // Pair .cue sheets with their referenced/matching .bin track files in the same folder
        val claimedBinUris = HashSet<String>()
        val binsByParent = binNodes.groupBy { it.parentUri.toString() }
        for (cue in cueNodes) {
            val parentKey = cue.parentUri.toString()
            val siblings = binsByParent[parentKey].orEmpty()
            val cueStem = cue.name.substringBeforeLast('.').lowercase()

            val referencedNames = readCueReferencedFileNames(cue.uri)
            val matchedBins = mutableListOf<SafFileNode>()
            if (referencedNames.isNotEmpty()) {
                for (refName in referencedNames) {
                    val found = siblings.firstOrNull {
                        it.name.equals(refName, ignoreCase = true) && it.uri.toString() !in claimedBinUris
                    }
                    if (found != null) {
                        matchedBins.add(found)
                        claimedBinUris.add(found.uri.toString())
                    }
                }
            }
            if (matchedBins.isEmpty()) {
                siblings.filter { bin ->
                    val binStem = bin.name.substringBeforeLast('.').lowercase()
                    bin.uri.toString() !in claimedBinUris &&
                        (binStem == cueStem || binStem.startsWith("$cueStem (track") || binStem.startsWith("${cueStem}_track"))
                }.sortedBy { it.name.lowercase() }.forEach { bin ->
                    matchedBins.add(bin)
                    claimedBinUris.add(bin.uri.toString())
                }
            }

            val key = SplitGroupKey(parentKey, cue.name.lowercase(), "CUE_BIN")
            val groupList = map.getOrPut(key) { mutableListOf() }
            groupList.add(cue to 0)
            matchedBins.forEachIndexed { idx, bin ->
                groupList.add(bin to (idx + 1))
            }
        }

        // Any standalone .bin files (without a matching .cue) remain selectable/scannable
        for (bin in binNodes) {
            if (bin.uri.toString() !in claimedBinUris) {
                val key = SplitGroupKey(bin.parentUri.toString(), bin.name.lowercase(), "BIN_SINGLE")
                map.getOrPut(key) { mutableListOf() }.add(bin to 0)
            }
        }

        return map
    }

    private fun readCueReferencedFileNames(cueUri: Uri): List<String> {
        return runCatching {
            context.contentResolver.openInputStream(cueUri)?.use { input ->
                val buf = ByteArray(16_384)
                val n = input.read(buf)
                if (n > 0) {
                    EmulatorRomSupport.parseCueReferencedFiles(String(buf, 0, n, Charsets.UTF_8))
                } else {
                    emptyList()
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun deleteBackup(backup: GameBackup): Boolean = withContext(Dispatchers.IO) {
        var allOk = true
        for (part in backup.parts) {
            val deleted = SafTreeHelper.deleteDocumentSafely(context, Uri.parse(part.uriString))
            if (!deleted) allOk = false
        }
        allOk
    }

    /**
     * Strictly read-only recursive scan of a single SAF target drive for Path Checker auditing.
     * Covers Wii (/wbfs/), GameCube (/games/), and active built-in/custom emulator folders.
     * Never renames, moves, creates, or modifies any file or directory.
     */
    suspend fun scanTargetDriveReadOnly(
        rootUri: Uri,
        displayName: String,
        settings: AppSettings = AppSettings(),
        onStatusUpdate: (String) -> Unit = {}
    ): List<GameBackup> = withContext(Dispatchers.IO) {
        val activeCustom = settings.activeCustomEmulators()
        val customExts = activeCustom.flatMap { it.normalizedExtensions }.toSet()
        val detectedSource = SafTreeHelper.detectStorageSourceType(context, rootUri)
        val allFiles = SafTreeHelper.scanTreeRecursively(context, rootUri) { rel ->
            onStatusUpdate("$displayName: $rel")
        }
        val grouped = groupDiscFiles(allFiles, customExts)
        val discovered = mutableListOf<GameBackup>()
        for ((_, nodesWithIndex) in grouped) {
            ensureActive()
            val sorted = nodesWithIndex.sortedBy { it.second }
            val firstNode = sorted.first().first
            val parts = sorted.map { (node, idx) ->
                DiscPart(
                    uriString = node.uri.toString(),
                    fileName = node.name,
                    sizeBytes = node.sizeBytes,
                    partIndex = idx
                )
            }
            val backup = DiscHeaderParser.parseBackupGroup(
                context = context,
                parts = parts,
                rootMountUri = rootUri,
                relativeFolder = firstNode.relativeFolder,
                parentFolderUri = firstNode.parentUri,
                lastModifiedMillis = sorted.maxOf { it.first.lastModifiedMillis },
                customEmulators = activeCustom
            ).copy(
                sourceType = detectedSource,
                mountDisplayName = displayName
            )
            if (backup.format == DiscFormat.ZIP_ROM && backup.system == ConsoleSystem.UNKNOWN) {
                continue
            }
            if ((backup.system.isNintendoDisc || backup.system.isRetroEmulator) &&
                settings.isBackupSystemEnabled(backup)
            ) {
                discovered.add(backup)
            }
        }
        discovered
            .distinctBy { it.primaryUriString }
            .sortedWith(compareBy<GameBackup> { it.displayTitle.lowercase() }.thenBy { it.gameId })
    }

    fun applyVerificationReport(backup: GameBackup, report: DiscVerificationReport): GameBackup {
        val state = when {
            !report.isValid -> VerificationState.CORRUPT
            report.sha1Hex != null -> VerificationState.VERIFIED_FULL
            else -> VerificationState.HEADER_OK
        }
        return backup.copy(
            verificationState = state,
            lastCrc32Hex = report.crc32Hex ?: backup.lastCrc32Hex,
            lastSha1Hex = report.sha1Hex ?: backup.lastSha1Hex,
            issues = if (report.isValid) emptyList() else report.diagnostics
        )
    }
}
