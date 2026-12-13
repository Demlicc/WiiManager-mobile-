package com.example.tools

import android.content.Context
import android.net.Uri
import com.example.io.BinaryUtils
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.GameBackup
import com.example.model.Qm1Naming
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Encapsulates Selection, Target Layout, Duplicate Detection, and Batch Transfer/Reporting tools
 * under the modular Tools toolkit.
 */
object SelectionTransferToolkit {

    fun buildQm1TargetPathPreview(
        backup: GameBackup,
        targetDriveName: String,
        convertWiiIsoToWbfs: Boolean,
        customFolderName: String? = null,
        customFileBaseName: String? = null
    ): String {
        val folder = Qm1Naming.sanitizeName(customFolderName ?: "")
            .ifBlank { Qm1Naming.formatGameFolderName(backup.displayTitle, backup.gameId) }
        val fileBase = Qm1Naming.sanitizeName(customFileBaseName ?: "")
            .ifBlank { Qm1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle) }

        val cleanRoot = targetDriveName.trim().trimEnd('/')
        return if (backup.system == ConsoleSystem.GAMECUBE) {
            val gcName = if (!customFileBaseName.isNullOrBlank()) {
                fileBase
            } else if (backup.discNumber == 0) {
                "game"
            } else {
                "disc${backup.discNumber + 1}"
            }
            val ext = if (backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA) {
                "iso"
            } else {
                backup.format.extension.ifBlank { "iso" }
            }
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

    fun summarizeStandardDefaults(settings: AppSettings): String {
        val drive = settings.targetDriveName ?: "Zielordner wählen"
        val split = settings.defaultSplitPreset.label.substringBefore(" (")
        val sectorMiB = 1 shl (settings.wbfsSectorShift - 20)
        val scrubDesc = buildList {
            if (settings.defaultConvertWiiIsoToWbfs) add("Wii ISO → WBFS")
            if (settings.scrubEmptyBlocksOnWbfs) add("Leersektoren scrubben")
            if (settings.scrubUpdatePartitions) add("Update-Partition entfernen")
        }.joinToString(", ").ifBlank { "Direktkopie" }
        return "Ziel: $drive • $scrubDesc • Split: $split • ${sectorMiB} MiB Blöcke"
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
                appendLine("=== TinyWii Manager Game Library (${sorted.size} Backup(s)) ===")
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
