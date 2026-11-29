package com.nikhil.foldr

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

data class FsEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
) {
    val hidden: Boolean get() = name.startsWith(".")
}

/** One storage backend. Paths are always plain absolute paths like /storage/emulated/0/Android/data/x. */
interface Fs {
    fun list(dir: String): List<FsEntry>?
    fun stat(path: String): FsEntry?
    fun mkdir(parent: String, name: String): Boolean
    fun delete(path: String): Boolean
    fun rename(path: String, newName: String): Boolean
    fun move(path: String, newParent: String): Boolean = false
    fun input(path: String): InputStream
    fun output(parent: String, name: String): OutputStream
}

object LocalFs : Fs {
    private fun entry(f: File) = FsEntry(
        path = f.path,
        name = f.name,
        isDir = f.isDirectory,
        size = if (f.isDirectory) 0L else f.length(),
        modified = f.lastModified(),
    )

    override fun list(dir: String): List<FsEntry>? = File(dir).listFiles()?.map { entry(it) }

    override fun stat(path: String): FsEntry? {
        val f = File(path)
        return if (f.exists()) entry(f) else null
    }

    override fun mkdir(parent: String, name: String): Boolean {
        val f = File(parent, name)
        return f.isDirectory || f.mkdir()
    }

    override fun delete(path: String): Boolean = File(path).deleteRecursively()

    override fun rename(path: String, newName: String): Boolean {
        val f = File(path)
        return f.renameTo(File(f.parentFile, newName))
    }

    override fun move(path: String, newParent: String): Boolean {
        val f = File(path)
        return f.renameTo(File(newParent, f.name))
    }

    override fun input(path: String): InputStream = FileInputStream(path)

    override fun output(parent: String, name: String): OutputStream = FileOutputStream(File(parent, name))
}

object Paths {
    const val ROOT = "/storage/emulated/0"

    /** "data" / "obb" when [path] is inside the folders Android locks down, else null. */
    fun kind(path: String): String? {
        for (k in listOf("data", "obb")) {
            val base = "$ROOT/Android/$k"
            if (path == base || path.startsWith("$base/")) return k
        }
        return null
    }
}

object Backends {
    /** Which backend can handle [path] right now? null = locked and no access granted yet. */
    fun fsFor(path: String): Fs? {
        val k = Paths.kind(path)
        if (k == null || Build.VERSION.SDK_INT < 30) return LocalFs
        ShizukuHub.fs()?.let { return it }
        return Saf.fsFor(path)
    }

    fun volumes(ctx: Context): List<Pair<String, String>> {
        val out = mutableListOf("Internal storage" to Paths.ROOT)
        ctx.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
            val base = d.path.substringBefore("/Android/data")
            if (base.isNotEmpty() && File(base).exists()) out.add("SD card (${File(base).name})" to base)
        }
        return out
    }
}
