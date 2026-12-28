package com.example.tools

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.BuildConfig
import com.example.io.AppUpdateCheckResult
import com.example.io.AppUpdateChecker
import com.example.io.BinaryUtils
import com.example.io.HomebrewClient
import com.example.io.HomebrewMultiSourceClient
import com.example.io.WbfsCodec
import com.example.io.WiiClusterCrypto
import com.example.io.WiiLfgGenerator
import com.example.io.WiiloadClient
import com.example.io.WiiloadTestResult
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.GitHubFeedStatus
import com.example.model.SplitPreset
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

enum class SelfTestStatus {
    PASS,
    WARN,
    FAIL
}

enum class SelfTestCategory(val label: String) {
    WII_ENGINE("Wii Engine"),
    CONVERTER("Multi-System"),
    NETWORK("Netzwerk & APIs"),
    WIILOAD("Wiiload v0.5"),
    STORAGE("Speicher & SAF")
}

data class SelfTestResult(
    val id: String,
    val category: SelfTestCategory,
    val title: String,
    val status: SelfTestStatus,
    val durationMs: Long,
    val detail: String
)

object DeveloperSelfTestRunner {

    private const val GAMETDB_PROBE_URL_US = "https://art.gametdb.com/wii/cover/US/RMCP01.png"
    private const val GAMETDB_PROBE_URL_EN = "https://art.gametdb.com/wii/cover/EN/RMCP01.png"
    private const val SAF_PROBE_FILE_NAME = ".wmm_selftest.tmp"
    private const val BENCHMARK_BYTES = 2 * 1024 * 1024 // 2 MiB

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun runAll(
        context: Context,
        settings: AppSettings,
        onProgress: (completed: Int, total: Int, latest: SelfTestResult) -> Unit = { _, _, _ -> }
    ): List<SelfTestResult> = withContext(Dispatchers.IO) {
        val checks: List<suspend () -> SelfTestResult> = listOf(
            // 1. Wii Engine & Integrity
            { testWiiAndGcMagicDetection() },
            { testLfgPrngDeterminism() },
            { testH0H1H2ClusterHashing() },
            { testWbfsHeaderAndFat32Split() },
            // 2. Multi-System Converter (real temp files in cacheDir)
            { testN64ByteSwapInCacheDir(context.cacheDir) },
            { testPs1AutoCueInCacheDir(context.cacheDir) },
            { testZipDetectAndExtractInCacheDir(context) },
            // 3. Network & APIs (real live HTTP)
            { testOscCatalogAndIcon() },
            { testGitHubReleasesFeed(context) },
            { testAppUpdateCheckerLive() },
            { testGameTdbCoverServer() },
            // 4. Wiiload v0.5 Protocol
            { testWiiloadPacketRoundTrip() },
            { testWiiloadTcpConnection(settings) },
            // 5. Storage, SAF & I/O Speed
            { testCacheDirIoThroughput(context.cacheDir) },
            { testSafTargetDriveProbe(context, settings.targetDriveUri) }
        )

        val results = ArrayList<SelfTestResult>(checks.size)
        for ((index, check) in checks.withIndex()) {
            currentCoroutineContext().ensureActive()
            val result = try {
                check()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                SelfTestResult(
                    id = "unexpected_$index",
                    category = SelfTestCategory.WII_ENGINE,
                    title = "Check #${index + 1}",
                    status = SelfTestStatus.FAIL,
                    durationMs = 0L,
                    detail = "${t::class.java.simpleName}: ${t.message.orEmpty()}"
                )
            }
            results.add(result)
            onProgress(index + 1, checks.size, result)
        }
        results
    }

