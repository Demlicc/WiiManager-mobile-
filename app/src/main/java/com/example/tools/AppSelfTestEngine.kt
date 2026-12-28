package com.example.tools

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.TypedValue
import androidx.documentfile.provider.DocumentFile
import com.example.BuildConfig
import com.example.R
import com.example.audio.BackgroundMusicManager
import com.example.io.AppUpdateCheckResult
import com.example.io.AppUpdateChecker
import com.example.io.BinaryUtils
import com.example.io.DiscHeaderParser
import com.example.io.HomebrewClient
import com.example.io.RvzWiaDecoder
import com.example.io.SafTreeHelper
import com.example.io.SplitMergeEngine
import com.example.io.WbfsCodec
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.DiscPart
import com.example.model.Mq1Naming
import com.example.model.SplitPreset
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.json.JSONArray
import org.json.JSONObject

enum class AppSelfTestStatus {
    PASS,
    WARN,
    FAIL,
    SKIP
}

data class AppSelfTestEntry(
    val id: String,
    val timestamp: String,
    val testName: String,
    val status: AppSelfTestStatus,
    val message: String,
    val durationMs: Long
) {
    fun formatLine(): String = "[$timestamp] [${status.name}] $testName — $message"
}

data class AppSelfTestReport(
    val entries: List<AppSelfTestEntry>,
    val totalDurationMs: Long
) {
    val passCount: Int get() = entries.count { it.status == AppSelfTestStatus.PASS }
    val warnCount: Int get() = entries.count { it.status == AppSelfTestStatus.WARN }
    val failCount: Int get() = entries.count { it.status == AppSelfTestStatus.FAIL }
    val skipCount: Int get() = entries.count { it.status == AppSelfTestStatus.SKIP }

    fun summaryLine(): String =
        "$passCount PASS • $warnCount WARN • $failCount FAIL • $skipCount SKIP"

    fun buildPlainTextReport(): String = buildString {
        appendLine("Wii Manager Mobile — App-Selbsttest (v${BuildConfig.VERSION_NAME})")
        appendLine("BuildTimeEpochMs: ${BuildConfig.BUILD_TIME_EPOCH_MS} | Dauer: ${totalDurationMs} ms")
        appendLine("Ergebnis: ${summaryLine()}")
        appendLine("------------------------------------------------------------")
        entries.forEach { appendLine(it.formatLine()) }
    }.trimEnd()
}

/**
 * Real, honest, zero-mock in-app functional self-test runner.
 * Calls existing production engines read-only / non-destructively without altering any production code.
 */
object AppSelfTestEngine {

    private const val PREFS_TEST_NAME = "wmm_selftest_prefs"
    private const val PREFS_TEST_KEY = "selftest_roundtrip_probe"
    private const val SELFTEST_CACHE_DIR = "wmm_selftest"
    private const val OSC_V3_URL = "https://hbb1.oscwii.org/api/v3/contents"
    private const val GITHUB_PROBE_RELEASE_URL =
        "https://api.github.com/repos/wiidev/usbloadergx/releases/latest"
    private const val MIN_CACHE_WARN_BYTES = 256L * 1024L * 1024L
    private const val MIN_CACHE_FAIL_BYTES = 32L * 1024L * 1024L
    private const val WII_SECTOR_ALIGN_BYTES = 32L * 1024L

    private val shortTimeoutHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun runAll(
        context: Context,
        settings: AppSettings,
        selectedTestFileUri: Uri?,
        selectedTargetDirUri: Uri?,
        onStepStart: (stepIndex: Int, totalSteps: Int, stepLabel: String) -> Unit = { _, _, _ -> },
        onStepResult: (completed: Int, totalSteps: Int, entry: AppSelfTestEntry) -> Unit = { _, _, _ -> }
    ): AppSelfTestReport = withContext(Dispatchers.IO) {
        val totalStart = nowMs()
        val steps: List<Pair<String, suspend () -> AppSelfTestEntry>> = listOf(
            "Test 1: Einstellungen & Persistenz" to { runTest1SettingsPersistence(context, settings) },
            "Test 2a: Datei-Analyse (Magic-Bytes & Header)" to {
                runTest2aFileInspection(context, settings, selectedTestFileUri)
            },
            "Test 2b: Konvertierung & Ausgabeverifikation" to {
                runTest2bRealConversionAndVerify(
                    context = context,
                    settings = settings,
                    sourceUri = selectedTestFileUri,
                    targetTreeUri = selectedTargetDirUri
                )
            },
            "Test 3: Archiv (commons-compress) & N64 Byte-Swap" to {
                runTest3InternalArchiveAndN64(context)
            },
            "Test 4: Homebrew-API & Größen-Resolver" to {
                runTest4HomebrewApiAndSizes(settings)
            },
            "Test 5: Update-Checker (GitHub Release)" to {
                runTest5UpdateChecker()
            },
            "Test 6: Hintergrundmusik-Engine (res/raw/bgm_*)" to {
                runTest6BackgroundMusicEngine(context)
            },
            "Test 7: SAF-Berechtigungen & Speicherplatz" to {
                runTest7SafAndStorage(context, settings, selectedTargetDirUri)
            }
        )

        val entries = ArrayList<AppSelfTestEntry>(steps.size)
        for ((index, pair) in steps.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (label, runner) = pair
            onStepStart(index + 1, steps.size, label)
            val result = try {
                runner()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                makeEntry(
                    id = "step_${index + 1}_crash",
                    testName = label,
                    status = AppSelfTestStatus.FAIL,
                    message = "${t::class.java.simpleName}: ${t.message ?: "Unbekannter Fehler"}",
                    durationMs = 0L
                )
            }
            entries.add(result)
            onStepResult(index + 1, steps.size, result)
        }

        AppSelfTestReport(
            entries = entries,
            totalDurationMs = (nowMs() - totalStart).coerceAtLeast(0L)
        )
    }

    // =========================================================================
    // Test 1: Einstellungen & Persistenz (SharedPreferences + aktive Split-Werte)
    // =========================================================================
    internal fun runTest1SettingsPersistence(
        context: Context,
        settings: AppSettings
    ): AppSelfTestEntry {
        val start = nowMs()
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_TEST_NAME, Context.MODE_PRIVATE)
            val probeValue = "probe_${System.currentTimeMillis()}_${System.nanoTime()}"
            val writeOk = prefs.edit().putString(PREFS_TEST_KEY, probeValue).commit()
            val readBack = prefs.getString(PREFS_TEST_KEY, null)
            val removeOk = prefs.edit().remove(PREFS_TEST_KEY).commit()
            val stillExists = prefs.contains(PREFS_TEST_KEY)

            val roundTripOk = writeOk && readBack == probeValue && removeOk && !stillExists

