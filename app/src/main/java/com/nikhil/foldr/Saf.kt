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

/** Storage Access Framework grants for Android/data and Android/obb (works on Android 11-12). */
object Saf {
    const val AUTH = "com.android.externalstorage.documents"
    private lateinit var app: Application

    fun init(a: Application) {
        app = a
    }

    private fun prefs() = app.getSharedPreferences("saf", Context.MODE_PRIVATE)

    fun treeUri(kind: String): Uri? {
        val s = prefs().getString(kind, null) ?: return null
        val u = Uri.parse(s)
        val ok = app.contentResolver.persistedUriPermissions.any {
            it.uri == u && it.isReadPermission && it.isWritePermission
        }
        return if (ok) u else null
    }

    fun save(kind: String, uri: Uri) {
        prefs().edit().putString(kind, uri.toString()).apply()
    }

    fun initialUri(kind: String): Uri = DocumentsContract.buildDocumentUri(AUTH, "primary:Android/$kind")

    fun isValid(kind: String, uri: Uri): Boolean = try {
        DocumentsContract.getTreeDocumentId(uri) == "primary:Android/$kind"
    } catch (e: Exception) {
        false
    }

    fun fs(kind: String): Fs? = treeUri(kind)?.let { SafFs(app.contentResolver, it) }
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
