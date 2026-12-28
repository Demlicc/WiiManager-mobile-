package com.example.repository

import android.content.Context
import android.net.Uri
import com.example.io.BinaryUtils
import com.example.io.DiscHeaderParser
import com.example.io.DiscVerifier
import com.example.io.HomebrewClient
import com.example.io.NativeDiscCodec
import com.example.io.RvzWiaDecoder
import com.example.io.SafTreeHelper
import com.example.io.SplitMergeEngine
import com.example.io.TransferProgressListener
import com.example.io.WbfsCodec
import com.example.io.WiiloadClient
import com.example.io.WiiloadErrorKind
import com.example.io.WiiloadException
import com.example.io.LocaleHelper
import com.example.R
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.BufferedInputStream
import com.example.model.AppSettings
import com.example.model.BackupJob
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.DiscPart
import com.example.model.DiscVerificationReport
import com.example.model.GameBackup
import com.example.model.HomebrewApp
import com.example.model.JobOperationType
import com.example.model.JobStatus
import com.example.model.LogEntry
import com.example.model.LogSeverity
import com.example.model.Mq1Naming
import com.example.model.WadFileInfo
import com.example.tools.CheatCodeManager
import com.example.tools.EmulatorRomSupport
import com.example.tools.WadProcessor
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class JobQueueManager(
    private val context: Context,
    private val onVerificationCompleted: (String, DiscVerificationReport) -> Unit,
    private val onLibraryMutated: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logSeq = AtomicLong(1L)

    private val _jobs = MutableStateFlow<List<BackupJob>>(emptyList())
    val jobs: StateFlow<List<BackupJob>> = _jobs.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val runningHandles = LinkedHashMap<String, Job>()
    private val pendingActions = ArrayDeque<Pair<String, suspend (String) -> Unit>>()
    private var processorJob: Job? = null

    fun log(severity: LogSeverity, tag: String, message: String, detail: String? = null) {
        val entry = LogEntry(
            id = logSeq.getAndIncrement(),
            timestampMillis = System.currentTimeMillis(),
            severity = severity,
            tag = tag,
            message = message,
            detail = detail
        )
        _logs.update { current -> (listOf(entry) + current).take(300) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun clearFinishedJobs() {
        _jobs.update { list -> list.filterNot { it.status.isTerminal } }
    }

    fun cancelJob(jobId: String) {
        runningHandles[jobId]?.cancel(CancellationException("Cancelled by user"))
        val removedFromPending = synchronized(pendingActions) {
            val iter = pendingActions.iterator()
            var found = false
            while (iter.hasNext()) {
                if (iter.next().first == jobId) {
                    iter.remove()
                    found = true
                }
            }
            found
        }
        if (removedFromPending) {
            updateJob(jobId) {
                it.copy(
                    status = JobStatus.CANCELLED,
                    finishedAtMillis = System.currentTimeMillis(),
                    stageDescription = "Cancelled before start"
                )
            }
            log(LogSeverity.WARNING, "QUEUE", "Cancelled queued job $jobId")
        }
    }

    /**
     * Enqueues a strictly in-memory simulation job for Demo Mode (ZERO disk/SAF I/O).
     * Animates progress from 0% to 100% over ~2.4 seconds and emits a [DEMO] log entry.
     */
    fun enqueueDemoSimulation(
        backup: GameBackup,
        operationLabel: String,
        targetPath: String,
        stageReading: String,
        stageProcessing: String,
        stageVerifying: String,
        doneSummary: String,
        cancelledSummary: String,
        logMessage: String,
        isWarning: Boolean
    ) {
        val jobId = "demo_sim_${UUID.randomUUID().toString().take(8)}"
        val totalBytes = backup.totalSizeBytes.coerceAtLeast(1024L * 1024L)
        val initialJob = BackupJob(
            id = jobId,
            title = "[$operationLabel] ${backup.displayTitle}",
            gameId = backup.gameId,
            operation = JobOperationType.TRANSFER_ORGANIZED,
            sourceSummary = backup.primaryFileName,
            targetSummary = targetPath,
            status = JobStatus.RUNNING,
            bytesProcessed = 0L,
            totalBytes = totalBytes,
            speedBytesPerSec = 0.0,
            etaSeconds = 2L,
            currentFileName = backup.primaryFileName,
            stageDescription = stageReading
        )
        _jobs.update { current -> listOf(initialJob) + current }
        log(
            severity = if (isWarning) LogSeverity.WARNING else LogSeverity.INFO,
            tag = "DEMO",
            message = logMessage,
            detail = targetPath
        )

        val simHandle = scope.launch {
            try {
                val steps = 12
                val stepDelayMs = 200L
                for (step in 1..steps) {
                    kotlinx.coroutines.delay(stepDelayMs)
                    val fraction = step.toDouble() / steps.toDouble()
                    val processed = (totalBytes * fraction).toLong().coerceAtMost(totalBytes)
                    val remainingSteps = steps - step
                    val eta = ((remainingSteps * stepDelayMs) / 1000.0).toLong().coerceAtLeast(0L)
                    val stage = when {
                        step <= 3 -> stageReading
                        step <= 9 -> stageProcessing
                        else -> stageVerifying
                    }
                    val speed = processed.toDouble() / ((step * stepDelayMs) / 1000.0).coerceAtLeast(0.1)
                    updateJob(jobId) { job ->
                        job.copy(
                            bytesProcessed = processed,
                            speedBytesPerSec = speed,
                            etaSeconds = eta,
                            stageDescription = stage
                        )
                    }
                }
                updateJob(jobId) { job ->
                    job.copy(
                        status = JobStatus.COMPLETED,
                        bytesProcessed = totalBytes,
                        speedBytesPerSec = 0.0,
                        etaSeconds = null,
                        stageDescription = "",
                        resultSummary = doneSummary,
                        finishedAtMillis = System.currentTimeMillis()
                    )
                }
                log(
                    severity = if (isWarning) LogSeverity.WARNING else LogSeverity.SUCCESS,
                    tag = "DEMO",
                    message = doneSummary,
                    detail = backup.primaryFileName
                )
            } catch (_: CancellationException) {
                updateJob(jobId) { job ->
                    job.copy(
                        status = JobStatus.CANCELLED,
                        stageDescription = cancelledSummary,
                        finishedAtMillis = System.currentTimeMillis()
                    )
                }
                log(
                    severity = LogSeverity.WARNING,
                    tag = "DEMO",
                    message = cancelledSummary,
                    detail = backup.primaryFileName
                )
            } finally {
                runningHandles.remove(jobId)
            }
        }
        runningHandles[jobId] = simHandle
    }

    private fun resolveGameBaseSubdir(
        targetRootUri: Uri,
        targetRootName: String,
        system: ConsoleSystem
    ): List<String> {
        val treeDocId = runCatching {
            android.provider.DocumentsContract.getTreeDocumentId(targetRootUri)
        }.getOrNull()
        return SafTreeHelper.resolveGameBaseSubdir(
            treeDocId = treeDocId,
            targetRootName = targetRootName,
            isGameCube = system == ConsoleSystem.GAMECUBE
        )
    }

    /**
     * Automatic mq1 & Wii Emulator layout:
     * - Wii: `<Target>/wbfs/<Full Title> [<GAMEID>]/<GAMEID>.wbfs` (and `.wbf1`, `.wbf2` if split)
     * - GameCube: `<Target>/games/<Full Title> [<GAMEID>]/game.iso` (or `disc2.iso`) — auto-converts RVZ/WIA/GCM/CISO -> ISO
     * - Retro Emulators: `<Target>/<emulator-folder>/<rom>` (auto-unzips console ROM ZIPs, keeps Arcade ZIPs packed)
     */
    fun enqueueTransferOrganized(
        backup: GameBackup,
        targetRootUri: Uri,
        targetRootName: String,
        convertToWbfsForWii: Boolean,
        scrubEmptyBlocks: Boolean,
        scrubUpdatePartitions: Boolean,
        wbfsSectorShift: Int,
        splitBytes: Long,
        settings: AppSettings,
        customFolderName: String? = null,
        customFileBaseName: String? = null,
        extractRetroZip: Boolean? = null,
        autoConvertAndFormat: Boolean = settings.autoConvertAndFormat
    ) {
        // When "Auto-Konvertieren / Formatieren" is OFF: copy all source part(s) 1:1 unmodified
        if (!autoConvertAndFormat) {
            val partHint = if (backup.parts.size > 1) " (+${backup.parts.size - 1} Teil(e))" else ""
            enqueueInternal(
                title = backup.displayTitle,
                gameId = backup.gameId,
                operation = JobOperationType.COPY_RAW_UNMODIFIED,
                sourceSummary = "${backup.systemDisplayLabel} • ${backup.format.name} (${BinaryUtils.formatByteSize(backup.totalSizeBytes)})",
                targetSummary = "$targetRootName/${backup.primaryFileName}$partHint (1:1)",
                totalBytes = backup.totalSizeBytes.coerceAtLeast(1L)
            ) { jobId ->
                val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, emptyList())
                val listener = createProgressListener(jobId)
                val res = EmulatorRomSupport.copyRawPartsUnmodifiedToTarget(
                    context = context,
                    backup = backup,
                    targetDir = targetDir,
                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                    progressListener = listener
                )
                "1:1 unverändert kopiert (${res.writtenFiles.size} Datei(en), ${BinaryUtils.formatByteSize(res.totalBytesWritten)}) -> $targetRootName/${res.writtenFiles.firstOrNull().orEmpty()}"
            }
            return
        }

        // Retro Emulator ROM / Disc / Archive transfer branch (completely separate from Wii/GC)
        if (backup.system.isRetroEmulator) {
            val shouldExtract = extractRetroZip ?: EmulatorRomSupport.shouldExtractZip(backup, settings)
            val treeDocId = runCatching {
                android.provider.DocumentsContract.getTreeDocumentId(targetRootUri)
            }.getOrNull()
            val emuSegments = EmulatorRomSupport.resolveTargetSubdir(
                system = backup.system,
                settings = settings,
                treeDocId = treeDocId,
                targetRootName = targetRootName,
                customEmulatorId = backup.customEmulatorId
            )
            val subPath = emuSegments.joinToString("/")
            val targetDisplayPath = if (subPath.isEmpty()) targetRootName else "$targetRootName/$subPath"
            val op = if (shouldExtract && backup.format == DiscFormat.ZIP_ROM) {
                JobOperationType.EXTRACT_RETRO_ZIP
            } else {
                JobOperationType.TRANSFER_RETRO_ROM
            }
            val expectedOutName = if (backup.system == ConsoleSystem.N64 && backup.format != DiscFormat.ZIP_ROM) {
                EmulatorRomSupport.resolveN64TargetFileName(backup.primaryFileName, autoConvertN64ToZ64 = true)
            } else {
                backup.primaryFileName
            }

            enqueueInternal(
                title = backup.displayTitle,
                gameId = backup.gameId,
                operation = op,
                sourceSummary = "${backup.systemDisplayLabel} • ${backup.format.name} (${BinaryUtils.formatByteSize(backup.totalSizeBytes)})",
                targetSummary = if (shouldExtract && backup.format == DiscFormat.ZIP_ROM) {
                    "$targetDisplayPath/ (entpackt)"
                } else {
                    "$targetDisplayPath/$expectedOutName"
                },
                totalBytes = if (shouldExtract) {
                    backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
                } else {
                    backup.totalSizeBytes
                }
            ) { jobId ->
                val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, emuSegments)
                val listener = createProgressListener(jobId)
                val res = EmulatorRomSupport.transferRetroRomToTarget(
                    context = context,
                    backup = backup,
                    targetDir = targetDir,
                    extractZip = shouldExtract,
                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                    progressListener = listener,
                    autoConvertN64ToZ64 = true
                )
                val verb = when {
                    res.wasExtractedFromZip && res.wasN64ConvertedToZ64 -> "Entpackt & N64 → .z64"
                    res.wasExtractedFromZip && res.wasCueAutoGenerated -> "Entpackt & Auto-CUE erstellt"
                    res.wasExtractedFromZip -> "Entpackt"
                    res.wasN64ConvertedToZ64 -> "N64 → .z64 konvertiert"
                    res.wasCueAutoGenerated -> "Kopiert & Auto-CUE erstellt"
                    else -> "Übertragen"
                }
                "$verb (${res.writtenFiles.size} Datei(en), ${BinaryUtils.formatByteSize(res.totalBytesWritten)}) -> $targetDisplayPath/${res.writtenFiles.firstOrNull().orEmpty()}"
            }
            return
        }

        // Wii / GameCube disc inside .zip/.7z/.gz archive:
        // - Sequential (.wbfs for Wii, .iso/.gcm for GameCube): 0 MB direct streaming to USB/SD
        // - Random-access (.rvz/.wia/.gcz/.ciso or Wii .iso->.wbfs): smart temp in wmm_stream_tmp with auto-cleanup
        if (backup.system.isNintendoDisc && backup.format == DiscFormat.ZIP_ROM) {
            val innerExtFromLabel = backup.compressionLabel
                ?.takeIf { it.contains("→") }
                ?.substringAfter("→")
                ?.substringBefore("(")
                ?.trim()
                ?.trimStart('.')
                ?.lowercase()
            val canStreamDirect = EmulatorRomSupport.canDirectStreamArchiveEntry(backup.system, innerExtFromLabel)
            enqueueInternal(
                title = backup.displayTitle,
                gameId = backup.gameId,
                operation = JobOperationType.EXTRACT_RETRO_ZIP,
                sourceSummary = "${backup.systemDisplayLabel} • ${backup.format.name} (${BinaryUtils.formatByteSize(backup.totalSizeBytes)})",
                targetSummary = if (canStreamDirect) {
                    "$targetRootName (${if (backup.system == ConsoleSystem.GAMECUBE) "/games/game.iso" else "/wbfs/*.wbfs"} • 0 MB Temp)"
                } else {
                    "$targetRootName (${if (backup.system == ConsoleSystem.GAMECUBE) "/games/game.iso" else "/wbfs/*.wbfs"})"
                },
                totalBytes = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
            ) { jobId ->
                val baseListener = createProgressListener(jobId)
                if (canStreamDirect) {
                    val baseSegments = resolveGameBaseSubdir(targetRootUri, targetRootName, backup.system)
                    val (resolvedId, relOut, written) = EmulatorRomSupport.streamNintendoSequentialDiscFromArchive(
                        context = context,
                        srcUri = Uri.parse(backup.primaryUriString),
                        archiveFileName = backup.primaryFileName,
                        targetRootUri = targetRootUri,
                        baseSubdirSegments = baseSegments,
                        fallbackSystem = backup.system,
                        fallbackGameId = backup.gameId,
                        fallbackTitle = backup.displayTitle,
                        customFolderName = customFolderName,
                        customFileBaseName = customFileBaseName,
                        expectedBytes = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes),
                        progressListener = baseListener
                    )
                    autoDeploySavedCheatsIfPresent(targetRootUri, resolvedId, backup.system)
                    return@enqueueInternal "Direkt-Streaming (0 MB Temp): $relOut (${BinaryUtils.formatByteSize(written)})"
                }

                val expectedTempBytes = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
                EmulatorRomSupport.ensureTempSpaceAvailable(context, expectedTempBytes, backup.primaryFileName)
                val tempDir = EmulatorRomSupport.getStreamTempDir(context)
                val tempFile = File.createTempFile("wmm_disc_", ".tmp", tempDir)
                try {
                    val (innerName, extractedBytes) = EmulatorRomSupport.extractFirstMatchingDiscEntryToTempFile(
                        context = context,
                        srcUri = Uri.parse(backup.primaryUriString),
                        archiveFileName = backup.primaryFileName,
                        targetTempFile = tempFile,
                        expectedBytes = expectedTempBytes,
                        ioBufferSizeBytes = EmulatorRomSupport.ARCHIVE_STREAM_BUFFER_BYTES,
                        progressListener = baseListener
                    )
                    val tempUri = Uri.fromFile(tempFile)
                    val tempPart = DiscPart(
                        uriString = tempUri.toString(),
                        fileName = innerName,
                        sizeBytes = extractedBytes,
                        partIndex = 0
                    )
                    val parsed = DiscHeaderParser.parseBackupGroup(
                        context = context,
                        parts = listOf(tempPart),
                        rootMountUri = tempUri,
                        relativeFolder = backup.relativeFolderLabel,
                        parentFolderUri = tempUri,
                        lastModifiedMillis = System.currentTimeMillis(),
                        customEmulators = settings.activeCustomEmulators()
                    )
                    val innerFormat = parsed.format
                    val resolvedSys = if (parsed.system.isNintendoDisc) parsed.system else backup.system
                    val folderName = Mq1Naming.sanitizeName(customFolderName ?: "")
                        .ifBlank { Mq1Naming.formatGameFolderName(parsed.displayTitle.ifBlank { backup.displayTitle }, parsed.gameId.ifBlank { backup.gameId }) }
                    val fileBase = Mq1Naming.sanitizeName(customFileBaseName ?: "")
                        .ifBlank { Mq1Naming.formatGameFileBaseName(parsed.gameId.ifBlank { backup.gameId }, parsed.displayTitle.ifBlank { backup.displayTitle }) }
                    val baseSegments = resolveGameBaseSubdir(targetRootUri, targetRootName, resolvedSys)
                    val segments = baseSegments + folderName
                    val subPath = segments.joinToString("/")
                    val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, segments)
                    val gcBase = if (resolvedSys == ConsoleSystem.GAMECUBE && customFileBaseName.isNullOrBlank()) {
                        if (parsed.discNumber == 0) "game" else "disc${parsed.discNumber + 1}"
                    } else {
                        fileBase
                    }

                    val innerIsRvzOrWia = innerFormat == DiscFormat.RVZ || innerFormat == DiscFormat.WIA
                    if (resolvedSys == ConsoleSystem.GAMECUBE) {
                        when {
                            innerIsRvzOrWia -> {
                                val res = RvzWiaDecoder.convertRvzToIso(
                                    context = context,
                                    sourceUri = tempUri,
                                    targetDir = targetDir,
                                    baseFileName = gcBase,
                                    maxSplitBytes = splitBytes,
                                    fallbackFileName = innerName,
                                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                                    progressListener = baseListener
                                )
                                "Entpackt & GameCube → ISO: $subPath/$gcBase.iso (${BinaryUtils.formatByteSize(res.totalOutputBytes)})"
                            }
                            innerFormat == DiscFormat.CISO -> {
                                val res = WbfsCodec.convertCisoToIso(
                                    context = context,
                                    sourceParts = listOf(tempPart),
                                    targetDir = targetDir,
                                    baseFileName = gcBase,
                                    maxSplitBytes = splitBytes,
                                    progressListener = baseListener
                                )
                                "Entpackt & GameCube CISO → ISO: $subPath/$gcBase.iso (${BinaryUtils.formatByteSize(res.bytesWritten)})"
                            }
                            else -> {
                                val res = SplitMergeEngine.splitOrCopy(
                                    context = context,
                                    sourceParts = listOf(tempPart),
                                    targetDir = targetDir,
                                    baseFileName = gcBase,
                                    format = DiscFormat.ISO,
                                    maxSplitBytes = splitBytes,
                                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                                    progressListener = baseListener
                                )
                                "Entpackt & GameCube ISO: $subPath/${res.outputParts.firstOrNull()?.fileName.orEmpty()} (${BinaryUtils.formatByteSize(res.totalOutputBytes)})"
                            }
                        }
                    } else {
                        when {
                            convertToWbfsForWii && innerFormat == DiscFormat.ISO -> {
                                val res = WbfsCodec.convertIsoToWbfs(
                                    context = context,
                                    sourceParts = listOf(tempPart),
                                    targetDir = targetDir,
                                    baseFileName = fileBase,
                                    maxSplitBytes = splitBytes,
                                    requestedSectorShift = wbfsSectorShift,
                                    scrubEmptyBlocks = scrubEmptyBlocks,
                                    scrubUpdatePartitions = scrubUpdatePartitions,
                                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                                    progressListener = baseListener
                                )
                                logWbfsBootVerification("ZIP→ISO→WBFS", parsed.gameId, res)
                                "Entpackt & Wii → WBFS: $subPath/$fileBase.wbfs (${res.outputParts.size} part(s), ${BinaryUtils.formatByteSize(res.bytesWritten)})"
                            }
                            convertToWbfsForWii && innerFormat == DiscFormat.CISO -> {
                                val res = WbfsCodec.convertCisoToWbfs(
                                    context = context,
                                    sourceParts = listOf(tempPart),
                                    targetDir = targetDir,
                                    baseFileName = fileBase,
                                    maxSplitBytes = splitBytes,
                                    progressListener = baseListener
                                )
                                logWbfsBootVerification("ZIP→CISO→WBFS", parsed.gameId, res)
                                "Entpackt & Wii CISO → WBFS: $subPath/$fileBase.wbfs (${res.outputParts.size} part(s))"
                            }
                            convertToWbfsForWii && innerIsRvzOrWia -> {
                                val res = RvzWiaDecoder.convertRvzToWbfs(
                                    context = context,
                                    sourceUri = tempUri,
                                    targetDir = targetDir,
                                    baseFileName = fileBase,
                                    maxSplitBytes = splitBytes,
                                    requestedSectorShift = wbfsSectorShift,
                                    scrubEmptyBlocks = scrubEmptyBlocks,
                                    scrubUpdatePartitions = scrubUpdatePartitions,
                                    fallbackFileName = innerName,
                                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                                    progressListener = baseListener
                                )
                                logWbfsBootVerification("ZIP→RVZ→WBFS", parsed.gameId, res)
                                "Entpackt & Wii RVZ/WIA → WBFS: $subPath/$fileBase.wbfs (${res.outputParts.size} part(s), ${BinaryUtils.formatByteSize(res.bytesWritten)})"
                            }
                            else -> {
                                val res = SplitMergeEngine.splitOrCopy(
                                    context = context,
                                    sourceParts = listOf(tempPart),
                                    targetDir = targetDir,
                                    baseFileName = fileBase,
                                    format = innerFormat,
                                    maxSplitBytes = splitBytes,
                                    ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                                    progressListener = baseListener
                                )
                                "Entpackt & übertragen -> $subPath/${res.outputParts.firstOrNull()?.fileName.orEmpty()}"
                            }
                        }
                    }
                } finally {
                    tempFile.delete()
                }
            }
            return
        }

        val isRvzOrWia = backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA
        val op = when {
            backup.system == ConsoleSystem.GAMECUBE && isRvzOrWia -> {
                JobOperationType.CONVERT_RVZ_TO_ISO
            }
            backup.system == ConsoleSystem.GAMECUBE && backup.format == DiscFormat.CISO -> {
                JobOperationType.CONVERT_CISO_TO_ISO
            }
            backup.system == ConsoleSystem.GAMECUBE && backup.format == DiscFormat.GCM -> {
                JobOperationType.CONVERT_GCM_TO_ISO
            }
            convertToWbfsForWii && backup.system == ConsoleSystem.WII && backup.format == DiscFormat.ISO -> {
                JobOperationType.CONVERT_ISO_TO_WBFS
            }
            convertToWbfsForWii && backup.system == ConsoleSystem.WII && backup.format == DiscFormat.CISO -> {
                JobOperationType.CONVERT_CISO_TO_WBFS
            }
            convertToWbfsForWii && backup.system == ConsoleSystem.WII && isRvzOrWia -> {
                JobOperationType.CONVERT_RVZ_TO_WBFS
            }
            isRvzOrWia -> {
                JobOperationType.CONVERT_RVZ_TO_ISO
            }
            else -> JobOperationType.TRANSFER_ORGANIZED
        }
        val folderName = Mq1Naming.sanitizeName(customFolderName ?: "")
            .ifBlank { Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId) }
        val fileBase = Mq1Naming.sanitizeName(customFileBaseName ?: "")
            .ifBlank { Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle) }
        val baseSegments = resolveGameBaseSubdir(targetRootUri, targetRootName, backup.system)
        val segments = baseSegments + folderName
        val subPath = segments.joinToString("/")
        val outExt = when (op) {
            JobOperationType.CONVERT_ISO_TO_WBFS,
            JobOperationType.CONVERT_CISO_TO_WBFS,
            JobOperationType.CONVERT_RVZ_TO_WBFS -> "wbfs"
            JobOperationType.CONVERT_RVZ_TO_ISO,
            JobOperationType.CONVERT_CISO_TO_ISO,
            JobOperationType.CONVERT_GCM_TO_ISO -> "iso"
            else -> if (backup.system == ConsoleSystem.GAMECUBE) {
                "iso"
            } else {
                backup.format.extension.ifBlank { "wbfs" }
            }
        }
        val displayFileBase = if (backup.system == ConsoleSystem.GAMECUBE && customFileBaseName.isNullOrBlank()) {
            if (backup.discNumber == 0) "game" else "disc${backup.discNumber + 1}"
        } else {
            fileBase
        }

        enqueueInternal(
            title = backup.displayTitle,
            gameId = backup.gameId,
            operation = op,
            sourceSummary = "${backup.format.name} (${BinaryUtils.formatByteSize(backup.totalSizeBytes)})",
            targetSummary = "$targetRootName/$subPath/$displayFileBase.$outExt",
            totalBytes = if (isRvzOrWia || (backup.system == ConsoleSystem.GAMECUBE && backup.format == DiscFormat.CISO)) {
                backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
            } else {
                backup.totalSizeBytes
            }
        ) { jobId ->
            val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, segments)
            val listener = createProgressListener(jobId)

            if (backup.system == ConsoleSystem.GAMECUBE) {
                when {
                    isRvzOrWia -> {
                        val srcUri = Uri.parse(backup.primaryUriString)
                        val res = RvzWiaDecoder.convertRvzToIso(
                            context = context,
                            sourceUri = srcUri,
                            targetDir = targetDir,
                            baseFileName = displayFileBase,
                            maxSplitBytes = splitBytes,
                            fallbackFileName = backup.primaryFileName,
                            ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                            progressListener = listener
                        )
                        "GameCube RVZ/WIA → ISO (Nintendont): $subPath/$displayFileBase.iso (${BinaryUtils.formatByteSize(res.totalOutputBytes)})"
                    }
                    backup.format == DiscFormat.CISO -> {
                        val res = WbfsCodec.convertCisoToIso(
                            context = context,
                            sourceParts = backup.parts,
                            targetDir = targetDir,
                            baseFileName = displayFileBase,
                            maxSplitBytes = splitBytes,
                            progressListener = listener
                        )
                        "GameCube CISO → ISO (Nintendont): $subPath/$displayFileBase.iso (${BinaryUtils.formatByteSize(res.bytesWritten)})"
                    }
                    else -> {
                        // GameCube .gcm and .iso are both written as uncompressed game.iso / disc2.iso for Nintendont
                        val result = SplitMergeEngine.splitOrCopy(
                            context = context,
                            sourceParts = backup.parts,
                            targetDir = targetDir,
                            baseFileName = displayFileBase,
                            format = DiscFormat.ISO,
                            maxSplitBytes = splitBytes,
                            ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                            progressListener = listener
                        )
                        val label = if (backup.format == DiscFormat.GCM) "GameCube GCM → ISO" else "GameCube ISO"
                        val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                        "$label (Nintendont): $subPath/${result.outputParts.firstOrNull()?.fileName.orEmpty()} (${BinaryUtils.formatByteSize(result.totalOutputBytes)})$cheatNote"
                    }
                }
            } else {
                when {
                    convertToWbfsForWii && backup.format == DiscFormat.ISO -> {
                        val res = WbfsCodec.convertIsoToWbfs(
                            context = context,
                            sourceParts = backup.parts,
                            targetDir = targetDir,
                            baseFileName = fileBase,
                            maxSplitBytes = splitBytes,
                            requestedSectorShift = wbfsSectorShift,
                            scrubEmptyBlocks = scrubEmptyBlocks,
                            scrubUpdatePartitions = scrubUpdatePartitions,
                            ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                            progressListener = listener
                        )
                        logWbfsBootVerification("ISO→WBFS", backup.gameId, res)
                        val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                        "mq1 WBFS created: $subPath/$fileBase.wbfs (${res.outputParts.size} part(s), ${BinaryUtils.formatByteSize(res.bytesWritten)})$cheatNote"
                    }
                    convertToWbfsForWii && backup.format == DiscFormat.CISO -> {
                        val res = WbfsCodec.convertCisoToWbfs(
                            context = context,
                            sourceParts = backup.parts,
                            targetDir = targetDir,
                            baseFileName = fileBase,
                            maxSplitBytes = splitBytes,
                            progressListener = listener
                        )
                        logWbfsBootVerification("CISO→WBFS", backup.gameId, res)
                        val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                        "mq1 CISO → WBFS: $subPath/$fileBase.wbfs (${res.outputParts.size} part(s))$cheatNote"
                    }
                    convertToWbfsForWii && isRvzOrWia -> {
                        val srcUri = Uri.parse(backup.primaryUriString)
                        val res = RvzWiaDecoder.convertRvzToWbfs(
                            context = context,
                            sourceUri = srcUri,
                            targetDir = targetDir,
                            baseFileName = fileBase,
                            maxSplitBytes = splitBytes,
                            requestedSectorShift = wbfsSectorShift,
                            scrubEmptyBlocks = scrubEmptyBlocks,
                            scrubUpdatePartitions = scrubUpdatePartitions,
                            fallbackFileName = backup.primaryFileName,
                            ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                            progressListener = listener
                        )
                        logWbfsBootVerification("RVZ→WBFS", backup.gameId, res)
                        val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                        "mq1 RVZ/WIA → WBFS: $subPath/$fileBase.wbfs (${res.outputParts.size} part(s), ${res.allocatedBlocks}/${res.totalBlocks} sectors, ${BinaryUtils.formatByteSize(res.bytesWritten)})$cheatNote"
                    }
                    isRvzOrWia -> {
                        val srcUri = Uri.parse(backup.primaryUriString)
                        val res = RvzWiaDecoder.convertRvzToIso(
                            context = context,
                            sourceUri = srcUri,
                            targetDir = targetDir,
                            baseFileName = fileBase,
                            maxSplitBytes = splitBytes,
                            fallbackFileName = backup.primaryFileName,
                            ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                            progressListener = listener
                        )
                        val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                        "mq1 RVZ/WIA → ISO: $subPath/$fileBase.iso (${res.outputParts.size} part(s), ${BinaryUtils.formatByteSize(res.totalOutputBytes)})$cheatNote"
                    }
                    else -> {
                        val res = SplitMergeEngine.splitOrCopy(
                            context = context,
                            sourceParts = backup.parts,
                            targetDir = targetDir,
                            baseFileName = fileBase,
                            format = backup.format,
                            maxSplitBytes = splitBytes,
                            ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                            progressListener = listener
                        )
                        val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                        "Transferred -> $subPath/${res.outputParts.firstOrNull()?.fileName.orEmpty()}$cheatNote"
                    }
                }
            }
        }
    }

    /**
     * Create / Convert backup using automatic mq1 folder + GAMEID file layout:
     * - Wii: `<destDir>/wbfs/<Title> [<GAMEID>]/<GAMEID>.<ext>`
     * - GameCube: `<destDir>/games/<Title> [<GAMEID>]/game.<ext>`
     * Supports per-job scrubbing & sector-size quick options directly from the Create dialog.
     */
    fun enqueueConversion(
        backup: GameBackup,
        targetFormat: DiscFormat,
        targetRootUri: Uri,
        targetDirName: String,
        splitBytes: Long,
        scrubEmptyBlocks: Boolean,
        scrubUpdatePartitions: Boolean,
        wbfsSectorShift: Int,
        settings: AppSettings
    ) {
        val op = when {
            backup.format == DiscFormat.ISO && targetFormat == DiscFormat.WBFS -> JobOperationType.CONVERT_ISO_TO_WBFS
            backup.format == DiscFormat.WBFS && targetFormat == DiscFormat.ISO -> JobOperationType.CONVERT_WBFS_TO_ISO
            backup.format == DiscFormat.ISO && targetFormat == DiscFormat.CISO -> JobOperationType.CONVERT_ISO_TO_CISO
            backup.format == DiscFormat.CISO && targetFormat == DiscFormat.ISO -> JobOperationType.CONVERT_CISO_TO_ISO
            backup.format == DiscFormat.CISO && targetFormat == DiscFormat.WBFS -> JobOperationType.CONVERT_CISO_TO_WBFS
            backup.format == DiscFormat.GCM && targetFormat == DiscFormat.ISO -> JobOperationType.CONVERT_GCM_TO_ISO
            (backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA) && targetFormat == DiscFormat.ISO -> JobOperationType.CONVERT_RVZ_TO_ISO
            (backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA) && targetFormat == DiscFormat.WBFS -> JobOperationType.CONVERT_RVZ_TO_WBFS
            else -> JobOperationType.NATIVE_TRANSCODE
        }

        val folderName = Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
        val fileBase = if (backup.system == ConsoleSystem.GAMECUBE) {
            if (backup.discNumber == 0) "game" else "disc${backup.discNumber + 1}"
        } else {
            Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)
        }
        val baseSegments = resolveGameBaseSubdir(targetRootUri, targetDirName, backup.system)
        val segments = baseSegments + folderName
        val relSubPath = segments.joinToString("/")

        enqueueInternal(
            title = backup.displayTitle,
            gameId = backup.gameId,
            operation = op,
            sourceSummary = "${backup.format.name} (${BinaryUtils.formatByteSize(backup.totalSizeBytes)})",
            targetSummary = "$targetDirName/$relSubPath/$fileBase.${targetFormat.extension}",
            totalBytes = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
        ) { jobId ->
            val gameFolderDir = SafTreeHelper.getOrCreateSubdirectory(
                context = context,
                rootTreeUri = targetRootUri,
                segments = segments
            )
            val listener = createProgressListener(jobId)

            when (op) {
                JobOperationType.CONVERT_ISO_TO_WBFS -> {
                    val res = WbfsCodec.convertIsoToWbfs(
                        context = context,
                        sourceParts = backup.parts,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        requestedSectorShift = wbfsSectorShift,
                        scrubEmptyBlocks = scrubEmptyBlocks,
                        scrubUpdatePartitions = scrubUpdatePartitions,
                        ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                        progressListener = listener
                    )
                    logWbfsBootVerification("ISO→WBFS", backup.gameId, res)
                    "Created $folderName/$fileBase.wbfs (${res.outputParts.size} part(s), ${res.allocatedBlocks}/${res.totalBlocks} sectors)"
                }
                JobOperationType.CONVERT_WBFS_TO_ISO -> {
                    val res = WbfsCodec.convertWbfsToIso(
                        context = context,
                        sourceParts = backup.parts,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                        progressListener = listener
                    )
                    "Created $folderName/$fileBase.iso (${BinaryUtils.formatByteSize(res.bytesWritten)})"
                }
                JobOperationType.CONVERT_ISO_TO_CISO -> {
                    val res = WbfsCodec.convertIsoToCiso(
                        context = context,
                        sourceParts = backup.parts,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        progressListener = listener
                    )
                    "Created $folderName/$fileBase.ciso (${res.allocatedBlocks}/${res.totalBlocks} blocks)"
                }
                JobOperationType.CONVERT_CISO_TO_ISO -> {
                    val res = WbfsCodec.convertCisoToIso(
                        context = context,
                        sourceParts = backup.parts,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        progressListener = listener
                    )
                    "Created $folderName/$fileBase.iso (${BinaryUtils.formatByteSize(res.bytesWritten)})"
                }
                JobOperationType.CONVERT_CISO_TO_WBFS -> {
                    val res = WbfsCodec.convertCisoToWbfs(
                        context = context,
                        sourceParts = backup.parts,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        progressListener = listener
                    )
                    logWbfsBootVerification("CISO→WBFS", backup.gameId, res)
                    "Created $folderName/$fileBase.wbfs (${res.outputParts.size} part(s))"
                }
                JobOperationType.CONVERT_GCM_TO_ISO -> {
                    val res = SplitMergeEngine.splitOrCopy(
                        context = context,
                        sourceParts = backup.parts,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        format = DiscFormat.ISO,
                        maxSplitBytes = splitBytes,
                        ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                        progressListener = listener
                    )
                    "Created $folderName/$fileBase.iso (${BinaryUtils.formatByteSize(res.totalOutputBytes)})"
                }
                JobOperationType.CONVERT_RVZ_TO_ISO -> {
                    val srcUri = Uri.parse(backup.primaryUriString)
                    val res = RvzWiaDecoder.convertRvzToIso(
                        context = context,
                        sourceUri = srcUri,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        fallbackFileName = backup.primaryFileName,
                        ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                        progressListener = listener
                    )
                    log(
                        LogSeverity.INFO,
                        "RVZ→ISO",
                        "ISO size verified for ${res.gameId}",
                        "header isoFileSize=${res.expectedIsoFileSize} B, writtenBytes=${res.totalOutputBytes} B, parts=${res.outputParts.size}"
                    )
                    "Created $relSubPath/$fileBase.iso (${res.outputParts.size} part(s), " +
                        "written ${BinaryUtils.formatByteSize(res.totalOutputBytes)} / " +
                        "header ${BinaryUtils.formatByteSize(res.expectedIsoFileSize)})"
                }
                JobOperationType.CONVERT_RVZ_TO_WBFS -> {
                    val srcUri = Uri.parse(backup.primaryUriString)
                    val res = RvzWiaDecoder.convertRvzToWbfs(
                        context = context,
                        sourceUri = srcUri,
                        targetDir = gameFolderDir,
                        baseFileName = fileBase,
                        maxSplitBytes = splitBytes,
                        requestedSectorShift = wbfsSectorShift,
                        scrubEmptyBlocks = scrubEmptyBlocks,
                        scrubUpdatePartitions = scrubUpdatePartitions,
                        fallbackFileName = backup.primaryFileName,
                        ioBufferSizeBytes = settings.ioBufferSizeKb * 1024,
                        progressListener = listener
                    )
                    logWbfsBootVerification("RVZ→WBFS", backup.gameId, res)
                    val cheatNote = autoDeploySavedCheatsIfPresent(targetRootUri, backup.gameId, backup.system)
                    "Created $relSubPath/$fileBase.wbfs (${res.outputParts.size} part(s), " +
                        "${res.allocatedBlocks}/${res.totalBlocks} sectors, ${BinaryUtils.formatByteSize(res.bytesWritten)})$cheatNote"
                }
                JobOperationType.NATIVE_TRANSCODE -> {
                    if (!NativeDiscCodec.isAvailable) {
                        throw IOException(NativeDiscCodec.describeMissingNativeRequirement(backup.format))
                    }
                    val outDoc = SafTreeHelper.createOrReplaceFile(
                        context,
                        gameFolderDir,
                        "$fileBase.${targetFormat.extension}"
                    )
                    try {
                        val srcUri = Uri.parse(backup.primaryUriString)
                        context.contentResolver.openFileDescriptor(srcUri, "r")?.use { inPfd ->
                            context.contentResolver.openFileDescriptor(outDoc.uri, "w")?.use { outPfd ->
                                val rc = if (targetFormat == DiscFormat.RVZ) {
                                    NativeDiscCodec.nativeTranscodeToRvz(
                                        inPfd.fd,
                                        outPfd.fd,
                                        5,
                                        object : NativeDiscCodec.NativeProgressCallback {
                                            override fun onNativeProgress(bytesProcessed: Long, totalBytes: Long): Boolean {
                                                listener.onProgress(bytesProcessed, totalBytes, 0.0, null, outDoc.name ?: "")
                                                return true
                                            }
                                        }
                                    )
                                } else {
                                    NativeDiscCodec.nativeTranscodeToIso(
                                        inPfd.fd,
                                        outPfd.fd,
                                        backup.format.ordinal,
                                        object : NativeDiscCodec.NativeProgressCallback {
                                            override fun onNativeProgress(bytesProcessed: Long, totalBytes: Long): Boolean {
                                                listener.onProgress(bytesProcessed, totalBytes, 0.0, null, outDoc.name ?: "")
                                                return true
                                            }
                                        }
                                    )
                                }
                                if (rc != 0) throw IOException("Native codec returned error code $rc")
                            } ?: throw IOException("Cannot open output descriptor")
                        } ?: throw IOException("Cannot open input descriptor")
                        "Native transcode completed -> $folderName/${outDoc.name}"
                    } catch (t: Throwable) {
                        SafTreeHelper.deleteDocumentSafely(context, outDoc.uri)
                        throw t
                    }
                }
                else -> throw IOException("Unsupported conversion operation")
            }
        }
    }

    private suspend fun autoDeploySavedCheatsIfPresent(
        targetRootUri: Uri,
        gameId: String,
        system: ConsoleSystem
    ): String {
        if (system != ConsoleSystem.WII && system != ConsoleSystem.GAMECUBE) return ""
        val cleanId = gameId.trim().uppercase()
        if (cleanId.length < 4) return ""
        return runCatching {
            val cheatSet = CheatCodeManager.loadSavedCheatSet(context, cleanId, cleanId)
            if (cheatSet.entries.isEmpty() || !cheatSet.hasActiveCheats) return@runCatching ""
            val (relPath, count) = CheatCodeManager.exportCheatsToTargetDrive(
                context = context,
                targetRootUri = targetRootUri,
                cheatSet = cheatSet
            )
            log(
                LogSeverity.INFO,
                "CHEATS",
                "Auto-Export: $count Cheat(s) → $relPath"
            )
            " • Cheats: /$relPath ($count)"
        }.getOrDefault("")
    }

    fun enqueueSplit(
        backup: GameBackup,
        targetDirUri: Uri,
        targetDirName: String,
        splitBytes: Long,
        ioBufferKb: Int
    ) {
        val folderName = Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
        val fileBase = Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)
        enqueueInternal(
            title = backup.displayTitle,
            gameId = backup.gameId,
            operation = JobOperationType.SPLIT_FILE,
            sourceSummary = backup.primaryFileName,
            targetSummary = "$targetDirName/$folderName (max ${BinaryUtils.formatByteSize(splitBytes)})",
            totalBytes = backup.totalSizeBytes
        ) { jobId ->
            val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetDirUri, listOf(folderName))
            val res = SplitMergeEngine.splitOrCopy(
                context = context,
                sourceParts = backup.parts,
                targetDir = targetDir,
                baseFileName = fileBase,
                format = backup.format,
                maxSplitBytes = splitBytes,
                ioBufferSizeBytes = ioBufferKb * 1024,
                progressListener = createProgressListener(jobId)
            )
            "Split into ${res.outputParts.size} part(s) in $folderName/ (${BinaryUtils.formatByteSize(res.totalOutputBytes)})"
        }
    }

    fun enqueueMerge(
        backup: GameBackup,
        targetDirUri: Uri,
        targetDirName: String,
        ioBufferKb: Int
    ) {
        val folderName = Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
        val fileBase = Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)
        val ext = backup.format.extension.ifBlank { "iso" }
        enqueueInternal(
            title = backup.displayTitle,
            gameId = backup.gameId,
            operation = JobOperationType.MERGE_PARTS,
            sourceSummary = "${backup.parts.size} split parts",
            targetSummary = "$targetDirName/$folderName/$fileBase.$ext",
            totalBytes = backup.totalSizeBytes
        ) { jobId ->
            val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetDirUri, listOf(folderName))
            val res = SplitMergeEngine.mergeParts(
                context = context,
                sourceParts = backup.parts,
                targetDir = targetDir,
                mergedBaseName = fileBase,
                extension = ext,
                ioBufferSizeBytes = ioBufferKb * 1024,
                progressListener = createProgressListener(jobId)
            )
            "Merged ${backup.parts.size} parts -> $folderName/${res.outputParts.firstOrNull()?.fileName} (${BinaryUtils.formatByteSize(res.totalOutputBytes)})"
        }
    }

    fun enqueueVerify(
        backup: GameBackup,
        fullHashScan: Boolean,
        ioBufferKb: Int
    ) {
        enqueueInternal(
            title = backup.displayTitle,
            gameId = backup.gameId,
            operation = JobOperationType.VERIFY_INTEGRITY,
            sourceSummary = "${backup.format.name} (${backup.parts.size} part(s))",
            targetSummary = if (fullHashScan) "CRC32 + SHA-1 + Structure" else "Quick Header & Split Check",
            totalBytes = if (fullHashScan) backup.totalSizeBytes else 65_536L
        ) { jobId ->
            val report = DiscVerifier.verifyBackup(
                context = context,
                backup = backup,
                computeFullHashes = fullHashScan,
                ioBufferSizeBytes = ioBufferKb * 1024,
                progressListener = createProgressListener(jobId)
            )
            onVerificationCompleted(backup.id, report)
            if (report.crc32Hex != null) {
                "Verified: CRC32=${report.crc32Hex} | SHA1=${report.sha1Hex?.take(12)}…"
            } else {
                report.diagnostics.joinToString("; ")
            }
        }
    }

    fun enqueueHomebrewInstall(
        app: HomebrewApp,
        targetRootUri: Uri,
        targetRootName: String,
        ioBufferKb: Int
    ) {
        val sizeSuffix = if (app.archiveSizeBytes > 0L) " (${BinaryUtils.formatByteSize(app.archiveSizeBytes)})" else ""
        enqueueInternal(
            title = app.name,
            gameId = app.slug,
            operation = JobOperationType.HOMEBREW_INSTALL,
            sourceSummary = "${app.sourceBadgeLabel} v${app.version}$sizeSuffix",
            targetSummary = "$targetRootName/apps/${app.slug}/",
            totalBytes = app.archiveSizeBytes.coerceAtLeast(0L)
        ) { jobId ->
            val res = HomebrewClient.downloadAndInstallZip(
                context = context,
                appSlug = app.slug,
                archiveUrl = app.archiveUrl,
                expectedMd5Hex = app.archiveMd5Hex,
                expectedSizeBytes = app.archiveSizeBytes,
                targetRootUri = targetRootUri,
                ioBufferBytes = (ioBufferKb * 1024).coerceAtLeast(262_144),
                binaryFallbackUrl = app.binaryUrl,
                metaFallbackUrl = app.metaUrl,
                iconFallbackUrl = app.iconUrl,
                progressListener = createProgressListener(jobId)
            )
            val md5Note = if (res.verifiedMd5) "Prüfsumme OK" else "Stream OK"
            "Installiert: ${res.extractedFiles} Datei(en) (${BinaryUtils.formatByteSize(res.totalExtractedBytes)}) -> ${res.destinationSummary} ($md5Note)"
        }
    }

    fun enqueueWiiloadHomebrew(
        app: HomebrewApp,
        wiiIp: String,
        wiiPort: Int
    ) {
        val localized = LocaleHelper.wrapContext(context)
        val sizeSuffix = if (app.archiveSizeBytes > 0L) " (${BinaryUtils.formatByteSize(app.archiveSizeBytes)})" else ""
        val hostPort = "$wiiIp:$wiiPort"
        enqueueInternal(
            title = app.name,
            gameId = app.slug,
            operation = JobOperationType.WIILOAD_SEND,
            sourceSummary = "${app.sourceBadgeLabel} v${app.version}$sizeSuffix",
            targetSummary = "Wii ($hostPort)",
            totalBytes = app.archiveSizeBytes.coerceAtLeast(0L)
        ) { jobId ->
            val listener = createProgressListener(jobId)
            var tempFile: File? = null
            try {
                updateJob(jobId) {
                    it.copy(stageDescription = localized.getString(R.string.wiiload_stage_downloading, app.name))
                }
                val (downloadedFile, suggestedName) = WiiloadClient.downloadToTempCache(
                    context = context,
                    primaryUrl = app.archiveUrl,
                    fallbackBinaryUrl = app.binaryUrl,
                    appSlug = app.slug,
                    expectedSizeBytes = app.archiveSizeBytes,
                    progressListener = listener
                )
                tempFile = downloadedFile

                updateJob(jobId) {
                    it.copy(stageDescription = localized.getString(R.string.wiiload_stage_extracting, suggestedName))
                }
                val payload = WiiloadClient.preparePayloadFromFile(downloadedFile, suggestedName)
                if (payload.isCompressed) {
                    updateJob(jobId) {
                        it.copy(stageDescription = localized.getString(R.string.wiiload_stage_compressing, payload.displayFileName))
                    }
                }
                updateJob(jobId) {
                    it.copy(
                        bytesProcessed = 0L,
                        totalBytes = payload.payloadBytes.size.toLong(),
                        stageDescription = localized.getString(R.string.wiiload_stage_sending, hostPort, payload.displayFileName)
                    )
                }
                val res = WiiloadClient.sendPayload(
                    rawHost = wiiIp,
                    port = wiiPort,
                    payload = payload,
                    progressLabel = payload.displayFileName,
                    progressListener = listener
                )
                val summary = if (res.extractedFromZip) {
                    localized.getString(
                        R.string.wiiload_result_sent_from_zip,
                        res.fileName,
                        BinaryUtils.formatByteSize(res.sentBytes),
                        res.host,
                        res.port
                    )
                } else {
                    localized.getString(
                        R.string.wiiload_result_sent,
                        res.fileName,
                        BinaryUtils.formatByteSize(res.sentBytes),
                        res.host,
                        res.port
                    )
                }
                log(LogSeverity.SUCCESS, "WIILOAD", summary, "original=${BinaryUtils.formatByteSize(res.originalBytes)}, zlib=${res.compressed}")
                summary
            } catch (we: WiiloadException) {
                val friendly = formatWiiloadError(we.kind, wiiIp, wiiPort, we.message)
                log(LogSeverity.ERROR, "WIILOAD", "${app.name} -> $hostPort: $friendly")
                throw IOException(friendly, we)
            } catch (ce: CancellationException) {
                log(LogSeverity.WARNING, "WIILOAD", "Cancelled: ${app.name} -> $hostPort")
                throw ce
            } finally {
                tempFile?.delete()
            }
        }
    }

    fun enqueueWiiloadLocalUri(
        uri: Uri,
        displayName: String,
        wiiIp: String,
        wiiPort: Int,
        gameIdHint: String = "WIILOAD"
    ) {
        val localized = LocaleHelper.wrapContext(context)
        val cleanName = displayName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "boot.dol" }
        val hostPort = "$wiiIp:$wiiPort"
        enqueueInternal(
            title = cleanName,
            gameId = gameIdHint,
            operation = JobOperationType.WIILOAD_SEND,
            sourceSummary = cleanName,
            targetSummary = "Wii ($hostPort)",
            totalBytes = 0L
        ) { jobId ->
            val listener = createProgressListener(jobId)
            val tempFile = File.createTempFile("wiiload_local_", ".part", context.cacheDir)
            try {
                updateJob(jobId) {
                    it.copy(stageDescription = localized.getString(R.string.wiiload_stage_extracting, cleanName))
                }
                val buf = ByteArray(131_072)
                var copied = 0L
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw WiiloadException(WiiloadErrorKind.EMPTY_PAYLOAD, "Cannot open $cleanName")
                BufferedInputStream(stream, 131_072).use { input ->
                    BufferedOutputStream(FileOutputStream(tempFile), 131_072).use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n == 0) continue
                            copied += n.toLong()
                            if (copied > WiiloadClient.MAX_PAYLOAD_BYTES) {
                                throw WiiloadException(
                                    WiiloadErrorKind.FILE_TOO_LARGE,
                                    "File exceeds ${BinaryUtils.formatByteSize(WiiloadClient.MAX_PAYLOAD_BYTES)}"
                                )
                            }
                            out.write(buf, 0, n)
                        }
                        out.flush()
                    }
                }
                if (copied <= 0L) {
                    throw WiiloadException(WiiloadErrorKind.EMPTY_PAYLOAD, "Empty file: $cleanName")
                }

                val payload = WiiloadClient.preparePayloadFromFile(tempFile, cleanName)
                if (payload.isCompressed) {
                    updateJob(jobId) {
                        it.copy(stageDescription = localized.getString(R.string.wiiload_stage_compressing, payload.displayFileName))
                    }
                }
                updateJob(jobId) {
                    it.copy(
                        bytesProcessed = 0L,
                        totalBytes = payload.payloadBytes.size.toLong(),
                        stageDescription = localized.getString(R.string.wiiload_stage_sending, hostPort, payload.displayFileName)
                    )
                }
                val res = WiiloadClient.sendPayload(
                    rawHost = wiiIp,
                    port = wiiPort,
                    payload = payload,
                    progressLabel = payload.displayFileName,
                    progressListener = listener
                )
                val summary = if (res.extractedFromZip) {
                    localized.getString(
                        R.string.wiiload_result_sent_from_zip,
                        res.fileName,
                        BinaryUtils.formatByteSize(res.sentBytes),
                        res.host,
                        res.port
                    )
                } else {
                    localized.getString(
                        R.string.wiiload_result_sent,
                        res.fileName,
                        BinaryUtils.formatByteSize(res.sentBytes),
                        res.host,
                        res.port
                    )
                }
                log(LogSeverity.SUCCESS, "WIILOAD", summary, "original=${BinaryUtils.formatByteSize(res.originalBytes)}, zlib=${res.compressed}")
                summary
            } catch (we: WiiloadException) {
                val friendly = formatWiiloadError(we.kind, wiiIp, wiiPort, we.message)
                log(LogSeverity.ERROR, "WIILOAD", "$cleanName -> $hostPort: $friendly")
                throw IOException(friendly, we)
            } catch (ce: CancellationException) {
                log(LogSeverity.WARNING, "WIILOAD", "Cancelled: $cleanName -> $hostPort")
                throw ce
            } finally {
                tempFile.delete()
            }
        }
    }

    fun formatWiiloadError(kind: WiiloadErrorKind, host: String, port: Int, detail: String): String {
        val localized = LocaleHelper.wrapContext(context)
        return when (kind) {
            WiiloadErrorKind.INVALID_ADDRESS -> localized.getString(R.string.wiiload_err_invalid_ip)
            WiiloadErrorKind.INVALID_PORT -> localized.getString(R.string.wiiload_err_invalid_port)
            WiiloadErrorKind.TIMEOUT -> localized.getString(R.string.wiiload_err_timeout, host, port)
            WiiloadErrorKind.CONNECTION_REFUSED -> localized.getString(R.string.wiiload_err_refused, host, port)
            WiiloadErrorKind.UNREACHABLE -> localized.getString(R.string.wiiload_err_unreachable, host, port)
            WiiloadErrorKind.UNKNOWN_HOST -> localized.getString(R.string.wiiload_err_unknown_host, host)
            WiiloadErrorKind.FILE_TOO_LARGE -> localized.getString(R.string.wiiload_err_too_large)
            WiiloadErrorKind.EMPTY_PAYLOAD -> localized.getString(R.string.wiiload_err_empty)
            WiiloadErrorKind.IO_ERROR -> localized.getString(R.string.wiiload_err_io, detail)
        }
    }

    fun enqueueWadSplit(
        wadInfo: WadFileInfo,
        targetRootUri: Uri,
        targetRootName: String,
        chunkBytes: Long,
        ioBufferKb: Int
    ) {
        val base = Mq1Naming.sanitizeName(wadInfo.fileName.substringBeforeLast('.')).ifBlank { wadInfo.titleIdHex }
        enqueueInternal(
            title = "Split WAD: ${wadInfo.fileName}",
            gameId = wadInfo.shortTitleCode,
            operation = JobOperationType.WAD_SPLIT,
            sourceSummary = BinaryUtils.formatByteSize(wadInfo.fileSizeBytes),
            targetSummary = "$targetRootName/wad/split/$base.wad.*",
            totalBytes = wadInfo.fileSizeBytes.coerceAtLeast(1L)
        ) { jobId ->
            val destDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, listOf("wad", "split", base))
            val res = WadProcessor.splitWadIntoChunks(
                context = context,
                sourceUri = Uri.parse(wadInfo.uriString),
                sourceFileName = wadInfo.fileName,
                sourceSizeBytes = wadInfo.fileSizeBytes,
                targetDir = destDir,
                maxChunkBytes = chunkBytes,
                ioBufferSizeBytes = ioBufferKb * 1024,
                progressListener = createProgressListener(jobId)
            )
            "WAD split into ${res.outputParts.size} part(s) (${BinaryUtils.formatByteSize(res.totalBytes)}) -> wad/split/$base/"
        }
    }

    fun enqueueWadMerge(
        chunkParts: List<com.example.model.DiscPart>,
        mergedBaseName: String,
        targetRootUri: Uri,
        targetRootName: String,
        ioBufferKb: Int
    ) {
        val total = chunkParts.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        enqueueInternal(
            title = "Merge WAD: $mergedBaseName.wad",
            gameId = "WAD",
            operation = JobOperationType.WAD_MERGE,
            sourceSummary = "${chunkParts.size} WAD parts",
            targetSummary = "$targetRootName/wad/$mergedBaseName.wad",
            totalBytes = total
        ) { jobId ->
            val destDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, listOf("wad"))
            val res = WadProcessor.mergeWadChunks(
                context = context,
                chunkParts = chunkParts,
                targetDir = destDir,
                mergedBaseName = mergedBaseName,
                ioBufferSizeBytes = ioBufferKb * 1024,
                progressListener = createProgressListener(jobId)
            )
            "Merged WAD -> wad/${res.outputParts.firstOrNull()?.fileName} (${BinaryUtils.formatByteSize(res.totalBytes)})"
        }
    }

    fun enqueueWadUnpack(
        wadInfo: WadFileInfo,
        targetRootUri: Uri,
        targetRootName: String,
        ioBufferKb: Int
    ) {
        enqueueInternal(
            title = "Unpack WAD: ${wadInfo.fileName}",
            gameId = wadInfo.shortTitleCode,
            operation = JobOperationType.WAD_UNPACK,
            sourceSummary = "${wadInfo.contents.size} content(s), ${BinaryUtils.formatByteSize(wadInfo.fileSizeBytes)}",
            targetSummary = "$targetRootName/wad/${wadInfo.titleIdHex}/",
            totalBytes = wadInfo.fileSizeBytes.coerceAtLeast(1L)
        ) { jobId ->
            val destDir = SafTreeHelper.getOrCreateSubdirectory(
                context,
                targetRootUri,
                listOf("wad", wadInfo.titleIdHex)
            )
            val res = WadProcessor.unpackWadToComponents(
                context = context,
                wadInfo = wadInfo,
                targetSubDir = destDir,
                ioBufferSizeBytes = ioBufferKb * 1024,
                progressListener = createProgressListener(jobId)
            )
            "Unpacked ${res.createdFiles.size} WAD component(s) -> wad/${res.titleIdHex}/"
        }
    }

    fun enqueueCheatExport(
        cheatSet: com.example.model.GameCheatSet,
        targetRootUri: Uri,
        targetRootName: String
    ) {
        enqueueInternal(
            title = "Cheats: ${cheatSet.gameTitle}",
            gameId = cheatSet.gameId,
            operation = JobOperationType.CHEAT_EXPORT,
            sourceSummary = "${cheatSet.enabledCount} enabled cheat(s)",
            targetSummary = "$targetRootName/codes/${cheatSet.gameId}.gct",
            totalBytes = 1024L
        ) { _ ->
            val (relPath, count) = CheatCodeManager.exportCheatsToTargetDrive(
                context = context,
                targetRootUri = targetRootUri,
                cheatSet = cheatSet
            )
            "Exported $count active Ocarina cheat(s) -> $relPath & txtcodes/${cheatSet.gameId}.txt"
        }
    }

    private fun enqueueInternal(
        title: String,
        gameId: String,
        operation: JobOperationType,
        sourceSummary: String,
        targetSummary: String,
        totalBytes: Long,
        block: suspend (String) -> String
    ) {
        val id = UUID.randomUUID().toString().take(8)
        val job = BackupJob(
            id = id,
            title = title,
            gameId = gameId,
            operation = operation,
            sourceSummary = sourceSummary,
            targetSummary = targetSummary,
            status = JobStatus.QUEUED,
            totalBytes = totalBytes,
            stageDescription = "Waiting in queue…"
        )
        _jobs.update { listOf(job) + it }
        log(LogSeverity.INFO, operation.label, "Queued: $title [$gameId]", "$sourceSummary → $targetSummary")

        synchronized(pendingActions) {
            pendingActions.addLast(id to { jobId ->
                updateJob(jobId) {
                    it.copy(
                        status = JobStatus.RUNNING,
                        stageDescription = "Initializing stream…"
                    )
                }
                val summary = block(jobId)
                updateJob(jobId) {
                    it.copy(
                        status = JobStatus.COMPLETED,
                        bytesProcessed = it.totalBytes,
                        speedBytesPerSec = 0.0,
                        etaSeconds = 0L,
                        stageDescription = "Completed",
                        resultSummary = summary,
                        finishedAtMillis = System.currentTimeMillis()
                    )
                }
                log(LogSeverity.SUCCESS, operation.label, "Completed: $title [$gameId]", summary)
                if (operation != JobOperationType.VERIFY_INTEGRITY &&
                    operation != JobOperationType.HOMEBREW_INSTALL &&
                    operation != JobOperationType.WIILOAD_SEND
                ) {
                    onLibraryMutated()
                }
            })
        }
        ensureProcessorRunning()
    }

    private fun ensureProcessorRunning() {
        if (processorJob?.isActive == true) return
        processorJob = scope.launch {
            while (true) {
                val next = synchronized(pendingActions) {
                    if (pendingActions.isEmpty()) null else pendingActions.removeFirst()
                } ?: break

                val (jobId, action) = next
                val jobHandle = scope.launch {
                    try {
                        action(jobId)
                    } catch (ce: CancellationException) {
                        updateJob(jobId) {
                            it.copy(
                                status = JobStatus.CANCELLED,
                                speedBytesPerSec = 0.0,
                                etaSeconds = null,
                                stageDescription = "Cancelled & temporary files cleaned up",
                                finishedAtMillis = System.currentTimeMillis()
                            )
                        }
                        log(LogSeverity.WARNING, "QUEUE", "Job $jobId cancelled; partial outputs cleaned")
                    } catch (t: Throwable) {
                        val rootCause = generateSequence(t) { it.cause }.last()
                        val rawMsg = t.message?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
                            ?: rootCause.message?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
                            ?: "${rootCause::class.java.simpleName} (keine Detailmeldung)"
                        val detailedMsg = if (rootCause !== t && !rawMsg.contains(rootCause::class.java.simpleName)) {
                            "$rawMsg [${rootCause::class.java.simpleName}: ${rootCause.message ?: "I/O"}]"
                        } else {
                            rawMsg
                        }
                        updateJob(jobId) {
                            it.copy(
                                status = JobStatus.FAILED,
                                speedBytesPerSec = 0.0,
                                etaSeconds = null,
                                errorMessage = detailedMsg,
                                stageDescription = "Fehlgeschlagen: ${detailedMsg.take(80)}",
                                finishedAtMillis = System.currentTimeMillis()
                            )
                        }
                        log(LogSeverity.ERROR, "ERROR", "Job $jobId failed: $detailedMsg", t.stackTraceToString().take(800))
                    } finally {
                        runningHandles.remove(jobId)
                    }
                }
                runningHandles[jobId] = jobHandle
                jobHandle.join()
            }
        }
    }

    private fun createProgressListener(jobId: String): TransferProgressListener {
        return object : TransferProgressListener {
            override fun onProgress(
                bytesProcessed: Long,
                totalBytes: Long,
                speedBytesPerSec: Double,
                etaSeconds: Long?,
                currentFile: String
            ) {
                updateJob(jobId) { job ->
                    job.copy(
                        bytesProcessed = bytesProcessed,
                        totalBytes = if (
                            job.operation == JobOperationType.HOMEBREW_INSTALL ||
                            job.operation == JobOperationType.WIILOAD_SEND
                        ) {
                            totalBytes.coerceAtLeast(0L)
                        } else {
                            totalBytes.coerceAtLeast(1L)
                        },
                        speedBytesPerSec = speedBytesPerSec,
                        etaSeconds = etaSeconds,
                        currentFileName = currentFile,
                        stageDescription = currentFile
                    )
                }
            }
        }
    }

    private fun logWbfsBootVerification(
        tag: String,
        gameId: String,
        res: com.example.io.ConversionResult
    ) {
        val check = res.bootVerification
        if (check == null) {
            log(
                LogSeverity.INFO,
                tag,
                "WBFS erstellt für $gameId",
                "allocated=${res.allocatedBlocks}/${res.totalBlocks}, writtenBytes=${res.bytesWritten} B, parts=${res.outputParts.size}"
            )
            return
        }
        val severity = if (check.allChecksPassed) LogSeverity.SUCCESS else LogSeverity.WARNING
        val headline = if (check.allChecksPassed) {
            "WBFS Boot-Check bestanden für $gameId"
        } else {
            "WBFS Boot-Check Warnung für $gameId"
        }
        log(
            severity = severity,
            tag = tag,
            message = headline,
            detail = "${check.diagnosticDetail} | Blöcke=${res.allocatedBlocks}/${res.totalBlocks}, Größe=${res.bytesWritten} B, Teile=${res.outputParts.size}"
        )
    }

    private fun updateJob(jobId: String, transform: (BackupJob) -> BackupJob) {
        _jobs.update { list ->
            list.map { item -> if (item.id == jobId) transform(item) else item }
        }
    }
}