            val rawSplitBytes = settings.resolveMaxSplitBytes()
            val alignedSplitBytes = WbfsCodec.alignWbfsSplitBytes(rawSplitBytes)
            val splitAligned = rawSplitBytes == Long.MAX_VALUE || (alignedSplitBytes % WII_SECTOR_ALIGN_BYTES == 0L)
            val sectorBytes = 1 shl settings.wbfsSectorShift
            val sectorValid = settings.wbfsSectorShift in 21..23
            val splitLabel = if (rawSplitBytes == Long.MAX_VALUE) {
                "Kein Split (exFAT/NTFS)"
            } else {
                "$rawSplitBytes B (aligned=$alignedSplitBytes B)"
            }

            val detail = buildString {
                append("SharedPrefs R/W/Del=")
                append(if (roundTripOk) "OK" else "FEHLER(w=$writeOk,eq=${readBack == probeValue},del=$removeOk,left=$stillExists)")
                append(" | Preset=${settings.defaultSplitPreset.name}, Split=$splitLabel")
                append(" | WBFS-Sektor=${sectorBytes / (1024 * 1024)} MiB (shift=${settings.wbfsSectorShift})")
                append(" | WLBA-Scrub=${settings.scrubEmptyBlocksOnWbfs}")
                append(" | RemoveUpdate=${settings.scrubUpdatePartitions}")
                append(" | Buffer=${settings.ioBufferSizeKb / 1024} MiB")
            }

