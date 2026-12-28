package com.example.tools

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.io.SafTreeHelper
import com.example.model.CheatEntry
import com.example.model.GameCheatSet
import com.example.model.Mq1Naming
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

object CheatCodeManager {

    private val GCT_HEADER = byteArrayOf(
        0x00, 0xD0.toByte(), 0xC0.toByte(), 0xDE.toByte(),
        0x00, 0xD0.toByte(), 0xC0.toByte(), 0xDE.toByte()
    )
    private val GCT_FOOTER = byteArrayOf(
        0xF0.toByte(), 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00
    )

    private val GECKO_LINE_REGEX = Regex("^([0-9A-Fa-f]{8})\\s+([0-9A-Fa-f]{8})$")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isValidGeckoCodeLine(line: String): Boolean {
        return GECKO_LINE_REGEX.matches(line.trim())
    }

    fun normalizeCodeLines(rawText: String): List<String> {
        return rawText.lines()
            .map { it.trim() }
            .mapNotNull { line ->
                val match = GECKO_LINE_REGEX.matchEntire(line) ?: return@mapNotNull null
                "${match.groupValues[1].uppercase(Locale.US)} ${match.groupValues[2].uppercase(Locale.US)}"
            }
    }

    /**
     * Validates multiline Gecko code input and returns (validFormattedLines, invalidRawLines).
     */
    fun validateHexInput(rawText: String): Pair<List<String>, List<String>> {
        val valid = mutableListOf<String>()
        val invalid = mutableListOf<String>()
        rawText.lines().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            val match = GECKO_LINE_REGEX.matchEntire(trimmed)
            if (match != null) {
                valid.add("${match.groupValues[1].uppercase(Locale.US)} ${match.groupValues[2].uppercase(Locale.US)}")
            } else {
                invalid.add(trimmed)
            }
        }
        return valid to invalid
    }

    /**
     * Parses standard Gecko `.txt` cheat format (`GAMEID\nGame Title\n\nCheat Name\nXXXXXXXX YYYYYYYY\n`).
     */
    fun parseGeckoTxt(
        rawText: String,
        fallbackGameId: String,
        fallbackTitle: String
    ): GameCheatSet {
        val lines = rawText.replace("\r\n", "\n").lines()
        var idx = 0
        while (idx < lines.size && lines[idx].isBlank()) idx++

        var parsedId = fallbackGameId.trim().uppercase(Locale.US)
        var parsedTitle = fallbackTitle.ifBlank { parsedId }

        if (idx < lines.size) {
            val first = lines[idx].trim()
            if (first.length in 4..6 && first.all { it.isLetterOrDigit() }) {
                parsedId = first.uppercase(Locale.US)
                idx++
                if (idx < lines.size && lines[idx].isNotBlank() && !isValidGeckoCodeLine(lines[idx])) {
                    parsedTitle = lines[idx].trim()
                    idx++
                }
            }
        }

        val entries = mutableListOf<CheatEntry>()
        var currentName: String? = null
        val currentCodes = mutableListOf<String>()
        val currentNotes = mutableListOf<String>()

        fun flushEntry() {
            val name = currentName?.trim()
            if (!name.isNullOrBlank() && currentCodes.isNotEmpty()) {
                entries.add(
                    CheatEntry(
                        id = UUID.randomUUID().toString().take(8),
                        name = name,
                        codeLines = currentCodes.toList(),
                        note = currentNotes.joinToString("\n").trim(),
                        enabled = false
                    )
                )
            }
            currentName = null
            currentCodes.clear()
            currentNotes.clear()
        }

        while (idx < lines.size) {
            val rawLine = lines[idx].trim()
            idx++
            if (rawLine.isEmpty()) {
                if (currentCodes.isNotEmpty()) flushEntry()
                continue
            }
            val codeMatch = GECKO_LINE_REGEX.matchEntire(rawLine)
            if (codeMatch != null) {
                val formatted = "${codeMatch.groupValues[1].uppercase(Locale.US)} ${codeMatch.groupValues[2].uppercase(Locale.US)}"
                if (currentName == null) currentName = "Gecko Code #${entries.size + 1}"
                currentCodes.add(formatted)
            } else if (rawLine.startsWith("*") || rawLine.startsWith("#") || rawLine.startsWith("//")) {
                if (currentName != null) currentNotes.add(rawLine.trimStart('*', '#', '/').trim())
            } else {
                if (currentCodes.isNotEmpty()) flushEntry()
                currentName = rawLine
            }
        }
        flushEntry()

        return GameCheatSet(
            gameId = parsedId,
            gameTitle = parsedTitle,
            entries = entries
        )
    }

    fun serializeToGeckoTxt(cheatSet: GameCheatSet): String = buildString {
        appendLine(cheatSet.gameId.uppercase(Locale.US))
        appendLine(cheatSet.gameTitle.ifBlank { cheatSet.gameId })
        appendLine()
        cheatSet.entries.forEach { entry ->
            appendLine(entry.name)
            entry.codeLines.forEach { appendLine(it) }
            if (entry.note.isNotBlank()) {
                entry.note.lines().forEach { noteLine ->
                    appendLine("* $noteLine")
                }
            }
            appendLine()
        }
    }

    /**
     * Compiles all enabled Gecko cheat entries into an official Ocarina `.gct` binary payload:
     * `00D0C0DE 00D0C0DE` + 8-byte code pairs + `F0000000 00000000`.
     */
    fun compileToGctBytes(entries: List<CheatEntry>): ByteArray {
        val enabled = entries.filter { it.enabled && it.codeLines.isNotEmpty() }
        if (enabled.isEmpty()) {
            throw IOException("Mindestens ein Cheat-Code muss aktiviert sein, um eine .gct-Datei zu erzeugen.")
        }

        val baos = ByteArrayOutputStream(16 + enabled.sumOf { it.codeLines.size * 8 })
        baos.write(GCT_HEADER)
        var wordPairs = 0
        for (entry in enabled) {
            for (line in entry.codeLines) {
                val match = GECKO_LINE_REGEX.matchEntire(line.trim())
                    ?: throw IOException("Ungültige Gecko-Hex-Zeile in '${entry.name}': $line")
                writeHexWord(baos, match.groupValues[1])
                writeHexWord(baos, match.groupValues[2])
                wordPairs++
            }
        }
        if (wordPairs == 0) {
            throw IOException("Keine gültigen 64-Bit-Gecko-Codezeilen aktiviert.")
        }
        baos.write(GCT_FOOTER)
        return baos.toByteArray()
    }

    /**
     * Decompiles an existing Ocarina `.gct` binary file back into editable CheatEntry lines.
     */
    fun decompileGctBytes(bytes: ByteArray): List<CheatEntry> {
        if (bytes.size < 16 || bytes.size % 8 != 0) {
            throw IOException("Ungültige .gct-Dateigröße (${bytes.size} Bytes)")
        }
        for (i in 0 until 8) {
            if (bytes[i] != GCT_HEADER[i]) {
                throw IOException("Ungültiger Ocarina-.gct-Header (erwartet 00D0C0DE 00D0C0DE)")
            }
        }

        val lines = mutableListOf<String>()
        var offset = 8
        while (offset + 8 <= bytes.size) {
            val isFooter = (0 until 8).all { bytes[offset + it] == GCT_FOOTER[it] }
            if (isFooter) break
            val left = (0 until 4).joinToString("") { String.format(Locale.US, "%02X", bytes[offset + it]) }
            val right = (4 until 8).joinToString("") { String.format(Locale.US, "%02X", bytes[offset + it]) }
            lines.add("$left $right")
            offset += 8
        }
        if (lines.isEmpty()) return emptyList()
        return listOf(
            CheatEntry(
                id = UUID.randomUUID().toString().take(8),
                name = "Imported .gct Codes (${lines.size} lines)",
                codeLines = lines,
                note = "Imported from binary Ocarina .gct",
                enabled = true
            )
        )
    }

    private fun writeHexWord(out: ByteArrayOutputStream, hex8: String) {
        for (i in 0 until 8 step 2) {
            val b = hex8.substring(i, i + 2).toInt(16)
            out.write(b)
        }
    }

    // --- Local Persistence (`filesDir/cheats/<GAMEID>.json`) ---

    private fun getCheatsDir(context: Context): File {
        val dir = File(context.filesDir, "cheats")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun loadSavedCheatSet(context: Context, gameId: String, fallbackTitle: String): GameCheatSet {
        val cleanId = gameId.trim().uppercase(Locale.US)
        val file = File(getCheatsDir(context), "$cleanId.json")
        if (!file.exists()) {
            return GameCheatSet(gameId = cleanId, gameTitle = fallbackTitle.ifBlank { cleanId })
        }
        return runCatching {
            val obj = JSONObject(file.readText())
            val arr = obj.optJSONArray("entries") ?: JSONArray()
            val list = ArrayList<CheatEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val codeArr = item.optJSONArray("codeLines") ?: JSONArray()
                val codes = (0 until codeArr.length()).mapNotNull { codeArr.optString(it).takeIf { s -> s.isNotBlank() } }
                list.add(
                    CheatEntry(
                        id = item.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
                        name = item.optString("name", "Cheat"),
                        codeLines = codes,
                        note = item.optString("note", ""),
                        enabled = item.optBoolean("enabled", false)
                    )
                )
            }
            GameCheatSet(
                gameId = obj.optString("gameId", cleanId),
                gameTitle = obj.optString("gameTitle", fallbackTitle.ifBlank { cleanId }),
                entries = list,
                masterEnabled = obj.optBoolean("masterEnabled", true),
                updatedAtMillis = obj.optLong("updatedAtMillis", file.lastModified())
            )
        }.getOrElse {
            GameCheatSet(gameId = cleanId, gameTitle = fallbackTitle.ifBlank { cleanId })
        }
    }

    fun saveCheatSetLocally(context: Context, cheatSet: GameCheatSet) {
        val cleanId = cheatSet.gameId.trim().uppercase(Locale.US)
        val obj = JSONObject().apply {
            put("gameId", cleanId)
            put("gameTitle", cheatSet.gameTitle)
            put("masterEnabled", cheatSet.masterEnabled)
            put("updatedAtMillis", System.currentTimeMillis())
            put(
                "entries",
                JSONArray().apply {
                    cheatSet.entries.forEach { entry ->
                        put(
                            JSONObject().apply {
                                put("id", entry.id)
                                put("name", entry.name)
                                put("note", entry.note)
                                put("enabled", entry.enabled)
                                put("codeLines", JSONArray(entry.codeLines))
                            }
                        )
                    }
                }
            )
        }
        val target = File(getCheatsDir(context), "$cleanId.json")
        val tmp = File(getCheatsDir(context), "$cleanId.json.tmp")
        tmp.writeText(obj.toString())
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun listSavedCheatGameIds(context: Context): List<GameCheatSet> {
        val files = getCheatsDir(context).listFiles { f -> f.isFile && f.extension == "json" }
            ?: return emptyList()
        return files.mapNotNull { file ->
            val gid = file.nameWithoutExtension
            loadSavedCheatSet(context, gid, gid).takeIf { it.entries.isNotEmpty() }
        }.sortedBy { it.gameTitle.lowercase(Locale.US) }
    }

    /**
     * Exports compiled `<GAMEID>.gct` to `<TargetDrive>/codes/<GAMEID>.gct` and
     * `<GAMEID>.txt` to `<TargetDrive>/txtcodes/<GAMEID>.txt`.
     */
    suspend fun exportCheatsToTargetDrive(
        context: Context,
        targetRootUri: Uri,
        cheatSet: GameCheatSet
    ): Pair<String, Int> = withContext(Dispatchers.IO) {
        val cleanId = Mq1Naming.sanitizeName(cheatSet.gameId.uppercase(Locale.US)).ifBlank {
            throw IOException("Ungültige Game ID für Cheat-Export")
        }
        val gctBytes = compileToGctBytes(cheatSet.entries)
        val txtBytes = serializeToGeckoTxt(cheatSet).toByteArray(Charsets.UTF_8)

        val codesDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, listOf("codes"))
        val txtDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, listOf("txtcodes"))

        val gctDoc = SafTreeHelper.createOrReplaceFile(context, codesDir, "$cleanId.gct")
        try {
            context.contentResolver.openFileDescriptor(gctDoc.uri, "w")?.use { pfd ->
                BufferedOutputStream(FileOutputStream(pfd.fileDescriptor)).use { out ->
                    out.write(gctBytes)
                    out.flush()
                }
            } ?: throw IOException("Konnte $cleanId.gct nicht schreiben")
        } catch (t: Throwable) {
            SafTreeHelper.deleteDocumentSafely(context, gctDoc.uri)
            throw t
        }

        val txtDoc = SafTreeHelper.createOrReplaceFile(context, txtDir, "$cleanId.txt", "text/plain")
        runCatching {
            context.contentResolver.openFileDescriptor(txtDoc.uri, "w")?.use { pfd ->
                BufferedOutputStream(FileOutputStream(pfd.fileDescriptor)).use { out ->
                    out.write(txtBytes)
                    out.flush()
                }
            }
        }

        saveCheatSetLocally(context, cheatSet)
        "codes/$cleanId.gct" to cheatSet.enabledCount
    }

    /**
     * Synchronizes a game's cheat state to USB/SD (SAF):
     * - Always updates `/txtcodes/<GAMEID>.txt` when entries exist.
     * - Writes `/codes/<GAMEID>.gct` when `masterEnabled && enabledCount > 0`.
     * - Deletes `/codes/<GAMEID>.gct` when disabled or no individual cheats are checked,
     *   preserving `/txtcodes/<GAMEID>.txt` and local JSON so cheats can be re-enabled in 1 tap.
     */
    suspend fun syncCheatSetToTargetDrive(
        context: Context,
        targetRootUri: Uri,
        cheatSet: GameCheatSet
    ): String = withContext(Dispatchers.IO) {
        val cleanId = Mq1Naming.sanitizeName(cheatSet.gameId.uppercase(Locale.US)).ifBlank {
            throw IOException("Ungültige Game ID für Cheat-Sync")
        }
        val codesDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, listOf("codes"))
        if (cheatSet.entries.isNotEmpty()) {
            val txtDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, listOf("txtcodes"))
            val txtBytes = serializeToGeckoTxt(cheatSet).toByteArray(Charsets.UTF_8)
            val txtDoc = SafTreeHelper.createOrReplaceFile(context, txtDir, "$cleanId.txt", "text/plain")
            runCatching {
                context.contentResolver.openFileDescriptor(txtDoc.uri, "w")?.use { pfd ->
                    BufferedOutputStream(FileOutputStream(pfd.fileDescriptor)).use { out ->
                        out.write(txtBytes)
                        out.flush()
                    }
                }
            }
        }

        if (cheatSet.masterEnabled && cheatSet.enabledCount > 0) {
            val gctBytes = compileToGctBytes(cheatSet.entries)
            val gctDoc = SafTreeHelper.createOrReplaceFile(context, codesDir, "$cleanId.gct")
            try {
                context.contentResolver.openFileDescriptor(gctDoc.uri, "w")?.use { pfd ->
                    BufferedOutputStream(FileOutputStream(pfd.fileDescriptor)).use { out ->
                        out.write(gctBytes)
                        out.flush()
                    }
                } ?: throw IOException("Konnte $cleanId.gct nicht schreiben")
            } catch (t: Throwable) {
                SafTreeHelper.deleteDocumentSafely(context, gctDoc.uri)
                throw t
            }
            "codes/$cleanId.gct"
        } else {
            SafTreeHelper.deleteMatchingFilesCaseInsensitive(context, codesDir, setOf("$cleanId.gct"))
            "deleted:codes/$cleanId.gct"
        }
    }

    /**
     * Permanently removes all cheats for a game: local JSON plus `/codes/<GAMEID>.gct`
     * and `/txtcodes/<GAMEID>.txt` on the target drive (if connected).
     */
    suspend fun deleteAllCheatsForGame(
        context: Context,
        targetRootUri: Uri?,
        gameId: String
    ) = withContext(Dispatchers.IO) {
        val cleanId = gameId.trim().uppercase(Locale.US)
        val localFile = File(getCheatsDir(context), "$cleanId.json")
        if (localFile.exists()) localFile.delete()

        if (targetRootUri != null) {
            val rootDoc = DocumentFile.fromTreeUri(context, targetRootUri)
            if (rootDoc != null && rootDoc.canWrite()) {
                val sanitizedId = Mq1Naming.sanitizeName(cleanId)
                val codesDir = rootDoc.findFile("codes")
                if (codesDir != null && codesDir.isDirectory) {
                    SafTreeHelper.deleteMatchingFilesCaseInsensitive(context, codesDir, setOf("$sanitizedId.gct"))
                }
                val txtDir = rootDoc.findFile("txtcodes")
                if (txtDir != null && txtDir.isDirectory) {
                    SafTreeHelper.deleteMatchingFilesCaseInsensitive(context, txtDir, setOf("$sanitizedId.txt"))
                }
            }
        }
    }

    /**
     * Synchronizes all locally saved cheat sets onto a newly connected/selected USB/SD target drive.
     */
    suspend fun syncAllSavedCheatsToDrive(
        context: Context,
        targetRootUri: Uri
    ): Int = withContext(Dispatchers.IO) {
        val saved = listSavedCheatGameIds(context)
        if (saved.isEmpty()) return@withContext 0
        var syncedActive = 0
        for (set in saved) {
            runCatching {
                syncCheatSetToTargetDrive(context, targetRootUri, set)
                if (set.hasActiveCheats) syncedActive++
            }
        }
        syncedActive
    }

    /**
     * Imports either a Gecko `.txt` cheat file or binary Ocarina `.gct` file from SAF.
     */
    suspend fun importCheatsFromUri(
        context: Context,
        uri: Uri,
        targetGameId: String,
        targetTitle: String
    ): GameCheatSet = withContext(Dispatchers.IO) {
        val doc = DocumentFile.fromSingleUri(context, uri)
        val name = doc?.name ?: uri.lastPathSegment ?: "cheats.txt"
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Konnte Cheat-Datei '$name' nicht lesen")

        val isBinaryGct = name.endsWith(".gct", ignoreCase = true) ||
            (rawBytes.size >= 8 && (0 until 8).all { rawBytes[it] == GCT_HEADER[it] })

        if (isBinaryGct) {
            val entries = decompileGctBytes(rawBytes)
            GameCheatSet(gameId = targetGameId, gameTitle = targetTitle, entries = entries)
        } else {
            parseGeckoTxt(
                rawText = String(rawBytes, Charsets.UTF_8),
                fallbackGameId = targetGameId,
                fallbackTitle = targetTitle
            )
        }
    }

    /**
     * Attempts to fetch community Gecko `.txt` cheat database entries for a Wii/GC Game ID.
     */
    suspend fun fetchOnlineGeckoTxt(gameId: String, title: String): GameCheatSet = withContext(Dispatchers.IO) {
        val cleanId = gameId.trim().uppercase(Locale.US)
        if (cleanId.length < 4) throw IOException("Ungültige Game ID: $cleanId")

        val candidateUrls = listOf(
            "https://codes.rc24.xyz/txt.php?txt=$cleanId",
            "https://raw.githubusercontent.com/wiidatabase/geckocodes/main/$cleanId.txt",
            "https://geckocodes.org/txt.php?txt=$cleanId"
        )

        var lastError: String? = null
        for (url in candidateUrls) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "TinyWiiManager-Android/1.0")
                    .build()
                httpClient.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        lastError = "HTTP ${response.code}"
                        return@use
                    }
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank() || body.contains("<html", ignoreCase = true)) {
                        lastError = "Keine Gecko-Codes für $cleanId hinterlegt"
                        return@use
                    }
                    val parsed = parseGeckoTxt(body, cleanId, title)
                    if (parsed.entries.isNotEmpty()) {
                        return@withContext parsed
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: e::class.java.simpleName
            }
        }
        throw IOException("Keine Online-Cheats für $cleanId gefunden (${lastError ?: "nicht verfügbar"}). Du kannst lokale .txt/.gct-Dateien importieren oder Codes direkt eingeben.")
    }
}