    fun buildReportText(results: List<SelfTestResult>): String {
        val passCount = results.count { it.status == SelfTestStatus.PASS }
        val warnCount = results.count { it.status == SelfTestStatus.WARN }
        val failCount = results.count { it.status == SelfTestStatus.FAIL }
        val totalMs = results.sumOf { it.durationMs }
        return buildString {
            appendLine("Wii Manager Mobile — System-Selbsttest")
            appendLine("Version: v${BuildConfig.VERSION_NAME} | BuildTimeMs: ${BuildConfig.BUILD_TIME_EPOCH_MS}")
            appendLine("Ergebnis: $passCount PASS • $warnCount WARN • $failCount FAIL (${totalMs} ms)")
            appendLine("---")
            results.forEach { item ->
                appendLine("[${item.status.name}] ${item.category.label} / ${item.title} (${item.durationMs} ms)")
                appendLine("  ${item.detail}")
            }
        }.trimEnd()
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    private inline fun timed(
        id: String,
        category: SelfTestCategory,
        title: String,
        block: () -> Pair<SelfTestStatus, String>
    ): SelfTestResult {
        val start = nowMs()
        return try {
            val (status, detail) = block()
            SelfTestResult(
                id = id,
                category = category,
                title = title,
                status = status,
                durationMs = (nowMs() - start).coerceAtLeast(0L),
                detail = detail
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SelfTestResult(
                id = id,
                category = category,
                title = title,
                status = SelfTestStatus.FAIL,
                durationMs = (nowMs() - start).coerceAtLeast(0L),
                detail = "${t::class.java.simpleName}: ${t.message ?: "Unbekannter Fehler"}"
            )
        }
    }

    // --- 1. Wii Engine & Integrity ---

    internal fun testWiiAndGcMagicDetection(): SelfTestResult = timed(
        id = "wii_gc_magic",
        category = SelfTestCategory.WII_ENGINE,
        title = "Wii vs. GameCube Magic"
    ) {
        val wiiHeader = ByteArray(0x40)
        BinaryUtils.writeU32BE(wiiHeader, 0x18, BinaryUtils.WII_MAGIC.toLong())
        val gcHeader = ByteArray(0x40)
        BinaryUtils.writeU32BE(gcHeader, 0x1C, BinaryUtils.GC_MAGIC.toLong())

        val wiiRead = BinaryUtils.readI32BE(wiiHeader, 0x18)
        val gcRead = BinaryUtils.readI32BE(gcHeader, 0x1C)
        val wiiSys = EmulatorRomSupport.detectNintendoOrPs1DiscSystemFromHeader(wiiHeader, "test.iso")
        val gcSys = EmulatorRomSupport.detectNintendoOrPs1DiscSystemFromHeader(gcHeader, "test.iso")

        val ok = wiiRead == BinaryUtils.WII_MAGIC &&
            gcRead == BinaryUtils.GC_MAGIC &&
            wiiSys == ConsoleSystem.WII &&
            gcSys == ConsoleSystem.GAMECUBE

        if (ok) {
            SelfTestStatus.PASS to "Wii 0x5D1C9EA3 -> ${wiiSys.name}, GC 0xC2339F3D -> ${gcSys.name}"
        } else {
            SelfTestStatus.FAIL to "Mismatch: wii=$wiiSys gc=$gcSys"
        }
    }

    internal fun testLfgPrngDeterminism(): SelfTestResult = timed(
        id = "wii_lfg_prng",
        category = SelfTestCategory.WII_ENGINE,
        title = "LFG PRNG Determinismus"
    ) {
        val seedA = ByteArray(WiiLfgGenerator.SEED_BYTES) { i -> ((i * 37 + 11) and 0xFF).toByte() }
        val seedB = seedA.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }

        val g1 = WiiLfgGenerator().apply { initializeFromSeedBytes(seedA) }
        val g2 = WiiLfgGenerator().apply { initializeFromSeedBytes(seedA) }
        val g3 = WiiLfgGenerator().apply { initializeFromSeedBytes(seedB) }

        val out1 = ByteArray(WiiLfgGenerator.BUFFER_BYTES)
        val out2 = ByteArray(WiiLfgGenerator.BUFFER_BYTES)
        val out3 = ByteArray(WiiLfgGenerator.BUFFER_BYTES)
        g1.fillBytes(out1, 0, out1.size)
        g2.fillBytes(out2, 0, out2.size)
        g3.fillBytes(out3, 0, out3.size)

        val deterministic = out1.contentEquals(out2)
        val seedSensitive = !out1.contentEquals(out3)
        val nonZero = out1.any { it.toInt() != 0 }

        if (deterministic && seedSensitive && nonZero) {
            SelfTestStatus.PASS to "2084 B reproduzierbar, Seed-sensitiv & nicht-null"
        } else {
            SelfTestStatus.FAIL to "det=$deterministic, diffSeed=$seedSensitive, nonZero=$nonZero"
        }
    }

    internal fun testH0H1H2ClusterHashing(): SelfTestResult = timed(
        id = "wii_h0_h3_hash",
        category = SelfTestCategory.WII_ENGINE,
        title = "SHA-1 / H0–H2 Cluster-Hash"
    ) {
        val payload = ByteArray(WiiClusterCrypto.PAYLOAD_SIZE) { i -> ((i * 13 + 7) and 0xFF).toByte() }
        val partKey = ByteArray(16) { i -> (i + 1).toByte() }
        val out1 = ByteArray(WiiClusterCrypto.CLUSTER_SIZE)
        val out2 = ByteArray(WiiClusterCrypto.CLUSTER_SIZE)
        val h2Out = ByteArray(WiiClusterCrypto.H2_REGION_SIZE)

        WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = payload,
            clusterCount = 1,
            partKey = partKey,
            exceptions = emptyList(),
            outClusters = out1,
            outH2Table = h2Out
        )
        WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = payload,
            clusterCount = 1,
            partKey = partKey,
            exceptions = emptyList(),
            outClusters = out2
        )

