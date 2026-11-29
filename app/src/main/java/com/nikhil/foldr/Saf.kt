package com.nikhil.foldr

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Storage Access Framework grants. Each grant is a folder like "Android/data" (Android 11-12)
 * or "Android/data/<package>" (works on many Android 13+ devices).
 */
object Saf {
    const val AUTH = "com.android.externalstorage.documents"
    private lateinit var app: Application

    fun init(a: Application) {
        app = a
    }

    private fun prefs() = app.getSharedPreferences("saf2", Context.MODE_PRIVATE)

    private fun grants(): Map<String, Uri> {
        val persisted = app.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission }
            .map { it.uri }
        val out = HashMap<String, Uri>()
        for ((k, v) in prefs().all) {
            val u = Uri.parse(v as? String ?: continue)
            if (u in persisted) out[k] = u
        }
        return out
    }

    fun save(rel: String, uri: Uri) {
        prefs().edit().putString(rel, uri.toString()).apply()
    }

    /** Some Android builds honor only one of the two URI forms, so callers alternate. */
    fun initialUri(rel: String, treeForm: Boolean): Uri =
        if (treeForm) DocumentsContract.buildTreeDocumentUri(AUTH, "primary:$rel")
        else DocumentsContract.buildDocumentUri(AUTH, "primary:$rel")

    fun isValid(rel: String, uri: Uri): Boolean = try {
        DocumentsContract.getTreeDocumentId(uri) == "primary:$rel"
    } catch (e: Exception) {
        false
    }

    /** The deepest grant that covers [path], if any. */
    fun fsFor(path: String): Fs? {
        val rel = path.removePrefix(Paths.ROOT + "/")
        var best: Pair<String, Uri>? = null
        for ((k, u) in grants()) {
            if ((rel == k || rel.startsWith("$k/")) && (best == null || k.length > best.first.length)) best = k to u
        }
        return best?.let { SafFs(app.contentResolver, it.second) }
    }
}

class SafFs(private val cr: ContentResolver, private val tree: Uri) : Fs {
    private val cols = arrayOf(
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED,
    )

    private fun docId(path: String) = "primary:" + path.removePrefix(Paths.ROOT + "/")

    private fun uri(path: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId(path))

    override fun list(dir: String): List<FsEntry>? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId(dir))
        val out = ArrayList<FsEntry>()
        try {
            val c = cr.query(children, cols, null, null, null) ?: return null
            c.use {
                while (it.moveToNext()) {
                    val name = it.getString(0) ?: continue
                    val isDir = it.getString(1) == Document.MIME_TYPE_DIR
                    out.add(FsEntry("$dir/$name", name, isDir, if (isDir) 0L else it.getLong(2), it.getLong(3)))
                }
            }
        } catch (e: Exception) {
            return null
        }
        return out
    }

    override fun stat(path: String): FsEntry? = try {
        cr.query(uri(path), cols, null, null, null)?.use {
            if (it.moveToFirst()) {
                val name = it.getString(0) ?: path.substringAfterLast('/')
                val isDir = it.getString(1) == Document.MIME_TYPE_DIR
                FsEntry(path, name, isDir, if (isDir) 0L else it.getLong(2), it.getLong(3))
            } else {
                null
            }
        }
    } catch (e: Exception) {
        null
    }

    override fun mkdir(parent: String, name: String): Boolean {
        if (stat("$parent/$name")?.isDir == true) return true
        return try {
            DocumentsContract.createDocument(cr, uri(parent), Document.MIME_TYPE_DIR, name) != null
        } catch (e: Exception) {
            false
        }
    }

    override fun delete(path: String): Boolean = try {
        DocumentsContract.deleteDocument(cr, uri(path))
    } catch (e: Exception) {
        false
    }

    override fun rename(path: String, newName: String): Boolean = try {
        DocumentsContract.renameDocument(cr, uri(path), newName) != null
    } catch (e: Exception) {
        false
    }

    override fun input(path: String): InputStream =
        cr.openInputStream(uri(path)) ?: throw FileNotFoundException(path)

    override fun output(parent: String, name: String): OutputStream {
        val path = "$parent/$name"
        val target: Uri = if (stat(path) != null) {
            uri(path)
        } else {
            DocumentsContract.createDocument(cr, uri(parent), "application/octet-stream", name)
                ?: throw IOException("Can't create $name")
        }
        return cr.openOutputStream(target, "wt") ?: throw IOException("Can't write $name")
    }
}
