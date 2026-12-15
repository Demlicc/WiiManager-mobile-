package com.example.io

import android.content.Context
import android.net.Uri
import com.example.model.DiscFormat
import com.example.model.DiscVerificationReport
import com.example.model.GameBackup
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

object DiscVerifier {

    suspend fun verifyBackup(
        context: Context,
        backup: GameBackup,
        computeFullHashes: Boolean,
        ioBufferSizeBytes: Int = 524_288,
        progressListener: TransferProgressListener? = null
    ): DiscVerificationReport {
        val diagnostics = mutableListOf<String>()

        // 1. Check split part completeness & non-zero sizes
        var splitComplete = true
        val sortedParts = backup.parts.sortedBy { it.partIndex }
        for (i in sortedParts.indices) {
            if (backup.format != DiscFormat.CUE_BIN && sortedParts[i].partIndex != i) {
                splitComplete = false
                diagnostics.add("Missing split part #$i")
            }
            if (sortedParts[i].sizeBytes <= 0L) {
                splitComplete = false
                diagnostics.add("Empty split part: ${sortedParts[i].fileName}")
            }
        }

        // 2. Re-parse primary header & structural bounds
        val binCompanion = sortedParts.firstOrNull { it.fileName.endsWith(".bin", ignoreCase = true) }
        val parsed = DiscHeaderParser.parseFromUri(
            context = context,
            uri = Uri.parse(backup.primaryUriString),
            fileName = backup.primaryFileName,
            totalSizeBytes = backup.totalSizeBytes,
            relativeFolder = backup.relativeFolderLabel,
            companionBinUri = binCompanion?.let { Uri.parse(it.uriString) }
        )
        diagnostics.addAll(parsed.issues)

        var structureValid = parsed.headerValid && parsed.issues.isEmpty()
        if (backup.format == DiscFormat.ISO && parsed.headerValid && parsed.system.isNintendoDisc) {
            val expectedMin = if (backup.totalSizeBytes > BinaryUtils.WII_SL_SIZE) {
                BinaryUtils.WII_DL_SIZE
            } else {
                when (parsed.system) {
                    com.example.model.ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
                    com.example.model.ConsoleSystem.WII -> BinaryUtils.WII_SL_SIZE
                    else -> backup.totalSizeBytes
                }
            }
            if (backup.totalSizeBytes != expectedMin) {
                diagnostics.add(
                    "ISO size is ${BinaryUtils.formatByteSize(backup.totalSizeBytes)} " +
                        "(standard 1:1 disc is ${BinaryUtils.formatByteSize(expectedMin)}; may be scrubbed/trimmed)"
                )
            }
        }

        if (!computeFullHashes) {
            return DiscVerificationReport(
                isValid = parsed.headerValid && splitComplete && structureValid,
                headerValid = parsed.headerValid,
                splitSetComplete = splitComplete,
                structureValid = structureValid,
                crc32Hex = null,
                sha1Hex = null,
                bytesVerified = minOf(backup.totalSizeBytes, 65_536L),
                diagnostics = diagnostics.ifEmpty { listOf("Header & container structure passed") }
            )
        }

        // 3. Full streaming CRC32 + SHA-1 pass across all split parts
        val crc32 = CRC32()
        val sha1 = MessageDigest.getInstance("SHA-1")
        val buffer = ByteArray(ioBufferSizeBytes.coerceIn(65_536, 1_048_576))
        val totalBytes = backup.totalSizeBytes
        val reporter = ThrottledProgressReporter(totalBytes, progressListener)
        var verifiedBytes = 0L

        SplitInputStream(context, sortedParts).use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read <= 0) break
                crc32.update(buffer, 0, read)
                sha1.update(buffer, 0, read)
                verifiedBytes += read.toLong()
                reporter.update(verifiedBytes, stream.currentFileName)
            }
        }
        reporter.update(verifiedBytes, backup.primaryFileName, force = true)

        if (verifiedBytes != totalBytes) {
            structureValid = false
            diagnostics.add("Stream read mismatch: expected $totalBytes B, read $verifiedBytes B")
        }

        val crcHex = String.format(Locale.US, "%08X", crc32.value)
        val shaHex = sha1.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
        if (diagnostics.isEmpty()) {
            diagnostics.add("Full stream verified ($verifiedBytes B) • CRC32 $crcHex")
        }

        return DiscVerificationReport(
            isValid = parsed.headerValid && splitComplete && structureValid,
            headerValid = parsed.headerValid,
            splitSetComplete = splitComplete,
            structureValid = structureValid,
            crc32Hex = crcHex,
            sha1Hex = shaHex,
            bytesVerified = verifiedBytes,
            diagnostics = diagnostics
        )
    }
}
