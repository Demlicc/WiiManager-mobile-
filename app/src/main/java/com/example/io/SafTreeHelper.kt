package com.example.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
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
        } catch (_: SecurityException) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (_: SecurityException) {
                false
            }
        }
    }

    fun hasTreeWritePermission(context: Context, treeUri: Uri): Boolean {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return false
        if (!rootDoc.exists() || !rootDoc.isDirectory) return false
        if (!rootDoc.canWrite()) return false

        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return true
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val flags = queryDocumentFlags(context, rootDocUri)
        if (flags != null) {
            val canCreate = (flags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
            val canWrite = (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0
            if (!canCreate && !canWrite) return false
        }
        return true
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
                            results.add(
                                SafFileNode(
                                    uri = childUri,
                                    name = name,
                                    mimeType = mime,
                                    sizeBytes = size,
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

    fun getOrCreateSubdirectory(
        context: Context,
        rootTreeUri: Uri,
        segments: List<String>
    ): DocumentFile {
        var current = DocumentFile.fromTreeUri(context, rootTreeUri)
            ?: throw IOException("Cannot access target SAF tree: $rootTreeUri")
        for (segment in segments) {
            if (segment.isBlank()) continue
            val existing = current.findFile(segment)
            current = when {
                existing != null && existing.isDirectory -> existing
                existing != null && !existing.isDirectory -> {
                    throw IOException("Path conflict: '$segment' exists as a file")
                }
                else -> current.createDirectory(segment)
                    ?: throw IOException("Failed to create directory '$segment'")
            }
        }
        return current
    }

    fun createOrReplaceFile(
        context: Context,
        directory: DocumentFile,
        fileName: String,
        mimeType: String = "application/octet-stream"
    ): DocumentFile {
        directory.findFile(fileName)?.let { existing ->
            if (existing.isFile) existing.delete()
        }
        return directory.createFile(mimeType, fileName)
            ?: throw IOException("Failed to create output file '$fileName' in '${directory.name}'")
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