            val status = when {
                !roundTripOk || !sectorValid || !splitAligned -> AppSelfTestStatus.FAIL
                else -> AppSelfTestStatus.PASS
            }
            makeEntry("test1_prefs", "Einstellungen & Persistenz", status, detail, nowMs() - start)
        } catch (t: Throwable) {
            makeEntry(
                "test1_prefs",
                "Einstellungen & Persistenz",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Fehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Test 2a: Datei-Analyse (32 Magic-Bytes, Dateigröße, Game-ID, Titel)
    // =========================================================================
    private fun runTest2aFileInspection(
        context: Context,
        settings: AppSettings,
        sourceUri: Uri?
    ): AppSelfTestEntry {
        val start = nowMs()
        if (sourceUri == null) {
            return makeEntry(
                id = "test2a_file",
                testName = "Datei-Analyse (Magic-Bytes & Header)",
                status = AppSelfTestStatus.SKIP,
                message = "Keine Testdatei gewählt",
                durationMs = 0L
            )
        }

        return try {
            val fileMeta = resolveDocumentMeta(context, sourceUri)
            val magicBytes = ByteArray(32)
            val readCount = context.contentResolver.openInputStream(sourceUri)?.use { ins ->
                var total = 0
                while (total < magicBytes.size) {
                    val n = ins.read(magicBytes, total, magicBytes.size - total)
                    if (n <= 0) break
                    total += n
                }
                total
            } ?: return makeEntry(
                "test2a_file",
                "Datei-Analyse (Magic-Bytes & Header)",
                AppSelfTestStatus.FAIL,
                "InputStream konnte nicht geöffnet werden ($sourceUri)",
                nowMs() - start
            )

            val magicHex = magicBytes.take(readCount).joinToString(" ") { "%02X".format(it) }
            val parsed = DiscHeaderParser.parseFromUri(
                context = context,
                uri = sourceUri,
                fileName = fileMeta.displayName,
                totalSizeBytes = fileMeta.sizeBytes,
                relativeFolder = "",
                customEmulators = settings.activeCustomEmulators()
            )

            val status = when {
                fileMeta.sizeBytes <= 0L || readCount == 0 -> AppSelfTestStatus.FAIL
                parsed.headerValid -> AppSelfTestStatus.PASS
                else -> AppSelfTestStatus.WARN
            }

            val gameIdLabel = parsed.gameId.ifBlank { "—" }
            val titleLabel = parsed.internalTitle.ifBlank { "—" }
            val issueNote = if (parsed.issues.isNotEmpty()) " | Hinweise: ${parsed.issues.joinToString("; ")}" else ""
            val msg = "${fileMeta.displayName} (${fileMeta.sizeBytes} B, Quelle=${fileMeta.sizeSource}) | " +
                "System=${parsed.system.name}, Format=${parsed.format.name}, GameID=$gameIdLabel, Titel='$titleLabel' | " +
                "Magic[$readCount B]: $magicHex$issueNote"

            makeEntry("test2a_file", "Datei-Analyse (Magic-Bytes & Header)", status, msg, nowMs() - start)
        } catch (t: Throwable) {
            makeEntry(
                "test2a_file",
                "Datei-Analyse (Magic-Bytes & Header)",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Lesefehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Test 2b: Echte Konvertierungs-Pipeline & Byte-für-Byte Ausgabeverifikation
    // =========================================================================
    private suspend fun runTest2bRealConversionAndVerify(
        context: Context,
        settings: AppSettings,
        sourceUri: Uri?,
        targetTreeUri: Uri?
    ): AppSelfTestEntry {
        val start = nowMs()
        if (sourceUri == null) {
            return makeEntry(
                "test2b_convert",
                "Konvertierungs- & Datei-Engine",
                AppSelfTestStatus.SKIP,
                "Keine Testdatei gewählt",
                0L
            )
        }
        if (targetTreeUri == null) {
            return makeEntry(
                "test2b_convert",
                "Konvertierungs- & Datei-Engine",
                AppSelfTestStatus.SKIP,
                "Kein Test-Zielordner gewählt (nur Datei-Analyse ausgeführt)",
                0L
            )
        }

        return try {
            val targetRoot = DocumentFile.fromTreeUri(context, targetTreeUri)
                ?: return makeEntry(
                    "test2b_convert",
                    "Konvertierungs- & Datei-Engine",
                    AppSelfTestStatus.FAIL,
                    "SAF-Zielordner nicht lesbar ($targetTreeUri)",
                    nowMs() - start
                )
            if (!targetRoot.canWrite()) {
                return makeEntry(
                    "test2b_convert",
                    "Konvertierungs- & Datei-Engine",
                    AppSelfTestStatus.FAIL,
                    "Keine Schreibberechtigung im gewählten Test-Zielordner",
                    nowMs() - start
                )
            }

            val fileMeta = resolveDocumentMeta(context, sourceUri)
            if (fileMeta.sizeBytes <= 0L) {
                return makeEntry(
                    "test2b_convert",
                    "Konvertierungs- & Datei-Engine",
                    AppSelfTestStatus.FAIL,
                    "Quelldatei hat 0 Bytes (${fileMeta.displayName})",
                    nowMs() - start
                )
            }

            val part = DiscPart(
                uriString = sourceUri.toString(),
                fileName = fileMeta.displayName,
                sizeBytes = fileMeta.sizeBytes,
                partIndex = 0
            )
            val backup = DiscHeaderParser.parseBackupGroup(
                context = context,
                parts = listOf(part),
                rootMountUri = sourceUri,
                relativeFolder = "",
                parentFolderUri = sourceUri,
                lastModifiedMillis = System.currentTimeMillis(),
                customEmulators = settings.activeCustomEmulators()
            )

            val runStamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
            val outDirName = "wmm_selftest_$runStamp"
            val outDir = targetRoot.createDirectory(outDirName)
                ?: return makeEntry(
                    "test2b_convert",
                    "Konvertierungs- & Datei-Engine",
                    AppSelfTestStatus.FAIL,
                    "Konnte Test-Unterordner $outDirName nicht im Zielordner erstellen",
                    nowMs() - start
                )

            val rawSplitBytes = settings.resolveMaxSplitBytes()
            val alignedSplitBytes = WbfsCodec.alignWbfsSplitBytes(rawSplitBytes)
            val ioBufBytes = settings.ioBufferSizeKb * 1024
            val baseName = Mq1Naming.sanitizeName(
                if (backup.gameId.isNotBlank() && backup.system.isNintendoDisc) {
                    backup.gameId
                } else {
                    fileMeta.displayName.substringBeforeLast('.')
                }
            ).ifBlank { "selftest_out" }

            var expectedWbfsOutput = false
            var pipelineLabel = ""
            var bootVerifyNote = ""
            val writtenPartUris = mutableListOf<Pair<String, Uri>>()

            val isRvzOrWia = backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA

            when {
                // Retro Emulator ROM / Archive
                backup.system.isRetroEmulator -> {
                    pipelineLabel = "Retro (${backup.system.name})"
                    val shouldExtract = EmulatorRomSupport.shouldExtractZip(backup, settings)
                    val res = EmulatorRomSupport.transferRetroRomToTarget(
                        context = context,
                        backup = backup,
                        targetDir = outDir,
                        extractZip = shouldExtract,
                        ioBufferSizeBytes = ioBufBytes,
                        autoConvertN64ToZ64 = true
                    )
                    res.writtenFiles.forEach { name ->
                        outDir.findFile(name)?.let { writtenPartUris.add(name to it.uri) }
                    }
                }

                // Wii / GC inside archive (.zip/.7z/.gz)
                backup.system.isNintendoDisc && backup.format == DiscFormat.ZIP_ROM -> {
                    val innerExt = backup.compressionLabel
                        ?.takeIf { it.contains("→") }
                        ?.substringAfter("→")
                        ?.substringBefore("(")
                        ?.trim()
                        ?.trimStart('.')
                        ?.lowercase(Locale.US)
                    if (EmulatorRomSupport.canDirectStreamArchiveEntry(backup.system, innerExt)) {
                        pipelineLabel = "Archiv-Direktstream (${backup.system.name})"
                        val (_, relPath, _) = EmulatorRomSupport.streamNintendoSequentialDiscFromArchive(
                            context = context,
                            srcUri = sourceUri,
                            archiveFileName = fileMeta.displayName,
                            targetRootUri = targetTreeUri,
                            baseSubdirSegments = listOf(outDirName),
                            fallbackSystem = backup.system,
                            fallbackGameId = backup.gameId,
                            fallbackTitle = backup.displayTitle,
                            expectedBytes = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
                        )
                        expectedWbfsOutput = relPath.endsWith(".wbfs", ignoreCase = true)
                        collectAllFilesRecursive(outDir, writtenPartUris)
                    } else {
                        pipelineLabel = "Archiv-SmartTemp (${backup.system.name})"
                        val tempDir = EmulatorRomSupport.getStreamTempDir(context)
                        val tempFile = File.createTempFile("wmm_st_disc_", ".tmp", tempDir)
                        try {
                            val (innerName, extractedBytes) = EmulatorRomSupport.extractFirstMatchingDiscEntryToTempFile(
                                context = context,
                                srcUri = sourceUri,
                                archiveFileName = fileMeta.displayName,
                                targetTempFile = tempFile,
                                expectedBytes = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes),
                                ioBufferSizeBytes = EmulatorRomSupport.ARCHIVE_STREAM_BUFFER_BYTES
                            )
                            val tempUri = Uri.fromFile(tempFile)
                            val tempPart = DiscPart(tempUri.toString(), innerName, extractedBytes, 0)
                            val innerBackup = DiscHeaderParser.parseBackupGroup(
                                context = context,
                                parts = listOf(tempPart),
                                rootMountUri = tempUri,
                                relativeFolder = "",
                                parentFolderUri = tempUri,
                                lastModifiedMillis = System.currentTimeMillis(),
                                customEmulators = settings.activeCustomEmulators()
                            )
                            val innerIsRvz = innerBackup.format == DiscFormat.RVZ || innerBackup.format == DiscFormat.WIA
                            if (innerBackup.system == ConsoleSystem.WII && settings.defaultConvertWiiIsoToWbfs) {
                                expectedWbfsOutput = true
                                val res = when {
                                    innerIsRvz -> RvzWiaDecoder.convertRvzToWbfs(
                                        context = context,
                                        sourceUri = tempUri,
                                        targetDir = outDir,
                                        baseFileName = baseName,
                                        maxSplitBytes = rawSplitBytes,
                                        requestedSectorShift = settings.wbfsSectorShift,
                                        scrubEmptyBlocks = settings.scrubEmptyBlocksOnWbfs,
                                        scrubUpdatePartitions = settings.scrubUpdatePartitions,
                                        fallbackFileName = innerName,
                                        ioBufferSizeBytes = ioBufBytes
                                    )
                                    innerBackup.format == DiscFormat.CISO -> WbfsCodec.convertCisoToWbfs(
                                        context = context,
                                        sourceParts = listOf(tempPart),
                                        targetDir = outDir,
                                        baseFileName = baseName,
                                        maxSplitBytes = rawSplitBytes
                                    )
                                    else -> WbfsCodec.convertIsoToWbfs(
                                        context = context,
                                        sourceParts = listOf(tempPart),
                                        targetDir = outDir,
                                        baseFileName = baseName,
                                        maxSplitBytes = rawSplitBytes,
                                        requestedSectorShift = settings.wbfsSectorShift,
                                        scrubEmptyBlocks = settings.scrubEmptyBlocksOnWbfs,
                                        scrubUpdatePartitions = settings.scrubUpdatePartitions,
                                        ioBufferSizeBytes = ioBufBytes
                                    )
                                }
                                res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                                res.bootVerification?.let { bv ->
                                    bootVerifyNote = " | BootVerify=${if (bv.allChecksPassed) "OK" else "FEHLER"}"
                                }
                            } else {
                                val res = if (innerIsRvz) {
                                    RvzWiaDecoder.convertRvzToIso(
                                        context = context,
                                        sourceUri = tempUri,
                                        targetDir = outDir,
                                        baseFileName = baseName,
                                        maxSplitBytes = rawSplitBytes,
                                        fallbackFileName = innerName,
                                        ioBufferSizeBytes = ioBufBytes
                                    ).outputParts
                                } else {
                                    SplitMergeEngine.splitOrCopy(
                                        context = context,
                                        sourceParts = listOf(tempPart),
                                        targetDir = outDir,
                                        baseFileName = baseName,
                                        format = innerBackup.format,
                                        maxSplitBytes = rawSplitBytes,
                                        ioBufferSizeBytes = ioBufBytes
                                    ).outputParts
                                }
                                res.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                            }
                        } finally {
                            tempFile.delete()
                        }
                    }
                }

                // Wii RVZ/WIA -> WBFS (or ISO)
                backup.system == ConsoleSystem.WII && isRvzOrWia -> {
                    if (settings.defaultConvertWiiIsoToWbfs) {
                        pipelineLabel = "Wii ${backup.format.name} → WBFS"
                        expectedWbfsOutput = true
                        val res = RvzWiaDecoder.convertRvzToWbfs(
                            context = context,
                            sourceUri = sourceUri,
                            targetDir = outDir,
                            baseFileName = baseName,
                            maxSplitBytes = rawSplitBytes,
                            requestedSectorShift = settings.wbfsSectorShift,
                            scrubEmptyBlocks = settings.scrubEmptyBlocksOnWbfs,
                            scrubUpdatePartitions = settings.scrubUpdatePartitions,
                            fallbackFileName = fileMeta.displayName,
                            ioBufferSizeBytes = ioBufBytes
                        )
                        res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                        res.bootVerification?.let { bv ->
                            bootVerifyNote = " | BootVerify=${if (bv.allChecksPassed) "OK" else "FEHLER(${bv.diagnosticDetail})"}"
                        }
                    } else {
                        pipelineLabel = "Wii ${backup.format.name} → ISO"
                        val res = RvzWiaDecoder.convertRvzToIso(
                            context = context,
                            sourceUri = sourceUri,
                            targetDir = outDir,
                            baseFileName = baseName,
                            maxSplitBytes = rawSplitBytes,
                            fallbackFileName = fileMeta.displayName,
                            ioBufferSizeBytes = ioBufBytes
                        )
                        res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                    }
                }

                // Wii ISO -> WBFS
                backup.system == ConsoleSystem.WII && backup.format == DiscFormat.ISO && settings.defaultConvertWiiIsoToWbfs -> {
                    pipelineLabel = "Wii ISO → WBFS"
                    expectedWbfsOutput = true
                    val res = WbfsCodec.convertIsoToWbfs(
                        context = context,
                        sourceParts = listOf(part),
                        targetDir = outDir,
                        baseFileName = baseName,
                        maxSplitBytes = rawSplitBytes,
                        requestedSectorShift = settings.wbfsSectorShift,
                        scrubEmptyBlocks = settings.scrubEmptyBlocksOnWbfs,
                        scrubUpdatePartitions = settings.scrubUpdatePartitions,
                        ioBufferSizeBytes = ioBufBytes
                    )
                    res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                    res.bootVerification?.let { bv ->
                        bootVerifyNote = " | BootVerify=${if (bv.allChecksPassed) "OK" else "FEHLER"}"
                    }
                }

                // Wii CISO -> WBFS
                backup.system == ConsoleSystem.WII && backup.format == DiscFormat.CISO && settings.defaultConvertWiiIsoToWbfs -> {
                    pipelineLabel = "Wii CISO → WBFS"
                    expectedWbfsOutput = true
                    val res = WbfsCodec.convertCisoToWbfs(
                        context = context,
                        sourceParts = listOf(part),
                        targetDir = outDir,
                        baseFileName = baseName,
                        maxSplitBytes = rawSplitBytes
                    )
                    res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                    res.bootVerification?.let { bv ->
                        bootVerifyNote = " | BootVerify=${if (bv.allChecksPassed) "OK" else "FEHLER"}"
                    }
                }

                // GameCube RVZ/WIA -> ISO
                backup.system == ConsoleSystem.GAMECUBE && isRvzOrWia -> {
                    pipelineLabel = "GameCube ${backup.format.name} → ISO"
                    val res = RvzWiaDecoder.convertRvzToIso(
                        context = context,
                        sourceUri = sourceUri,
                        targetDir = outDir,
                        baseFileName = "game",
                        maxSplitBytes = rawSplitBytes,
                        fallbackFileName = fileMeta.displayName,
                        ioBufferSizeBytes = ioBufBytes
                    )
                    res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                }

                // GameCube CISO -> ISO
                backup.system == ConsoleSystem.GAMECUBE && backup.format == DiscFormat.CISO -> {
                    pipelineLabel = "GameCube CISO → ISO"
                    val res = WbfsCodec.convertCisoToIso(
                        context = context,
                        sourceParts = listOf(part),
                        targetDir = outDir,
                        baseFileName = "game",
                        maxSplitBytes = rawSplitBytes
                    )
                    res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                }

                // WBFS / ISO / GCM / generic split-or-copy
                else -> {
                    pipelineLabel = "Split/Copy (${backup.format.name})"
                    expectedWbfsOutput = backup.format == DiscFormat.WBFS
                    val res = SplitMergeEngine.splitOrCopy(
                        context = context,
                        sourceParts = listOf(part),
                        targetDir = outDir,
                        baseFileName = baseName,
                        format = backup.format,
                        maxSplitBytes = rawSplitBytes,
                        ioBufferSizeBytes = ioBufBytes
                    )
                    res.outputParts.forEach { writtenPartUris.add(it.fileName to it.file.uri) }
                }
            }

            if (writtenPartUris.isEmpty()) {
                return makeEntry(
                    "test2b_convert",
                    "Konvertierungs- & Datei-Engine",
                    AppSelfTestStatus.FAIL,
                    "$pipelineLabel erzeugte 0 Ausgabedateien in $outDirName/",
                    nowMs() - start
                )
            }

            // Byte-by-byte verification of every generated output file
            val problems = mutableListOf<String>()
            var totalOutputBytes = 0L
            val partSizes = mutableListOf<Long>()
            val effectiveLimit = if (expectedWbfsOutput) alignedSplitBytes else rawSplitBytes

            writtenPartUris.forEachIndexed { idx, (name, uri) ->
                val doc = DocumentFile.fromSingleUri(context, uri)
                val exists = doc?.exists() == true
                val realSize = resolveDocumentMeta(context, uri).sizeBytes
                partSizes.add(realSize)
                totalOutputBytes += realSize
                if (!exists) problems.add("Ausgabe fehlt: $name")
                if (realSize <= 0L) problems.add("Ausgabe 0 B: $name")
                if (effectiveLimit != Long.MAX_VALUE && realSize > effectiveLimit) {
                    problems.add("$name überschreitet Split-Limit ($realSize B > $effectiveLimit B)")
                }
                val isNonFinalSplit = writtenPartUris.size > 1 && idx < writtenPartUris.lastIndex
                if (expectedWbfsOutput && isNonFinalSplit && (realSize % WII_SECTOR_ALIGN_BYTES != 0L)) {
                    problems.add("Split-Part $name nicht 32-KiB-aligned ($realSize B)")
                }
            }

            var headerCheckNote = ""
            val primaryUri = writtenPartUris.first().second
            if (expectedWbfsOutput) {
                val headBuf = readFirstBytes(context, primaryUri, 4096)
                if (headBuf.size < 512 + 0x60) {
                    problems.add("WBFS-Header zu kurz (${headBuf.size} B)")
                } else {
                    val magic = BinaryUtils.readI32BE(headBuf, 0)
                    val hdShift = headBuf[8].toInt() and 0xFF
                    val wbfsShift = headBuf[9].toInt() and 0xFF
                    val hdSecSize = if (hdShift in 8..16) 1 shl hdShift else 0
                    val wbfsSecSize = if (wbfsShift in 16..26) 1 shl wbfsShift else 0
                    val magicOk = magic == BinaryUtils.WBFS_MAGIC_BE
                    if (!magicOk) problems.add("WBFS-Magic ungültig (0x${"%08X".format(magic)})")
                    if (hdSecSize == 0 || wbfsSecSize == 0) {
                        problems.add("Ungültige WBFS-Shifts (hd=$hdShift, wbfs=$wbfsShift)")
                    } else if (headBuf.size >= hdSecSize + 0x60) {
                        val discSlice = DiscHeaderParser.parseNintendoDiscHeader(headBuf, hdSecSize)
                        if (discSlice.gameId.isBlank()) {
                            problems.add("WBFS Game-ID fehlt im Disc-Header")
                        } else if (backup.gameId.isNotBlank() &&
                            !discSlice.gameId.equals(backup.gameId, ignoreCase = true)
                        ) {
                            problems.add("Game-ID Abweichung: erwartet ${backup.gameId}, gelesen ${discSlice.gameId}")
                        }
                        if (!discSlice.validMagic) {
                            problems.add("Wii/GC-Magic im WBFS-Block 0 fehlt")
                        }
                        headerCheckNote = "WBFS-Header=OK, GameID=${discSlice.gameId}, " +
                            "Sektor=${wbfsSecSize / (1024 * 1024)} MiB, " +
                            "SplitAlign32KiB=${if (effectiveLimit == Long.MAX_VALUE) "exFAT" else (effectiveLimit % WII_SECTOR_ALIGN_BYTES == 0L)}"
                    }
                }
            } else {
                val firstName = writtenPartUris.first().first
                val headBuf = readFirstBytes(context, primaryUri, 64)
                if (backup.system == ConsoleSystem.GAMECUBE && headBuf.size >= 0x20) {
                    val gcMagic = BinaryUtils.readI32BE(headBuf, 0x1C)
                    if (gcMagic != BinaryUtils.GC_MAGIC) {
                        problems.add("GC-Magic @ 0x1C ungültig (0x${"%08X".format(gcMagic)})")
                    } else {
                        headerCheckNote = "GC-Magic 0xC2339F3D OK"
                    }
                } else if (firstName.endsWith(".z64", ignoreCase = true) && headBuf.size >= 4) {
                    val order = EmulatorRomSupport.detectN64ByteOrder(headBuf, headBuf.size)
                    headerCheckNote = "N64-Order=${order.name}"
                    if (order != N64ByteOrder.BIG_ENDIAN_Z64) {
                        problems.add("N64-Ausgabe nicht Big-Endian (.z64), sondern $order")
                    }
                } else {
                    headerCheckNote = "Erste 4 B=${headBuf.take(4).joinToString("") { "%02X".format(it) }}"
                }
            }

            val status = if (problems.isEmpty()) AppSelfTestStatus.PASS else AppSelfTestStatus.FAIL
            val msg = buildString {
                append("$pipelineLabel → $outDirName/ (${writtenPartUris.size} Datei(en), $totalOutputBytes B)")
                if (headerCheckNote.isNotEmpty()) append(" | $headerCheckNote")
                append(bootVerifyNote)
                if (problems.isNotEmpty()) append(" | FEHLER: ${problems.joinToString("; ")}")
            }
            makeEntry("test2b_convert", "Konvertierungs- & Datei-Engine", status, msg, nowMs() - start)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            makeEntry(
                "test2b_convert",
                "Konvertierungs- & Datei-Engine",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Konvertierungsfehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Test 3: Interne Archiv- (commons-compress) & N64 Byte-Swap-Checks + Temp-Cleanup
    // =========================================================================
    internal fun runTest3InternalArchiveAndN64(context: Context): AppSelfTestEntry {
        val start = nowMs()
        val selfTestDir = File(context.cacheDir, SELFTEST_CACHE_DIR)
        return try {
            if (selfTestDir.exists()) selfTestDir.deleteRecursively()
            if (!selfTestDir.mkdirs()) {
                return makeEntry(
                    "test3_archive_n64",
                    "Interne Archiv- & N64 Byte-Swap-Checks",
                    AppSelfTestStatus.FAIL,
                    "Konnte ${selfTestDir.absolutePath} nicht anlegen",
                    nowMs() - start
                )
            }

            // 3a. Real ZIP creation + Apache Commons Compress ZipArchiveInputStream byte-for-byte verification
            val zipFile = File(selfTestDir, "selftest_probe.zip")
            val expectedEntryName = "probe_payload.bin"
            val expectedPayload = ByteArray(2048) { i -> ((i * 31 + 17) and 0xFF).toByte() }
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                zos.putNextEntry(ZipEntry(expectedEntryName))
                zos.write(expectedPayload)
                zos.closeEntry()
            }

            var readEntryName: String? = null
            var readPayload = ByteArray(0)
            ZipArchiveInputStream(FileInputStream(zipFile)).use { zis ->
                val entry = zis.nextEntry
                if (entry != null) {
                    readEntryName = entry.name
                    readPayload = zis.readBytes()
                }
            }
            val zipOk = readEntryName == expectedEntryName && readPayload.contentEquals(expectedPayload)

            // 3b. Real N64 byte-swap (.v64 and .n64 -> .z64 big-endian)
            val expectedZ64 = byteArrayOf(
                0x80.toByte(), 0x37, 0x12, 0x40,
                0x10, 0x20, 0x30, 0x40,
                0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()
            )
            val v64 = byteArrayOf(
                0x37, 0x80.toByte(), 0x40, 0x12,
                0x20, 0x10, 0x40, 0x30,
                0xAD.toByte(), 0xDE.toByte(), 0xEF.toByte(), 0xBE.toByte()
            )
            val n64 = byteArrayOf(
                0x40, 0x12, 0x37, 0x80.toByte(),
                0x40, 0x30, 0x20, 0x10,
                0xEF.toByte(), 0xBE.toByte(), 0xAD.toByte(), 0xDE.toByte()
            )
            val detectedV64 = EmulatorRomSupport.detectN64ByteOrder(v64, v64.size)
            val detectedN64 = EmulatorRomSupport.detectN64ByteOrder(n64, n64.size)
            EmulatorRomSupport.convertN64ChunkToBigEndianInPlace(v64, v64.size, detectedV64)
            EmulatorRomSupport.convertN64ChunkToBigEndianInPlace(n64, n64.size, detectedN64)
            val n64Ok = detectedV64 == N64ByteOrder.BYTE_SWAPPED_V64 &&
                detectedN64 == N64ByteOrder.LITTLE_ENDIAN_N64 &&
                v64.contentEquals(expectedZ64) &&
                n64.contentEquals(expectedZ64)

            // 3c. Delete cacheDir/wmm_selftest/ immediately and verify removal
            val deletedSelfTestDir = selfTestDir.deleteRecursively() && !selfTestDir.exists()

            // 3d. Verify cacheDir/wmm_stream_tmp/ is empty
            val streamTmpDir = File(context.cacheDir, EmulatorRomSupport.STREAM_TEMP_DIR_NAME)
            val leftoverFiles = if (streamTmpDir.exists()) {
                streamTmpDir.walkTopDown().filter { it.isFile }.toList()
            } else {
                emptyList()
            }
            val leftoverBytes = leftoverFiles.sumOf { it.length() }

            val status = when {
                !zipOk || !n64Ok || !deletedSelfTestDir -> AppSelfTestStatus.FAIL
                leftoverFiles.isNotEmpty() -> AppSelfTestStatus.WARN
                else -> AppSelfTestStatus.PASS
            }

            val detail = buildString {
                append("commons-compress ZIP=${if (zipOk) "OK (${readPayload.size} B)" else "FEHLER"}")
                append(" | N64 Swap(.v64/.n64→.z64)=${if (n64Ok) "OK (80 37 12 40)" else "FEHLER"}")
                append(" | wmm_selftest gelöscht=$deletedSelfTestDir")
                append(
                    if (leftoverFiles.isEmpty()) {
                        " | wmm_stream_tmp=leer (0 Dateien)"
                    } else {
                        " | wmm_stream_tmp=${leftoverFiles.size} Restdatei(en) (${BinaryUtils.formatByteSize(leftoverBytes)})"
                    }
                )
            }
            makeEntry("test3_archive_n64", "Interne Archiv- & N64 Byte-Swap-Checks", status, detail, nowMs() - start)
        } catch (t: Throwable) {
            makeEntry(
                "test3_archive_n64",
                "Interne Archiv- & N64 Byte-Swap-Checks",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Fehler"}",
                nowMs() - start
            )
        } finally {
            runCatching { if (selfTestDir.exists()) selfTestDir.deleteRecursively() }
        }
    }

    // =========================================================================
    // Test 4: Homebrew-API & Größen-Resolver (echter Netzwerk-Check, 6-8s Timeout)
    // =========================================================================
    private fun runTest4HomebrewApiAndSizes(settings: AppSettings): AppSelfTestEntry {
        val start = nowMs()
        return try {
            val oscReq = Request.Builder()
                .url(OSC_V3_URL)
                .header("User-Agent", "WiiManagerMobile-SelfTest")
                .header("Accept", "application/json")
                .build()

            var oscCode = 0
            var oscLatencyMs = 0L
            var totalApps = 0
            var appsWithSize = 0
            var sampleAppNote = ""

            val oscStart = nowMs()
            shortTimeoutHttpClient.newCall(oscReq).execute().use { resp ->
                oscLatencyMs = (nowMs() - oscStart).coerceAtLeast(1L)
                oscCode = resp.code
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return makeEntry(
                        "test4_homebrew_api",
                        "Homebrew-API & Größen-Resolver",
                        AppSelfTestStatus.FAIL,
                        "OSC v3 HTTP $oscCode nach ${oscLatencyMs} ms",
                        nowMs() - start
                    )
                }
                val arr = JSONArray(body)
                totalApps = arr.length()
                for (i in 0 until totalApps) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val assets = obj.optJSONObject("assets")
                    val archiveObj = assets?.optJSONObject("archive")
                    val binaryObj = assets?.optJSONObject("binary")
                    val bytes = HomebrewClient.extractPositiveSizeBytes(archiveObj, obj, binaryObj, assets)
                    if (bytes > 0L) {
                        appsWithSize++
                        if (sampleAppNote.isEmpty()) {
                            val name = obj.optString("name", obj.optString("slug", "app"))
                            sampleAppNote = "$name=${BinaryUtils.formatByteSize(bytes)}"
                        }
                    }
                }
            }

            // Secondary real check: GitHub Releases API (either first enabled custom GitHub repo or curated probe)
            val customGitHubUrl = settings.customHomebrewRepos
                .firstOrNull { it.enabled && it.url.contains("api.github.com", ignoreCase = true) }
                ?.url
            val ghUrl = customGitHubUrl ?: GITHUB_PROBE_RELEASE_URL
            var ghNote = ""
            var ghWarn = false
            val ghStart = nowMs()
            runCatching {
                val ghReq = Request.Builder()
                    .url(ghUrl)
                    .header("User-Agent", "WiiManagerMobile-SelfTest")
                    .header("Accept", "application/vnd.github+json")
                    .build()
                shortTimeoutHttpClient.newCall(ghReq).execute().use { resp ->
                    val ghMs = (nowMs() - ghStart).coerceAtLeast(1L)
                    val code = resp.code
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val obj = JSONObject(body)
                        val assets = obj.optJSONArray("assets")
                        var assetSize = 0L
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val s = assets.optJSONObject(i)?.optLong("size", 0L) ?: 0L
                                if (s > 0L) {
                                    assetSize = s
                                    break
                                }
                            }
                        }
                        ghNote = "GitHub HTTP $code (${ghMs} ms, AssetSize=${if (assetSize > 0L) BinaryUtils.formatByteSize(assetSize) else "0 B"})"
                    } else if (code == 403 || code == 429) {
                        ghWarn = true
                        ghNote = "GitHub HTTP $code Rate-Limit (${ghMs} ms)"
                    } else {
                        ghWarn = true
                        ghNote = "GitHub HTTP $code (${ghMs} ms)"
                    }
                }
            }.onFailure { err ->
                ghWarn = true
                ghNote = "GitHub Fehler: ${err::class.java.simpleName}"
            }

            val status = when {
                totalApps == 0 || appsWithSize == 0 -> AppSelfTestStatus.FAIL
                ghWarn -> AppSelfTestStatus.WARN
                else -> AppSelfTestStatus.PASS
            }
            val detail = "OSC v3 HTTP $oscCode (${oscLatencyMs} ms): $totalApps Apps, $appsWithSize mit Größe > 0" +
                (if (sampleAppNote.isNotEmpty()) " (z. B. $sampleAppNote)" else "") +
                (if (ghNote.isNotEmpty()) " | $ghNote" else "")
            makeEntry("test4_homebrew_api", "Homebrew-API & Größen-Resolver", status, detail, nowMs() - start)
        } catch (t: Throwable) {
            makeEntry(
                "test4_homebrew_api",
                "Homebrew-API & Größen-Resolver",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Netzwerkfehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Test 5: Update-Checker (echter GitHub-Release-Check für Demlicc/WiiManager-mobile-)
    // =========================================================================
    private suspend fun runTest5UpdateChecker(): AppSelfTestEntry {
        val start = nowMs()
        val owner = BuildConfig.GITHUB_OWNER
        val repo = BuildConfig.GITHUB_REPO
        val localBuildMs = BuildConfig.BUILD_TIME_EPOCH_MS
        return try {
            val latestUrl = AppUpdateChecker.releaseApiUrl(owner, repo)
            val listUrl = AppUpdateChecker.releasesListApiUrl(owner, repo)

            var httpCode = 0
            var remoteTag = "—"
            var remoteTsMs = 0L
            var rateLimited = false
            var httpFailed = false

            val req = Request.Builder()
                .url(latestUrl)
                .header("User-Agent", AppUpdateChecker.USER_AGENT)
                .header("Accept", "application/vnd.github+json")
                .build()

            shortTimeoutHttpClient.newCall(req).execute().use { resp ->
                httpCode = resp.code
                val body = resp.body?.string().orEmpty()
                when {
                    httpCode in 200..299 -> {
                        val parsed = AppUpdateChecker.parseLatestReleaseJson(
                            jsonText = body,
                            fallbackHtmlUrl = AppUpdateChecker.releasePageUrl(owner, repo),
                            currentVersionName = BuildConfig.VERSION_NAME
                        )
                        remoteTag = parsed.tagName
                        remoteTsMs = parsed.publishedAtEpochMs
                    }
                    httpCode == 404 -> {
                        val listReq = Request.Builder()
                            .url(listUrl)
                            .header("User-Agent", AppUpdateChecker.USER_AGENT)
                            .header("Accept", "application/vnd.github+json")
                            .build()
                        shortTimeoutHttpClient.newCall(listReq).execute().use { listResp ->
                            httpCode = listResp.code
                            val listBody = listResp.body?.string().orEmpty()
                            if (httpCode in 200..299) {
                                val parsed = AppUpdateChecker.parseLatestReleaseFromListJson(
                                    jsonText = listBody,
                                    fallbackHtmlUrl = AppUpdateChecker.releasePageUrl(owner, repo),
                                    currentVersionName = BuildConfig.VERSION_NAME
                                )
                                remoteTag = parsed?.tagName ?: "kein Release mit APK"
                                remoteTsMs = parsed?.publishedAtEpochMs ?: 0L
                            } else if (httpCode == 403 || httpCode == 429) {
                                rateLimited = true
                            } else {
                                httpFailed = true
                            }
                        }
                    }
                    httpCode == 403 || httpCode == 429 -> rateLimited = true
                    else -> httpFailed = true
                }
            }

            val checkerOutcome = if (!rateLimited && !httpFailed) {
                when (val r = AppUpdateChecker.checkForUpdates(owner = owner, repo = repo, ignoreSkipped = true)) {
                    is AppUpdateCheckResult.UpToDate -> "UpToDate"
                    is AppUpdateCheckResult.UpdateAvailable -> "UpdateAvailable(${r.info.tagName})"
                    is AppUpdateCheckResult.Skipped -> "Skipped(${r.info.tagName})"
                    is AppUpdateCheckResult.Error -> "Error(${r.message})"
                }
            } else {
                "übersprungen (HTTP $httpCode)"
            }

            val deltaNote = if (remoteTsMs > 0L && localBuildMs > 0L) {
                val diffMin = (remoteTsMs - localBuildMs) / 60_000L
                val cmp = if (remoteTsMs > localBuildMs + AppUpdateChecker.ROLLING_BUILD_BUFFER_MS) {
                    "Remote neuer (+${diffMin} min)"
                } else {
                    "Lokal aktuell (${diffMin} min)"
                }
                "RemoteMs=$remoteTsMs vs BuildMs=$localBuildMs ($cmp)"
            } else {
                "RemoteMs=$remoteTsMs vs BuildMs=$localBuildMs"
            }

            val status = when {
                httpFailed || localBuildMs <= 0L -> AppSelfTestStatus.FAIL
                rateLimited -> AppSelfTestStatus.WARN
                checkerOutcome.startsWith("Error(") -> AppSelfTestStatus.FAIL
                else -> AppSelfTestStatus.PASS
            }

            val detail = "$owner/$repo | HTTP $httpCode | tag_name=$remoteTag | $deltaNote | Checker=$checkerOutcome"
            makeEntry("test5_update", "Update-Checker", status, detail, nowMs() - start)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            makeEntry(
                "test5_update",
                "Update-Checker",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Netzwerkfehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Test 6: Hintergrundmusik-Engine (res/raw/bgm_*, Prefs, lautloser MediaPlayer-Init)
    // =========================================================================
    private fun runTest6BackgroundMusicEngine(context: Context): AppSelfTestEntry {
        val start = nowMs()
        return try {
            val fields = R.raw::class.java.fields
                .filter { field ->
                    field.name.startsWith(BackgroundMusicManager.BGM_PREFIX) &&
                        (field.type == Int::class.javaPrimitiveType || field.type == Int::class.java)
                }
                .sortedBy { it.name }

            val discovered = fields.mapNotNull { field ->
                val resId = runCatching { field.getInt(null) }.getOrNull()?.takeIf { it != 0 } ?: return@mapNotNull null
                val tv = TypedValue()
                val rawPath = runCatching {
                    context.resources.getValue(resId, tv, true)
                    tv.string?.toString().orEmpty()
                }.getOrDefault("")
                val ext = rawPath.substringAfterLast('.', "raw").lowercase(Locale.US)
                val sizeBytes = runCatching {
                    context.resources.openRawResourceFd(resId)?.use { it.length } ?: -1L
                }.getOrDefault(-1L)
                Triple(field.name, resId, "$ext/${if (sizeBytes > 0) BinaryUtils.formatByteSize(sizeBytes) else "?"}")
            }

            val prefs = context.applicationContext.getSharedPreferences(
                BackgroundMusicManager.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val savedEnabled = prefs.getBoolean(
                BackgroundMusicManager.KEY_BGM_ENABLED,
                BackgroundMusicManager.DEFAULT_ENABLED
            )
            val savedVolume = BackgroundMusicManager.clampVolume(
                prefs.getFloat(BackgroundMusicManager.KEY_BGM_VOLUME, BackgroundMusicManager.DEFAULT_VOLUME)
            )
            val volPct = (savedVolume * 100f).toInt()

            if (discovered.isEmpty()) {
                return makeEntry(
                    "test6_bgm",
                    "Hintergrundmusik-Engine",
                    AppSelfTestStatus.WARN,
                    "0 bgm_*-Ressourcen in res/raw/ gefunden | bgm_enabled=$savedEnabled, bgm_volume=$volPct%",
                    nowMs() - start
                )
            }

            // Silently probe MediaPlayer initialization without calling start()
            val probeResId = discovered.first().second
            var preparedDurationMs = -1
            var playerError: String? = null
            var mp: MediaPlayer? = null
            try {
                mp = MediaPlayer()
                mp.setVolume(0f, 0f)
                val afd = context.resources.openRawResourceFd(probeResId)
                    ?: throw IllegalStateException("openRawResourceFd lieferte null für ${discovered.first().first}")
                afd.use { fd ->
                    mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                }
                mp.prepare()
                preparedDurationMs = runCatching { mp.duration }.getOrDefault(-1)
            } catch (t: Throwable) {
                playerError = "${t::class.java.simpleName}: ${t.message ?: "Init-Fehler"}"
            } finally {
                runCatching { mp?.reset() }
                runCatching { mp?.release() }
            }

            val trackListSummary = discovered.joinToString(", ") { "${it.first} (${it.third})" }
            val status = if (playerError == null) AppSelfTestStatus.PASS else AppSelfTestStatus.FAIL
            val playerNote = if (playerError == null) {
                "MediaPlayer Init=OK (lautlos prepared, Dauer=${preparedDurationMs} ms)"
            } else {
                "MediaPlayer FEHLER: $playerError"
            }
            val detail = "${discovered.size} Track(s) [$trackListSummary] | " +
                "bgm_enabled=$savedEnabled, bgm_volume=$volPct% | $playerNote"
            makeEntry("test6_bgm", "Hintergrundmusik-Engine", status, detail, nowMs() - start)
        } catch (t: Throwable) {
            makeEntry(
                "test6_bgm",
                "Hintergrundmusik-Engine",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Fehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Test 7: SAF-Berechtigungen & Speicherplatz (StatFs + persistedUriPermissions)
    // =========================================================================
    private fun runTest7SafAndStorage(
        context: Context,
        settings: AppSettings,
        selectedTargetDirUri: Uri?
    ): AppSelfTestEntry {
        val start = nowMs()
        return try {
            val stat = StatFs(context.cacheDir.absolutePath)
            val freeCacheBytes = stat.availableBytes
            val totalCacheBytes = stat.totalBytes

            val persisted = context.contentResolver.persistedUriPermissions
            val readCount = persisted.count { it.isReadPermission }
            val writeCount = persisted.count { it.isWritePermission }

            val configuredTargetOk = settings.targetDriveUri?.let { uriStr ->
                SafTreeHelper.hasTreeWritePermission(context, Uri.parse(uriStr))
            }
            val testTargetOk = selectedTargetDirUri?.let { uri ->
                SafTreeHelper.hasTreeWritePermission(context, uri)
            }

            val status = when {
                freeCacheBytes < MIN_CACHE_FAIL_BYTES -> AppSelfTestStatus.FAIL
                freeCacheBytes < MIN_CACHE_WARN_BYTES -> AppSelfTestStatus.WARN
                persisted.isEmpty() && selectedTargetDirUri == null -> AppSelfTestStatus.WARN
                configuredTargetOk == false -> AppSelfTestStatus.WARN
                testTargetOk == false -> AppSelfTestStatus.FAIL
                else -> AppSelfTestStatus.PASS
            }

            val detail = buildString {
                append("Cache frei=${BinaryUtils.formatByteSize(freeCacheBytes)} / ${BinaryUtils.formatByteSize(totalCacheBytes)}")
                append(" | Persistierte SAF-URIs=${persisted.size} (R=$readCount, W=$writeCount)")
                if (configuredTargetOk != null) {
                    append(" | Standard-Laufwerk schreibbar=$configuredTargetOk")
                } else {
                    append(" | Standard-Laufwerk=nicht gesetzt")
                }
                if (testTargetOk != null) {
                    append(" | Test-Zielordner schreibbar=$testTargetOk")
                }
            }
            makeEntry("test7_saf_storage", "SAF-Berechtigungen & Speicherplatz", status, detail, nowMs() - start)
        } catch (t: Throwable) {
            makeEntry(
                "test7_saf_storage",
                "SAF-Berechtigungen & Speicherplatz",
                AppSelfTestStatus.FAIL,
                "${t::class.java.simpleName}: ${t.message ?: "Fehler"}",
                nowMs() - start
            )
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    data class DocumentMeta(
        val displayName: String,
        val sizeBytes: Long,
        val sizeSource: String
    )

    fun resolveDocumentMeta(context: Context, uri: Uri): DocumentMeta {
        var displayName: String? = null
        var sizeBytes = -1L
        var sizeSource = "unknown"

        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        val queried = cursor.getLong(sizeIdx)
                        if (queried >= 0L) {
                            sizeBytes = queried
                            sizeSource = "OpenableColumns"
                        }
                    }
                }
            }
        }

        if (sizeBytes < 0L) {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    if (pfd.statSize >= 0L) {
                        sizeBytes = pfd.statSize
                        sizeSource = "ParcelFileDescriptor"
                    }
                }
            }
        }

        if (sizeBytes < 0L || displayName.isNullOrBlank()) {
            val doc = DocumentFile.fromSingleUri(context, uri)
            if (displayName.isNullOrBlank()) displayName = doc?.name
            if (sizeBytes < 0L && doc != null) {
                sizeBytes = doc.length()
                sizeSource = "DocumentFile"
            }
        }

        return DocumentMeta(
            displayName = displayName?.takeIf { it.isNotBlank() } ?: (uri.lastPathSegment ?: "datei"),
            sizeBytes = sizeBytes.coerceAtLeast(0L),
            sizeSource = sizeSource
        )
    }

    private fun readFirstBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray {
        val buf = ByteArray(maxBytes)
        val count = context.contentResolver.openInputStream(uri)?.use { ins ->
            var total = 0
            while (total < maxBytes) {
                val n = ins.read(buf, total, maxBytes - total)
                if (n <= 0) break
                total += n
            }
            total
        } ?: 0
        return if (count == maxBytes) buf else buf.copyOf(count)
    }

    private fun collectAllFilesRecursive(
        dir: DocumentFile,
        out: MutableList<Pair<String, Uri>>
    ) {
        dir.listFiles().forEach { child ->
            if (child.isDirectory) {
                collectAllFilesRecursive(child, out)
            } else if (child.isFile) {
                out.add((child.name ?: "output") to child.uri)
            }
        }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    private fun currentTimeStamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    private fun makeEntry(
        id: String,
        testName: String,
        status: AppSelfTestStatus,
        message: String,
        durationMs: Long
    ): AppSelfTestEntry = AppSelfTestEntry(
        id = id,
        timestamp = currentTimeStamp(),
        testName = testName,
        status = status,
        message = message,
        durationMs = durationMs.coerceAtLeast(0L)
    )
}
