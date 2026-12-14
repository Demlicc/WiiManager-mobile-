package com.example.io

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.example.model.DiscFormat
import com.example.model.DiscPart
import java.io.IOException

data class SplitMergeResult(
    val outputParts: List<SplitOutputWriter.WrittenPart>,
    val totalInputBytes: Long,
    val totalOutputBytes: Long
)

object SplitMergeEngine {

    /**
     * Copies or splits any source backup (single or already split) into targetDir using exact maxSplitBytes.
     */
    suspend fun splitOrCopy(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        format: DiscFormat,
        maxSplitBytes: Long,
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
        progressListener: TransferProgressListener? = null
    ): SplitMergeResult {
        if (sourceParts.isEmpty()) throw IOException("No source files provided")
        val totalBytes = sourceParts.sumOf { it.sizeBytes }
        val namingStyle = if (format == DiscFormat.WBFS) SplitNamingStyle.WBFS else SplitNamingStyle.DOT_INDEX
        val ext = format.extension.ifBlank { "iso" }
        val effectiveMaxSplitBytes = if (format == DiscFormat.WBFS) {
            WbfsCodec.alignWbfsSplitBytes(maxSplitBytes)
        } else {
            maxSplitBytes
        }

        val effectiveBufferBytes = ioBufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = ext,
            namingStyle = namingStyle,
            maxPartBytes = effectiveMaxSplitBytes,
            bufferSizeBytes = effectiveBufferBytes
        )

        try {
            copyPartsWithProgress(
                context = context,
                sourceParts = sourceParts,
                output = writer,
                bufferSizeBytes = effectiveBufferBytes,
                totalBytes = totalBytes,
                progressListener = progressListener
            )
            writer.close()
            val parts = writer.snapshotParts()
            if (writer.totalBytesWritten != totalBytes) {
                throw IOException(
                    "Byte count mismatch after copy/split: expected $totalBytes B, wrote ${writer.totalBytesWritten} B"
                )
            }
            return SplitMergeResult(
                outputParts = parts,
                totalInputBytes = totalBytes,
                totalOutputBytes = writer.totalBytesWritten
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Losslessly merges split parts (.wbfs+.wbf1+... or .iso.0+.iso.1+...) into one contiguous file
     * and verifies exact byte-count equality.
     */
    suspend fun mergeParts(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        mergedBaseName: String,
        extension: String,
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
        progressListener: TransferProgressListener? = null
    ): SplitMergeResult {
        if (sourceParts.size < 2) {
            throw IOException("Merge requires at least 2 split parts (found ${sourceParts.size})")
        }
        val sorted = sourceParts.sortedBy { it.partIndex }
        for (i in sorted.indices) {
            if (sorted[i].partIndex != i) {
                throw IOException("Missing split part index $i before merging")
            }
        }
        val totalBytes = sorted.sumOf { it.sizeBytes }
        val effectiveBufferBytes = ioBufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = mergedBaseName,
            extension = extension.ifBlank { "iso" },
            namingStyle = SplitNamingStyle.DOT_INDEX,
            maxPartBytes = Long.MAX_VALUE,
            bufferSizeBytes = effectiveBufferBytes
        )

        try {
            copyPartsWithProgress(
                context = context,
                sourceParts = sorted,
                output = writer,
                bufferSizeBytes = effectiveBufferBytes,
                totalBytes = totalBytes,
                progressListener = progressListener
            )
            writer.close()
            if (writer.totalBytesWritten != totalBytes) {
                throw IOException(
                    "Merged size mismatch: expected $totalBytes B, got ${writer.totalBytesWritten} B"
                )
            }
            return SplitMergeResult(
                outputParts = writer.snapshotParts(),
                totalInputBytes = totalBytes,
                totalOutputBytes = writer.totalBytesWritten
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }
}