        val deterministic = out1.contentEquals(out2)
        val h2NonZero = h2Out.any { it.toInt() != 0 }
        val encryptedDiffers = !out1.copyOfRange(0x400, 0x420).contentEquals(payload.copyOfRange(0, 0x20))

        if (deterministic && h2NonZero && encryptedDiffers) {
            val h2Hex = h2Out.take(4).joinToString("") { "%02X".format(it) }
            SelfTestStatus.PASS to "H0/H1/H2 + AES-128-CBC OK (H2=$h2Hex…)"
        } else {
            SelfTestStatus.FAIL to "det=$deterministic, h2NonZero=$h2NonZero, encDiff=$encryptedDiffers"
        }
    }

    internal fun testWbfsHeaderAndFat32Split(): SelfTestResult = timed(
        id = "wii_wbfs_fat32",
        category = SelfTestCategory.WII_ENGINE,
        title = "WBFS-Header & 4-GiB-FAT32-Split"
    ) {
        val blockZero = ByteArray(4096)
        val discHeader = ByteArray(256)
        "RMCP01".toByteArray(Charsets.US_ASCII).copyInto(discHeader, 0)
        BinaryUtils.writeU32BE(discHeader, 0x18, BinaryUtils.WII_MAGIC.toLong())

        val nHdSec = 8192L // 4 MiB virtual
        WbfsCodec.populateWbfsHeaderBlock(
            blockZero = blockZero,
            nHdSec = nHdSec,
            hdSecShift = 9,
            wbfsSecShift = 21,
            discHeader = discHeader,
            wlbaTable = intArrayOf(0, 1)
        )

        val magicOk = BinaryUtils.readI32BE(blockZero, 0) == BinaryUtils.WBFS_MAGIC_BE
        val nHdSecOk = BinaryUtils.readU32BE(blockZero, 4) == nHdSec
        val slot0Ok = blockZero[12].toInt() == 1
        val wlbaOk = BinaryUtils.readU16BE(blockZero, 0x300) == 0 && BinaryUtils.readU16BE(blockZero, 0x302) == 1
        val splitBytes = SplitPreset.FAT32_4GB.maxBytes
        val fat32Ok = splitBytes in 1L..0xFFFFFFFFL && (splitBytes % 32768L == 0L)

        if (magicOk && nHdSecOk && slot0Ok && wlbaOk && fat32Ok) {
            SelfTestStatus.PASS to "WBFS magic OK, Split=$splitBytes B (32-KiB-aligned)"
        } else {
            SelfTestStatus.FAIL to "magic=$magicOk, nHdSec=$nHdSecOk, slot0=$slot0Ok, wlba=$wlbaOk, fat32=$fat32Ok"
        }
    }

    // --- 2. Multi-System Converter (real cacheDir files) ---

    internal fun testN64ByteSwapInCacheDir(cacheDir: File): SelfTestResult = timed(
        id = "conv_n64_byteswap",
        category = SelfTestCategory.CONVERTER,
        title = "N64 Byte-Swap (.v64/.n64 → .z64)"
    ) {
        val dir = File(cacheDir, "wmm_selftest_n64").apply { mkdirs() }
        val expectedZ64 = byteArrayOf(
            0x80.toByte(), 0x37, 0x12, 0x40,
            0x00, 0x11, 0x22, 0x33,
            0x44, 0x55, 0x66, 0x77,
            0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte()
        )
        val v64File = File(dir, "dummy.v64")
        val n64File = File(dir, "dummy.n64")
        try {
            val v64Bytes = expectedZ64.copyOf()
            var i = 0
            while (i + 1 < v64Bytes.size) {
                val t = v64Bytes[i]; v64Bytes[i] = v64Bytes[i + 1]; v64Bytes[i + 1] = t; i += 2
            }
            val n64Bytes = expectedZ64.copyOf()
            i = 0
            while (i + 3 < n64Bytes.size) {
                val b0 = n64Bytes[i]; val b1 = n64Bytes[i + 1]
                n64Bytes[i] = n64Bytes[i + 3]; n64Bytes[i + 1] = n64Bytes[i + 2]
                n64Bytes[i + 2] = b1; n64Bytes[i + 3] = b0; i += 4
            }
            v64File.writeBytes(v64Bytes)
            n64File.writeBytes(n64Bytes)

            val readV64 = v64File.readBytes()
            val readN64 = n64File.readBytes()
            val orderV64 = EmulatorRomSupport.detectN64ByteOrder(readV64, readV64.size)
            val orderN64 = EmulatorRomSupport.detectN64ByteOrder(readN64, readN64.size)
            EmulatorRomSupport.convertN64ChunkToBigEndianInPlace(readV64, readV64.size, orderV64)
            EmulatorRomSupport.convertN64ChunkToBigEndianInPlace(readN64, readN64.size, orderN64)

            val ok = orderV64 == N64ByteOrder.BYTE_SWAPPED_V64 &&
                orderN64 == N64ByteOrder.LITTLE_ENDIAN_N64 &&
                readV64.contentEquals(expectedZ64) &&
                readN64.contentEquals(expectedZ64)

            if (ok) {
                SelfTestStatus.PASS to "v64 & n64 bytegenau nach Big-Endian .z64 konvertiert"
            } else {
                SelfTestStatus.FAIL to "orderV64=$orderV64, orderN64=$orderN64, v64Eq=${readV64.contentEquals(expectedZ64)}, n64Eq=${readN64.contentEquals(expectedZ64)}"
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    internal fun testPs1AutoCueInCacheDir(cacheDir: File): SelfTestResult = timed(
        id = "conv_ps1_autocue",
        category = SelfTestCategory.CONVERTER,
        title = "PS1 Auto-CUE Generator"
    ) {
        val dir = File(cacheDir, "wmm_selftest_ps1").apply { mkdirs() }
        val binFile = File(dir, "TestGame.bin")
        val cueFile = File(dir, "TestGame.cue")
        try {
            binFile.writeBytes(ByteArray(2352) { 0x5A })
            val cueText = EmulatorRomSupport.buildCueSheetContent(binFile.name)
            cueFile.writeText(cueText, Charsets.UTF_8)
            val readBack = cueFile.readText(Charsets.UTF_8)
            val ok = readBack.contains("FILE \"TestGame.bin\" BINARY") &&
                readBack.contains("TRACK 01 MODE2/2352") &&
                readBack.contains("INDEX 01 00:00:00")
            if (ok) {
                SelfTestStatus.PASS to "FILE / TRACK 01 MODE2/2352 / INDEX 01 00:00:00 verifiziert"
            } else {
                SelfTestStatus.FAIL to "Unerwarteter CUE-Inhalt: ${readBack.replace("\r\n", " | ")}"
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun testZipDetectAndExtractInCacheDir(context: Context): SelfTestResult = timed(
        id = "conv_zip_extract",
        category = SelfTestCategory.CONVERTER,
        title = "ZIP-Erkennung & Entpacken (.sfc)"
    ) {
        val dir = File(context.cacheDir, "wmm_selftest_zip").apply { mkdirs() }
        val zipFile = File(dir, "snes_test.zip")
        val outFile = File(dir, "extracted.sfc")
        val payload = ByteArray(1024) { i -> ((i * 29 + 3) and 0xFF).toByte() }
        try {
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                zos.putNextEntry(ZipEntry("SuperTest.sfc"))
                zos.write(payload)
                zos.closeEntry()
            }

            val inspection = EmulatorRomSupport.inspectZipForRetroRom(
                context = context,
                uri = Uri.fromFile(zipFile),
                relativeFolder = ""
            )
            var extractedBytes = ByteArray(0)
            ZipFile(zipFile).use { zf ->
                val entry = zf.getEntry("SuperTest.sfc")
                    ?: return@timed SelfTestStatus.FAIL to "ZIP-Eintrag SuperTest.sfc fehlt"
                zf.getInputStream(entry).use { ins ->
                    FileOutputStream(outFile).use { fos -> ins.copyTo(fos) }
                }
            }
            extractedBytes = outFile.readBytes()

            val ok = inspection.system == ConsoleSystem.SNES &&
                extractedBytes.contentEquals(payload)
            if (ok) {
                SelfTestStatus.PASS to "Erkannt als SNES (${inspection.primaryEntryName}), ${extractedBytes.size} B exakt entpackt"
            } else {
                SelfTestStatus.FAIL to "detected=${inspection.system}, equal=${extractedBytes.contentEquals(payload)}"
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- 3. Network & APIs (real HTTP) ---

    private suspend fun testOscCatalogAndIcon(): SelfTestResult {
        val start = nowMs()
        return try {
            val apps = HomebrewClient.fetchCatalog()
            if (apps.isEmpty()) {
                return SelfTestResult(
                    id = "net_osc",
                    category = SelfTestCategory.NETWORK,
                    title = "Open Shop Channel (OSC v3)",
                    status = SelfTestStatus.FAIL,
                    durationMs = nowMs() - start,
                    detail = "HTTP 200, aber 0 Apps geparst"
                )
            }
            val iconUrl = apps.firstOrNull { it.iconUrl?.startsWith("https://") == true }?.iconUrl
            val iconNote = if (iconUrl != null) {
                val req = Request.Builder().url(iconUrl).header("User-Agent", "WiiManagerMobile").build()
                httpClient.newCall(req).execute().use { resp ->
                    val len = resp.body?.bytes()?.size ?: 0
                    if (resp.isSuccessful && len > 0) "Icon HTTP ${resp.code} ($len B)"
                    else "Icon HTTP ${resp.code}"
                }
            } else {
                "Kein Icon-Link im Katalog"
            }
            val status = if (iconNote.startsWith("Icon HTTP 200")) SelfTestStatus.PASS else SelfTestStatus.WARN
            SelfTestResult(
                id = "net_osc",
                category = SelfTestCategory.NETWORK,
                title = "Open Shop Channel (OSC v3)",
                status = status,
                durationMs = nowMs() - start,
                detail = "${apps.size} Apps geladen • $iconNote"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SelfTestResult(
                id = "net_osc",
                category = SelfTestCategory.NETWORK,
                title = "Open Shop Channel (OSC v3)",
                status = SelfTestStatus.FAIL,
                durationMs = nowMs() - start,
                detail = t.message ?: t::class.java.simpleName
            )
        }
    }

    private suspend fun testGitHubReleasesFeed(context: Context): SelfTestResult {
        val start = nowMs()
        return try {
            val result = HomebrewMultiSourceClient.fetchCuratedGitHubReleases(
                context = context,
                forceRefresh = true
            )
            val ms = nowMs() - start
            when (result.status) {
                GitHubFeedStatus.OK -> SelfTestResult(
                    id = "net_github_feed",
                    category = SelfTestCategory.NETWORK,
                    title = "GitHub Releases Feed",
                    status = SelfTestStatus.PASS,
                    durationMs = ms,
                    detail = "HTTP 200 OK • ${result.apps.size} Releases/Apps geladen"
                )
                GitHubFeedStatus.RATE_LIMITED -> SelfTestResult(
                    id = "net_github_feed",
                    category = SelfTestCategory.NETWORK,
                    title = "GitHub Releases Feed",
                    status = SelfTestStatus.WARN,
                    durationMs = ms,
                    detail = "Rate-Limit (403/429): ${result.errorDetail.orEmpty()} (${result.apps.size} im Cache)"
                )
                GitHubFeedStatus.ERROR -> SelfTestResult(
                    id = "net_github_feed",
                    category = SelfTestCategory.NETWORK,
                    title = "GitHub Releases Feed",
                    status = SelfTestStatus.FAIL,
                    durationMs = ms,
                    detail = result.errorDetail ?: "Unbekannter API-Fehler"
                )
                GitHubFeedStatus.IDLE, GitHubFeedStatus.LOADING -> SelfTestResult(
                    id = "net_github_feed",
                    category = SelfTestCategory.NETWORK,
                    title = "GitHub Releases Feed",
                    status = SelfTestStatus.WARN,
                    durationMs = ms,
                    detail = "Status: ${result.status.name} (${result.apps.size} Apps)"
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SelfTestResult(
                id = "net_github_feed",
                category = SelfTestCategory.NETWORK,
                title = "GitHub Releases Feed",
                status = SelfTestStatus.FAIL,
                durationMs = nowMs() - start,
                detail = t.message ?: t::class.java.simpleName
            )
        }
    }

    private suspend fun testAppUpdateCheckerLive(): SelfTestResult {
        val start = nowMs()
        return try {
            val buildTimeOk = BuildConfig.BUILD_TIME_EPOCH_MS > 0L
            val latestUrl = AppUpdateChecker.releaseApiUrl()
            val req = Request.Builder()
                .url(latestUrl)
                .header("User-Agent", AppUpdateChecker.USER_AGENT)
                .header("Accept", "application/vnd.github+json")
                .build()
            var httpNote = ""
            var apkNote = ""
            var rateLimited = false
            var failed = false
            httpClient.newCall(req).execute().use { resp ->
                val code = resp.code
                val body = resp.body?.string().orEmpty()
                when {
                    code in 200..299 -> {
                        httpNote = "HTTP $code"
                        val assets = runCatching { JSONObject(body).optJSONArray("assets") }.getOrNull()
                        val hasApk = assets != null && (0 until assets.length()).any { idx ->
                            assets.optJSONObject(idx)?.optString("name", "")?.endsWith(".apk", ignoreCase = true) == true
                        }
                        apkNote = if (hasApk) "APK-Asset gefunden" else "kein APK-Asset"
                    }
                    code == 404 -> {
                        val listReq = Request.Builder()
                            .url(AppUpdateChecker.releasesListApiUrl())
                            .header("User-Agent", AppUpdateChecker.USER_AGENT)
                            .header("Accept", "application/vnd.github+json")
                            .build()
                        httpClient.newCall(listReq).execute().use { listResp ->
                            val listCode = listResp.code
                            val listBody = listResp.body?.string().orEmpty()
                            httpNote = "latest 404 → list HTTP $listCode"
                            if (listCode in 200..299) {
                                val arr = runCatching { JSONArray(listBody) }.getOrNull()
                                apkNote = "${arr?.length() ?: 0} Releases"
                            } else if (listCode == 403 || listCode == 429) {
                                rateLimited = true
                            } else {
                                failed = true
                            }
                        }
                    }
                    code == 403 || code == 429 -> {
                        rateLimited = true
                        httpNote = "HTTP $code (Rate-Limit)"
                    }
                    else -> {
                        failed = true
                        httpNote = "HTTP $code"
                    }
                }
            }

            val checkerState = when (val res = AppUpdateChecker.checkForUpdates(ignoreSkipped = true)) {
                is AppUpdateCheckResult.UpToDate -> "UpToDate"
                is AppUpdateCheckResult.UpdateAvailable -> "Update ${res.info.tagName}"
                is AppUpdateCheckResult.Skipped -> "Skipped ${res.info.tagName}"
                is AppUpdateCheckResult.Error -> "Error: ${res.message}"
            }

            val status = when {
                failed || !buildTimeOk -> SelfTestStatus.FAIL
                rateLimited -> SelfTestStatus.WARN
                else -> SelfTestStatus.PASS
            }
            val detail = "${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO} • $httpNote" +
                (if (apkNote.isNotEmpty()) " • $apkNote" else "") +
                " • BUILD_TIME=${if (buildTimeOk) "OK" else "0!"} • $checkerState"
            SelfTestResult(
                id = "net_update_checker",
                category = SelfTestCategory.NETWORK,
                title = "App Update-Checker",
                status = status,
                durationMs = nowMs() - start,
                detail = detail
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SelfTestResult(
                id = "net_update_checker",
                category = SelfTestCategory.NETWORK,
                title = "App Update-Checker",
                status = SelfTestStatus.FAIL,
                durationMs = nowMs() - start,
                detail = t.message ?: t::class.java.simpleName
            )
        }
    }

    private fun testGameTdbCoverServer(): SelfTestResult = timed(
        id = "net_gametdb",
        category = SelfTestCategory.NETWORK,
        title = "GameTDB Cover-Server (RMCP01)"
    ) {
        val urls = listOf(GAMETDB_PROBE_URL_US, GAMETDB_PROBE_URL_EN)
        var lastCode = 0
        for (url in urls) {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "WiiManagerMobile")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                lastCode = resp.code
                if (resp.isSuccessful) {
                    val region = if (url.contains("/US/")) "US" else "EN"
                    return@timed SelfTestStatus.PASS to "HTTP ${resp.code} OK ($region/RMCP01.png)"
                }
            }
        }
        SelfTestStatus.WARN to "GameTDB lieferte HTTP $lastCode für RMCP01"
    }

    // --- 4. Wiiload v0.5 Protocol ---

    internal fun testWiiloadPacketRoundTrip(): SelfTestResult = timed(
        id = "wiiload_packet",
        category = SelfTestCategory.WIILOAD,
        title = "Wiiload v0.5 Paket & Zlib-Roundtrip"
    ) {
        val rawDol = ByteArray(4096) { i -> ((i / 16) xor (i * 7)).toByte() }
        val prepared = WiiloadClient.preparePayloadFromBytes("selftest.dol", rawDol)
        val argsBytes = prepared.argsString.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val header = WiiloadClient.buildHeader(
            argsLen = argsBytes.size,
            compressedSize = prepared.compressedSize.toLong(),
            uncompressedSize = prepared.uncompressedSize.toLong()
        )

        val magicOk = header.size == 16 &&
            header[0] == 'H'.code.toByte() &&
            header[1] == 'A'.code.toByte() &&
            header[2] == 'X'.code.toByte() &&
            header[3] == 'X'.code.toByte()
        val versionOk = header[4] == 0x00.toByte() && header[5] == 0x05.toByte()
        val argsLenOk = BinaryUtils.readU16BE(header, 6) == argsBytes.size
        val compSizeOk = BinaryUtils.readU32BE(header, 8) == prepared.compressedSize.toLong()
        val uncompSizeOk = BinaryUtils.readU32BE(header, 12) == rawDol.size.toLong()

        val inflater = Inflater()
        val decompressed = ByteArrayOutputStream()
        try {
            inflater.setInput(prepared.payloadBytes)
            val buf = ByteArray(1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    decompressed.write(buf, 0, n)
                }
            }
        } finally {
            inflater.end()
        }
        val roundTripOk = decompressed.toByteArray().contentEquals(rawDol)

        if (magicOk && versionOk && argsLenOk && compSizeOk && uncompSizeOk && roundTripOk) {
            SelfTestStatus.PASS to "HAXX v0.5 OK • ${rawDol.size} B → ${prepared.compressedSize} B Zlib → exakt entpackt"
        } else {
            SelfTestStatus.FAIL to "magic=$magicOk, ver=$versionOk, args=$argsLenOk, c=$compSizeOk, u=$uncompSizeOk, zlib=$roundTripOk"
        }
    }

    private suspend fun testWiiloadTcpConnection(settings: AppSettings): SelfTestResult {
        if (settings.wiiIpAddress.isBlank()) {
            return SelfTestResult(
                id = "wiiload_tcp",
                category = SelfTestCategory.WIILOAD,
                title = "Wii TCP-Verbindungstest (Port ${settings.wiiPort})",
                status = SelfTestStatus.WARN,
                durationMs = 0L,
                detail = "Keine Wii-IP konfiguriert"
            )
        }
        val start = nowMs()
        return when (val res = WiiloadClient.testConnection(settings.wiiIpAddress, settings.wiiPort, timeoutMs = 2_500)) {
            is WiiloadTestResult.Connected -> SelfTestResult(
                id = "wiiload_tcp",
                category = SelfTestCategory.WIILOAD,
                title = "Wii TCP-Verbindungstest (${res.host}:${res.port})",
                status = SelfTestStatus.PASS,
                durationMs = nowMs() - start,
                detail = "Verbunden • Latenz ${res.latencyMs} ms"
            )
            is WiiloadTestResult.Failed -> SelfTestResult(
                id = "wiiload_tcp",
                category = SelfTestCategory.WIILOAD,
                title = "Wii TCP-Verbindungstest (${settings.wiiIpAddress}:${settings.wiiPort})",
                status = SelfTestStatus.WARN,
                durationMs = nowMs() - start,
                detail = "${res.kind.name}: ${res.detail}"
            )
        }
    }

    // --- 5. Storage, SAF & I/O Speed ---

    internal fun testCacheDirIoThroughput(cacheDir: File): SelfTestResult = timed(
        id = "storage_cache_io",
        category = SelfTestCategory.STORAGE,
        title = "Cache-I/O Durchsatz (2 MiB)"
    ) {
        val probeFile = File(cacheDir, "wmm_selftest_bench.tmp")
        val data = ByteArray(64 * 1024) { i -> (i and 0xFF).toByte() }
        val iterations = BENCHMARK_BYTES / data.size
        try {
            val wStart = nowMs()
            FileOutputStream(probeFile).use { fos ->
                repeat(iterations) { fos.write(data) }
                fos.flush()
            }
            val wMs = (nowMs() - wStart).coerceAtLeast(1L)

            val rStart = nowMs()
            var readTotal = 0L
            val readBuf = ByteArray(64 * 1024)
            FileInputStream(probeFile).use { fis ->
                while (true) {
                    val n = fis.read(readBuf)
                    if (n <= 0) break
                    readTotal += n
                }
            }
            val rMs = (nowMs() - rStart).coerceAtLeast(1L)

            val mb = BENCHMARK_BYTES.toDouble() / (1024.0 * 1024.0)
            val wSpeed = mb / (wMs / 1000.0)
            val rSpeed = mb / (rMs / 1000.0)
            if (readTotal == BENCHMARK_BYTES.toLong()) {
                SelfTestStatus.PASS to String.format(
                    Locale.US,
                    "Schreiben: %.1f MB/s • Lesen: %.1f MB/s",
                    wSpeed,
                    rSpeed
                )
            } else {
                SelfTestStatus.FAIL to "Gelesen $readTotal / $BENCHMARK_BYTES B"
            }
        } finally {
            probeFile.delete()
        }
    }

    private fun testSafTargetDriveProbe(context: Context, targetDriveUri: String?): SelfTestResult = timed(
        id = "storage_saf_probe",
        category = SelfTestCategory.STORAGE,
        title = "USB/SD SAF Schreib-/Lesetest"
    ) {
        if (targetDriveUri.isNullOrBlank()) {
            return@timed SelfTestStatus.WARN to "Kein USB/SD-Laufwerk gewählt"
        }
        val treeUri = Uri.parse(targetDriveUri)
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@timed SelfTestStatus.FAIL to "SAF-Baum nicht lesbar ($targetDriveUri)"
        if (!root.canWrite()) {
            return@timed SelfTestStatus.FAIL to "Keine Schreibberechtigung für gewähltes Laufwerk"
        }

        // Remove stale file if a previous interrupted test left one
        root.findFile(SAF_PROBE_FILE_NAME)?.delete()
        val payload = "WMM_SAF_PROBE_${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
        var createdDoc: DocumentFile? = null
        try {
            createdDoc = root.createFile("application/octet-stream", SAF_PROBE_FILE_NAME)
                ?: return@timed SelfTestStatus.FAIL to "Konnte $SAF_PROBE_FILE_NAME nicht anlegen"
            context.contentResolver.openOutputStream(createdDoc.uri, "wt")?.use { out ->
                out.write(payload)
                out.flush()
            } ?: return@timed SelfTestStatus.FAIL to "OutputStream null"

            val readBack = context.contentResolver.openInputStream(createdDoc.uri)?.use { ins ->
                ins.readBytes()
            } ?: return@timed SelfTestStatus.FAIL to "InputStream null"

            val deleted = createdDoc.delete()
            createdDoc = null
            if (readBack.contentEquals(payload) && deleted) {
                SelfTestStatus.PASS to "Schreiben, Lesen & Löschen von $SAF_PROBE_FILE_NAME OK"
            } else {
                SelfTestStatus.FAIL to "equal=${readBack.contentEquals(payload)}, deleted=$deleted"
            }
        } finally {
            runCatching { createdDoc?.delete() }
        }
    }
}
