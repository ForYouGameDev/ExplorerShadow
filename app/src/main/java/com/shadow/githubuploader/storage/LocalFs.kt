package com.shadow.githubuploader.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** One file or folder shown in the local file manager. [treeUri] is the granted SAF root it lives under. */
data class LocalEntry(
    val docId: String,
    val uri: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val mime: String,
    val treeUri: String,
) {
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
}

/** Folder listing, abstracted so the planner can be unit-tested without Android. */
interface LocalFs {
    suspend fun list(treeUri: String, docId: String): List<LocalEntry>
}

/** Byte access to picked documents. */
interface FileAccess {
    fun open(uri: String): InputStream
    fun size(uri: String): Long
}

/** A folder tree the user granted through the Storage Access Framework (or the "picked files" bucket). */
data class LocalRoot(val treeUri: String, val label: String) {
    val isPicked: Boolean get() = treeUri == PICKED
    companion object { const val PICKED = "picked-files" }
}

class SafLocalFs(context: Context) : LocalFs, FileAccess {
    private val ctx = context.applicationContext
    private val resolver: ContentResolver get() = ctx.contentResolver

    private val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )

    override suspend fun list(treeUri: String, docId: String): List<LocalEntry> = withContext(Dispatchers.IO) {
        val tree = Uri.parse(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val out = ArrayList<LocalEntry>()
        try {
            resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val mime = c.getString(2) ?: ""
                    out += LocalEntry(
                        docId = id,
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                        name = c.getString(1) ?: id.substringAfterLast('/').substringAfterLast(':'),
                        isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        size = if (c.isNull(3)) 0 else c.getLong(3),
                        modified = if (c.isNull(4)) 0 else c.getLong(4),
                        mime = mime,
                        treeUri = treeUri,
                    )
                }
            }
        } catch (e: SecurityException) {
            throw IOException("Permission to this folder was lost. Remove it and add it again.", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("This folder is no longer available.", e)
        }
        out
    }

    /** Describes a single document (used by the "picked files" bucket). */
    suspend fun describe(uri: String, treeUri: String): LocalEntry? = withContext(Dispatchers.IO) {
        try {
            resolver.query(Uri.parse(uri), projection, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@withContext null
                val mime = c.getString(2) ?: ""
                LocalEntry(
                    docId = c.getString(0) ?: uri,
                    uri = uri,
                    name = c.getString(1) ?: "file",
                    isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                    modified = if (c.isNull(4)) 0 else c.getLong(4),
                    mime = mime,
                    treeUri = treeUri,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun createFolder(entryTree: String, parentDocId: String, name: String): LocalEntry? =
        withContext(Dispatchers.IO) {
            val tree = Uri.parse(entryTree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentDocId)
            val created = DocumentsContract.createDocument(
                resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name,
            ) ?: return@withContext null
            describe(created.toString(), entryTree)
        }

    override fun open(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException("Cannot open $uri")

    override fun size(uri: String): Long {
        resolver.query(Uri.parse(uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
        throw FileNotFoundException("File is no longer available")
    }

    // ---- permissions / roots ------------------------------------------------------------

    fun takePermission(uri: Uri, write: Boolean = true) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        try {
            resolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Read-only provider: fall back to read permission only.
            runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    fun releasePermission(uri: Uri) {
        runCatching {
            resolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    fun hasPermission(uri: String): Boolean =
        resolver.persistedUriPermissions.any { it.uri.toString() == uri && it.isReadPermission }

    fun rootLabel(treeUri: String): String {
        val uri = Uri.parse(treeUri)
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        return when (id) {
            "primary:" -> "Internal Storage"
            "primary:Download" -> "Download"
            "primary:Documents" -> "Documents"
            else -> DocumentFile.fromTreeUri(ctx, uri)?.name ?: id.substringAfterLast(':').ifBlank { "Folder" }
        }
    }

    companion object {
        /** Root id for the picker's initial location hint. */
        fun initialUri(docId: String): Uri =
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", docId)

        fun rootDocId(treeUri: String): String = DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
    }
}
