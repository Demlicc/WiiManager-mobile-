package com.example.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.example.model.StorageSourceType
import java.io.IOException

data class SafFileNode(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isDirectory: Boolean,
    val parentUri: Uri,
    val relativeFolder: String
)

data class SafChildNode(
    val uri: Uri,
    val docId: String,
    val name: String,
    val isDirectory: Boolean
)

object SafTreeHelper {

    fun takePersistablePermission(context: Context, treeUri: Uri): Boolean {
        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
            true
        } catch (_: Exception) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun hasTreeWritePermission(context: Context, treeUri: Uri): Boolean {
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == treeUri }
        }.getOrNull()
        if (persisted != null && !persisted.isWritePermission) {
            return false
        }

        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return false
        if (!rootDoc.exists() || !rootDoc.isDirectory) return false
        if (!rootDoc.canWrite()) return false

        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return true
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val flags = queryDocumentFlags(context, rootDocUri)
        if (flags != null && flags != 0) {
            val canCreate = (flags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
            if (!canCreate) return false
        }

        // Verify the tree URI grant is still live (USB OTG unplug/replug can invalidate stale grants)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val canQueryChildren = try {
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { true } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            true
        }
        return canQueryChildren
    }

    private fun queryDocumentFlags(context: Context, docUri: Uri): Int? {
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else null
            }
        }.getOrNull()
    }

    fun getRootDocumentUri(treeUri: Uri): Uri {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
    }

    fun getTreeDisplayName(context: Context, treeUri: Uri): String {
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        val rawName = doc?.name
        if (!rawName.isNullOrBlank()) return rawName
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        return docId?.substringAfterLast(':')?.ifBlank { docId } ?: treeUri.lastPathSegment ?: "Storage"
    }

    /**
     * Formats a persisted SAF tree URI string into a clean, readable folder path
     * (e.g. "content://.../tree/primary%3ADownload%2FWiiGames" -> "/Download/WiiGames").
     */
    fun formatReadableFolderPath(uriString: String, fallbackDisplayName: String): String {
        val trimmed = uriString.trim()
        if (trimmed.isEmpty()) return fallbackDisplayName
        val decodedDocId = runCatching {
            val parsed = Uri.parse(trimmed)
            runCatching { DocumentsContract.getTreeDocumentId(parsed) }.getOrNull()
                ?: runCatching { DocumentsContract.getDocumentId(parsed) }.getOrNull()
                ?: parsed.lastPathSegment
        }.getOrNull()
            ?: runCatching {
                val afterTree = trimmed.substringAfter("/tree/", "")
                if (afterTree.isNotEmpty()) Uri.decode(afterTree.substringBefore("/document/")) else null
            }.getOrNull()

        if (decodedDocId.isNullOrBlank()) return fallbackDisplayName

        return if (decodedDocId.contains(':')) {
            val volume = decodedDocId.substringBefore(':').trim()
            val relPath = decodedDocId.substringAfter(':').trim().trim('/')
            when {
                volume.equals("primary", ignoreCase = true) || volume.equals("home", ignoreCase = true) -> {
                    if (relPath.isEmpty()) "/" else "/$relPath"
                }
                relPath.isEmpty() -> "$volume:/"
                else -> "$volume:/$relPath"
            }
        } else {
            val clean = decodedDocId.trim('/')
            if (clean.isEmpty()) fallbackDisplayName else "/$clean"
        }
    }

    fun detectStorageSourceType(context: Context, uri: Uri): StorageSourceType {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: uri.path

        if (!docId.isNullOrBlank() && docId.contains(':')) {
            val volumeId = docId.substringBefore(':')
            val storageManager = runCatching {
                context.getSystemService(StorageManager::class.java)
            }.getOrNull()
            val matchedVolume = storageManager?.storageVolumes?.firstOrNull { vol ->
                val uuid = vol.uuid
                (uuid != null && uuid.equals(volumeId, ignoreCase = true)) ||
                    (volumeId.equals("primary", ignoreCase = true) && vol.isPrimary)
            }
            if (matchedVolume != null) {
                return if (matchedVolume.isRemovable || !matchedVolume.isPrimary) {
                    StorageSourceType.USB_SD
                } else {
                    StorageSourceType.INTERNAL
                }
            }
        }
        return classifySourceType(uri.authority, docId)
    }

    internal fun classifySourceType(authority: String?, documentIdOrPath: String?): StorageSourceType {
        val auth = authority?.lowercase().orEmpty()
        val id = documentIdOrPath?.trim().orEmpty()

        if (auth == "com.android.providers.downloads.documents" ||
            auth == "com.android.providers.media.documents"
        ) {
            return StorageSourceType.INTERNAL
        }

        if (auth.contains("mtp") || auth.contains("usb") || auth.contains("otg") || auth.contains("libaums")) {
            return StorageSourceType.USB_SD
        }

        if (id.contains(':')) {
            val volumePrefix = id.substringBefore(':').lowercase()
            return when {
                volumePrefix == "primary" || volumePrefix == "home" -> StorageSourceType.INTERNAL
                else -> StorageSourceType.USB_SD
            }
        }

        val lowerPath = id.lowercase()
        return when {
            lowerPath.startsWith("/storage/emulated") ||
                lowerPath.startsWith("/sdcard") ||
                lowerPath.contains("primary") -> StorageSourceType.INTERNAL
            lowerPath.startsWith("/storage/") || lowerPath.startsWith("/mnt/media_rw") -> StorageSourceType.USB_SD
            else -> StorageSourceType.INTERNAL
        }
    }

    /**
     * Resolves a SAF document's byte size reliably even when DocumentFile.length() or COLUMN_SIZE
     * returns 0. Falls back to ContentResolver.query(OpenableColumns.SIZE) and then statSize.
     */
    fun resolveDocumentSizeBytes(
        context: Context,
        uri: Uri,
        knownLength: Long = 0L
    ): Long {
        if (knownLength > 0L) return knownLength
        val queriedSize = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use 0L
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
            } ?: 0L
        }.getOrDefault(0L)
        if (queriedSize > 0L) return queriedSize
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                if (pfd.statSize > 0L) pfd.statSize else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }

    fun scanTreeRecursively(
        context: Context,
        rootTreeUri: Uri,
        onProgressFolder: ((String) -> Unit)? = null
    ): List<SafFileNode> {
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(rootTreeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, rootDocId)
        val results = ArrayList<SafFileNode>(256)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        data class DirQueueItem(val docId: String, val docUri: Uri, val relPath: String)

        val queue = ArrayDeque<DirQueueItem>()
        queue.add(DirQueueItem(rootDocId, rootDocUri, ""))

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            onProgressFolder?.invoke(current.relPath.ifEmpty { "/" })

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                rootTreeUri,
                current.docId
            )

            try {
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idxId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val idxName = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val idxMime = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val idxSize = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val idxMod = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (cursor.moveToNext()) {
                        val childId = if (idxId >= 0) cursor.getString(idxId) else continue
                        val name = if (idxName >= 0) cursor.getString(idxName) ?: "" else ""
                        if (name.startsWith("._") || name == ".Trash" || name == "System Volume Information") {
                            continue
                        }
                        val mime = if (idxMime >= 0) cursor.getString(idxMime) ?: "" else ""
                        val size = if (idxSize >= 0 && !cursor.isNull(idxSize)) cursor.getLong(idxSize) else 0L
                        val mod = if (idxMod >= 0 && !cursor.isNull(idxMod)) cursor.getLong(idxMod) else 0L
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, childId)
                        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR

                        if (isDir) {
                            val nextRel = if (current.relPath.isEmpty()) name else "${current.relPath}/$name"
                            queue.add(DirQueueItem(childId, childUri, nextRel))
                        } else {
                            val resolvedSize = if (size > 0L) size else resolveDocumentSizeBytes(context, childUri, size)
                            results.add(
                                SafFileNode(
                                    uri = childUri,
                                    name = name,
                                    mimeType = mime,
                                    sizeBytes = resolvedSize,
                                    lastModifiedMillis = mod,
                                    isDirectory = false,
                                    parentUri = current.docUri,
                                    relativeFolder = current.relPath
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                // Skip unreadable/restricted system subdirectories gracefully
            }
        }
        return results
    }

    internal fun sanitizeDirectorySegment(rawSegment: String): String {
        val trimmed = rawSegment.trim().trimEnd('.').trim()
        return trimmed.ifBlank { rawSegment.trim() }
    }

    internal fun buildCandidateChildDocumentIds(parentDocId: String, segment: String): List<String> {
        if (parentDocId.isBlank() || !parentDocId.contains(':') || segment.isBlank()) {
            return emptyList()
        }
        val prefix = if (parentDocId.endsWith(":")) parentDocId else "$parentDocId/"
        val titleCase = segment.lowercase().replaceFirstChar { it.uppercaseChar() }
        return listOf(segment, segment.lowercase(), segment.uppercase(), titleCase)
            .distinct()
            .map { prefix + it }
    }

    internal fun extractLastPathSegmentFromDocId(docId: String?): String {
        val cleaned = docId?.trim()?.trimEnd('/') ?: return ""
        if (cleaned.isEmpty() || cleaned.endsWith(":")) return ""
        val afterColon = cleaned.substringAfter(':', cleaned)
        return afterColon.substringAfterLast('/').trim()
    }

    internal fun resolveGameBaseSubdir(
        treeDocId: String?,
        targetRootName: String,
        isGameCube: Boolean
    ): List<String> {
        val expected = if (isGameCube) "games" else "wbfs"
        val cleanRootName = targetRootName.trim().trimEnd('/')
            .substringAfterLast('/')
            .substringAfterLast(':')
            .trim()
        val lastDocSegment = extractLastPathSegmentFromDocId(treeDocId)
        return if (
            cleanRootName.equals(expected, ignoreCase = true) ||
            lastDocSegment.equals(expected, ignoreCase = true)
        ) {
            emptyList()
        } else {
            listOf(expected)
        }
    }

    private fun probeExistingChildDirectory(
        context: Context,
        rootTreeUri: Uri,
        parentDocId: String,
        segment: String
    ): SafChildNode? {
        val candidates = buildCandidateChildDocumentIds(parentDocId, segment)
        if (candidates.isEmpty()) return null
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        for (candId in candidates) {
            val candUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, candId)
            val found = runCatching {
                context.contentResolver.query(candUri, projection, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val idxId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val idxName = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val idxMime = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val docId = if (idxId >= 0) cursor.getString(idxId) ?: candId else candId
                    val name = if (idxName >= 0) cursor.getString(idxName) ?: segment else segment
                    val mime = if (idxMime >= 0) cursor.getString(idxMime) ?: "" else ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        SafChildNode(
                            uri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, docId),
                            docId = docId,
                            name = name,
                            isDirectory = true
                        )
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun findExistingDirectoryCaseInsensitive(
        context: Context,
        rootTreeUri: Uri,
        parentDocUri: Uri,
        parentDocId: String,
        segment: String
    ): SafChildNode? {
        val children = queryDirectChildrenEntries(context, rootTreeUri, parentDocUri)
        val matched = children[segment.lowercase()]
        if (matched != null) {
            if (!matched.isDirectory) {
                throw IOException("Pfadkonflikt: '${matched.name}' existiert bereits als Datei")
            }
            return matched
        }

        val probed = probeExistingChildDirectory(context, rootTreeUri, parentDocId, segment)
        if (probed != null) return probed

        // Fallback via DocumentFile.listFiles() for non-standard document providers
        val parentDoc = DocumentFile.fromTreeUri(context, parentDocUri)
        val fallbackDoc = runCatching {
            parentDoc?.listFiles()?.firstOrNull { child ->
                child.name?.equals(segment, ignoreCase = true) == true
            }
        }.getOrNull()
        if (fallbackDoc != null) {
            if (!fallbackDoc.isDirectory) {
                throw IOException("Pfadkonflikt: '${fallbackDoc.name ?: segment}' existiert bereits als Datei")
            }
            val foundId = runCatching { DocumentsContract.getDocumentId(fallbackDoc.uri) }.getOrNull()
                ?: "$parentDocId/$segment"
            val normalizedUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, foundId)
            return SafChildNode(
                uri = normalizedUri,
                docId = foundId,
                name = fallbackDoc.name ?: segment,
                isDirectory = true
            )
        }
        return null
    }

    fun getOrCreateSubdirectory(
        context: Context,
        rootTreeUri: Uri,
        segments: List<String>
    ): DocumentFile {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(rootTreeUri) }.getOrNull()
        if (rootDocId == null) {
            var current = DocumentFile.fromTreeUri(context, rootTreeUri)
                ?: throw IOException("Kein Zugriff auf Ziel-SAF-Ordner: $rootTreeUri")
            for (rawSegment in segments) {
                val segment = sanitizeDirectorySegment(rawSegment)
                if (segment.isBlank()) continue
                val existing = current.listFiles().firstOrNull {
                    it.name?.equals(segment, ignoreCase = true) == true
                } ?: current.findFile(segment)
                current = when {
                    existing != null && existing.isDirectory -> existing
                    existing != null && !existing.isDirectory -> {
                        throw IOException("Pfadkonflikt: '${existing.name ?: segment}' existiert bereits als Datei")
                    }
                    else -> current.createDirectory(segment)
                        ?: throw IOException(
                            "Ordner '$segment' konnte nicht erstellt werden (keine Schreibrechte am Ziel)"
                        )
                }
            }
            return current
        }

        var currentDocId: String = rootDocId
        var currentDocUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, currentDocId)

        for (rawSegment in segments) {
            val segment = sanitizeDirectorySegment(rawSegment)
            if (segment.isBlank()) continue

            // 1. Case-insensitive lookup (handles FAT32/exFAT 'WBFS' vs 'wbfs', 'GAMES' vs 'games')
            val existing = findExistingDirectoryCaseInsensitive(
                context = context,
                rootTreeUri = rootTreeUri,
                parentDocUri = currentDocUri,
                parentDocId = currentDocId,
                segment = segment
            )
            if (existing != null) {
                currentDocId = existing.docId
                currentDocUri = existing.uri
                continue
            }

            // 2. Create directory directly via DocumentsContract (captures exact exception instead of null)
            var createError: Throwable? = null
            var createdUri: Uri? = try {
                DocumentsContract.createDocument(
                    context.contentResolver,
                    currentDocUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segment
                )
            } catch (t: Throwable) {
                createError = t
                null
            }

            // 3. Fallback via TreeDocumentFile.createDirectory()
            if (createdUri == null) {
                createdUri = runCatching {
                    DocumentFile.fromTreeUri(context, currentDocUri)?.createDirectory(segment)?.uri
                }.onFailure { if (createError == null) createError = it }.getOrNull()
            }

            if (createdUri != null) {
                val newDocId = runCatching { DocumentsContract.getDocumentId(createdUri) }.getOrNull()
                if (newDocId != null) {
                    currentDocId = newDocId
                    currentDocUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, newDocId)
                } else {
                    currentDocUri = createdUri
                }
                continue
            }

            // 4. Post-failure recovery: on FAT32/exFAT, createDocument may fail with EEXIST if another
            //    casing or concurrent creation already exists on disk — re-probe before giving up.
            val recovered = findExistingDirectoryCaseInsensitive(
                context = context,
                rootTreeUri = rootTreeUri,
                parentDocUri = currentDocUri,
                parentDocId = currentDocId,
                segment = segment
            )
            if (recovered != null) {
                currentDocId = recovered.docId
                currentDocUri = recovered.uri
                continue
            }

            // 5. Build clear, actionable diagnostic message
            val parentFlags = queryDocumentFlags(context, currentDocUri)
            val canCreateFlag = parentFlags == null || parentFlags == 0 ||
                (parentFlags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
            val parentWritable = runCatching {
                DocumentFile.fromTreeUri(context, currentDocUri)?.canWrite() == true
            }.getOrDefault(false)
            val persistedPerm = runCatching {
                context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == rootTreeUri }
            }.getOrNull()
            val reason = when {
                createError is SecurityException || (persistedPerm != null && !persistedPerm.isWritePermission) ->
                    "Keine SAF-Schreibberechtigung (USB/SD ggf. neu eingesteckt). Bitte Ziel-Laufwerk in den Einstellungen neu auswählen."
                !canCreateFlag || !parentWritable ->
                    "Ziel-Ordner ('$currentDocId') ist schreibgeschützt oder erlaubt keine neuen Unterordner. Bitte den Ordner '$segment' direkt als Ziel auswählen."
                createError != null ->
                    "${createError.message ?: createError::class.java.simpleName}. Bitte Schreibrechte am Ziel-Laufwerk prüfen und Ziel ggf. neu wählen."
                else ->
                    "Speicher-Provider lehnte das Anlegen unter '$currentDocId' ab. Bitte USB/SD-Schreibrechte prüfen oder den Ordner '$segment' direkt als Ziel auswählen."
            }
            throw IOException("Ordner '$segment' konnte nicht erstellt werden: $reason", createError)
        }

        return DocumentFile.fromTreeUri(context, currentDocUri)
            ?: throw IOException("Ziel-Ordner konnte nicht als SAF-DocumentFile geöffnet werden: $currentDocUri")
    }

    fun deleteMatchingFilesCaseInsensitive(
        context: Context,
        directory: DocumentFile,
        targetNames: Set<String>
    ) {
        if (targetNames.isEmpty()) return
        val lowerTargets = targetNames.map { it.lowercase() }.toSet()
        val children = queryDirectChildrenEntries(context, directory.uri, directory.uri)
        if (children.isNotEmpty()) {
            for (key in lowerTargets) {
                val entry = children[key]
                if (entry != null && !entry.isDirectory) {
                    deleteDocumentSafely(context, entry.uri)
                }
            }
            return
        }
        runCatching {
            directory.listFiles().forEach { child ->
                val name = child.name?.lowercase() ?: return@forEach
                if (child.isFile && name in lowerTargets) {
                    deleteDocumentSafely(context, child.uri)
                }
            }
        }
    }

    fun createOrReplaceFile(
        context: Context,
        directory: DocumentFile,
        fileName: String,
        mimeType: String = "application/octet-stream"
    ): DocumentFile {
        // 1. Delete any existing file matching case-insensitively (prevents 'RWSP8P (1).wbfs' on FAT32!)
        val children = queryDirectChildrenEntries(context, directory.uri, directory.uri)
        val existingEntry = children[fileName.lowercase()]
        if (existingEntry != null) {
            if (existingEntry.isDirectory) {
                throw IOException("Pfadkonflikt: '${existingEntry.name}' existiert bereits als Ordner")
            }
            deleteDocumentSafely(context, existingEntry.uri)
        } else {
            runCatching {
                directory.listFiles().firstOrNull { it.name?.equals(fileName, ignoreCase = true) == true }
            }.getOrNull()?.let { existing ->
                if (existing.isDirectory) {
                    throw IOException("Pfadkonflikt: '${existing.name ?: fileName}' existiert bereits als Ordner")
                }
                deleteDocumentSafely(context, existing.uri)
            }
        }

        // 2. Create file directly via DocumentsContract with MIME fallback + DocumentFile fallback
        val resolver = context.contentResolver
        var createError: Throwable? = null
        val createdUri = try {
            DocumentsContract.createDocument(resolver, directory.uri, mimeType, fileName)
        } catch (t: Throwable) {
            createError = t
            null
        } ?: try {
            if (mimeType != "*/*") {
                DocumentsContract.createDocument(resolver, directory.uri, "*/*", fileName)
            } else {
                null
            }
        } catch (t: Throwable) {
            if (createError == null) createError = t
            null
        } ?: runCatching {
            directory.createFile(mimeType, fileName)?.uri
        }.onFailure { if (createError == null) createError = it }.getOrNull()

        if (createdUri == null) {
            val detail = createError?.message ?: "Zielmedium schreibgeschützt oder Berechtigung abgelaufen"
            throw IOException(
                "Ausgabedatei '$fileName' konnte in '${directory.name ?: "Ziel"}' nicht erstellt werden ($detail)",
                createError
            )
        }

        val normalizedUri = runCatching {
            val docId = DocumentsContract.getDocumentId(createdUri)
            DocumentsContract.buildDocumentUriUsingTree(directory.uri, docId)
        }.getOrDefault(createdUri)

        return DocumentFile.fromTreeUri(context, normalizedUri)
            ?: DocumentFile.fromSingleUri(context, createdUri)
            ?: throw IOException("Erstellte Datei '$fileName' konnte nicht geöffnet werden")
    }

    /**
     * Queries direct children via DocumentsContract without wrapping them in SingleDocumentFile,
     * which throws UnsupportedOperationException on createDirectory()/createFile().
     */
    fun queryDirectChildrenEntries(
        context: Context,
        rootTreeUri: Uri,
        directoryDocUri: Uri
    ): MutableMap<String, SafChildNode> {
        val map = HashMap<String, SafChildNode>()
        val parentDocId = runCatching { DocumentsContract.getDocumentId(directoryDocUri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(rootTreeUri) }.getOrNull()
            ?: return map
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(rootTreeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idxId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val idxName = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val idxMime = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val docId = if (idxId >= 0) cursor.getString(idxId) else continue
                    val name = if (idxName >= 0) cursor.getString(idxName) ?: "" else ""
                    if (name.isBlank()) continue
                    val mime = if (idxMime >= 0) cursor.getString(idxMime) ?: "" else ""
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(rootTreeUri, docId)
                    map[name.lowercase()] = SafChildNode(
                        uri = childUri,
                        docId = docId,
                        name = name,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    )
                }
            }
        }
        return map
    }

    fun createDirectoryDirect(
        context: Context,
        parentDocUri: Uri,
        directoryName: String
    ): SafChildNode {
        val createdUri = try {
            DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                directoryName
            )
        } catch (e: Exception) {
            throw IOException(
                "SAF-Ordner '$directoryName' konnte nicht angelegt werden (${e.message ?: "Zugriff verweigert"})",
                e
            )
        } ?: throw IOException(
            "SAF-Ordner '$directoryName' konnte nicht angelegt werden (keine Schreibrechte am Ziel)"
        )

        val createdId = runCatching { DocumentsContract.getDocumentId(createdUri) }
            .getOrDefault(directoryName)
        return SafChildNode(
            uri = createdUri,
            docId = createdId,
            name = directoryName,
            isDirectory = true
        )
    }

    fun createOrReplaceFileDirect(
        context: Context,
        parentDocUri: Uri,
        fileName: String,
        childrenCache: MutableMap<String, SafChildNode>? = null
    ): Uri {
        val resolver = context.contentResolver
        childrenCache?.get(fileName.lowercase())?.let { existing ->
            if (!existing.isDirectory) {
                deleteDocumentSafely(context, existing.uri)
                childrenCache.remove(fileName.lowercase())
            } else {
                throw IOException("Pfadkonflikt: '$fileName' existiert bereits als Ordner")
            }
        }

        val createdUri = try {
            DocumentsContract.createDocument(resolver, parentDocUri, "*/*", fileName)
        } catch (_: Exception) {
            null
        } ?: try {
            DocumentsContract.createDocument(resolver, parentDocUri, "application/octet-stream", fileName)
        } catch (e: Exception) {
            throw IOException(
                "SAF-Datei '$fileName' konnte nicht erstellt werden (${e.message ?: "Zugriff verweigert"})",
                e
            )
        } ?: throw IOException(
            "SAF-Datei '$fileName' konnte nicht erstellt werden (Zielmedium schreibgeschützt?)"
        )

        val createdId = runCatching { DocumentsContract.getDocumentId(createdUri) }.getOrDefault(fileName)
        childrenCache?.put(
            fileName.lowercase(),
            SafChildNode(uri = createdUri, docId = createdId, name = fileName, isDirectory = false)
        )
        return createdUri
    }

    fun deleteDocumentSafely(context: Context, uri: Uri): Boolean {
        return try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (_: Exception) {
            try {
                DocumentFile.fromSingleUri(context, uri)?.delete() == true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun renameDocument(context: Context, uri: Uri, newName: String): Uri? {
        return try {
            DocumentsContract.renameDocument(context.contentResolver, uri, newName)
        } catch (_: Exception) {
            val doc = DocumentFile.fromSingleUri(context, uri)
            if (doc != null && doc.renameTo(newName)) doc.uri else null
        }
    }

    /**
     * Queries available and total bytes on an SAF tree root using Os.fstatvfs via an open descriptor.
     * Falls back cleanly to null if the document provider does not support fstatvfs.
     */
    fun queryStorageSpace(context: Context, treeUri: Uri): com.example.model.StorageSpaceInfo? {
        return try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            val stat = context.contentResolver.openFileDescriptor(docUri, "r")?.use { pfd ->
                android.system.Os.fstatvfs(pfd.fileDescriptor)
            }
            if (stat != null && stat.f_blocks > 0L) {
                val blockSize = if (stat.f_frsize > 0L) stat.f_frsize else stat.f_bsize
                val total = stat.f_blocks * blockSize
                val avail = stat.f_bavail * blockSize
                com.example.model.StorageSpaceInfo(totalBytes = total, availableBytes = avail)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
