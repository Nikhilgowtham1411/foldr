package com.nikhil.foldr

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

enum class Conflict { ASK, REPLACE, KEEP_BOTH, SKIP }

object Ops {
    private fun fs(path: String): Fs = Backends.fsFor(path) ?: throw IOException("No access to $path")

    private fun unique(f: Fs, dir: String, name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val n = "$base ($i)$ext"
            if (f.stat("$dir/$n") == null) return n
            i++
        }
    }

    fun conflicts(srcs: List<FsEntry>, dest: String): List<String> {
        val d = fs(dest)
        return srcs.filter { d.stat("$dest/${it.name}") != null }.map { it.name }
    }

    private suspend fun pump(i: InputStream, o: OutputStream) {
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            o.write(buf, 0, n)
            coroutineContext.ensureActive()
        }
    }

    private suspend fun copyTree(sfs: Fs, e: FsEntry, dfs: Fs, destDir: String, name: String, onFile: (String) -> Unit) {
        coroutineContext.ensureActive()
        if (e.isDir) {
            if (!dfs.mkdir(destDir, name)) throw IOException("Can't create $name")
            val newDir = "$destDir/$name"
            val kids = sfs.list(e.path) ?: throw IOException("Can't read ${e.path}")
            for (k in kids) copyTree(sfs, k, dfs, newDir, k.name, onFile)
        } else {
            onFile(e.name)
            sfs.input(e.path).use { i ->
                dfs.output(destDir, name).use { o -> pump(i, o) }
            }
        }
    }

    /** Copy or move [srcs] into [dest]. Returns the number of items that failed. */
    suspend fun paste(
        srcs: List<FsEntry>,
        dest: String,
        move: Boolean,
        policy: Conflict,
        onFile: (String) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        var fails = 0
        val dfs = fs(dest)
        for (s in srcs) {
            ensureActive()
            try {
                if (dest == s.path || dest.startsWith(s.path + "/")) {
                    fails++
                    continue
                }
                val sfs = fs(s.path)
                val sameDir = File(s.path).parent == dest
                if (sameDir && move) continue
                var name = s.name
                val exists = dfs.stat("$dest/$name") != null
                if (exists) {
                    if (sameDir || policy == Conflict.KEEP_BOTH) {
                        name = unique(dfs, dest, name)
                    } else if (policy == Conflict.SKIP) {
                        continue
                    }
                }
                val moved = move && !exists && sfs.javaClass == dfs.javaClass && sfs.move(s.path, dest)
                if (!moved) {
                    copyTree(sfs, s, dfs, dest, name, onFile)
                    if (move && !sfs.delete(s.path)) fails++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                fails++
            }
        }
        fails
    }

    suspend fun delete(items: List<FsEntry>): Int = withContext(Dispatchers.IO) {
        var fails = 0
        for (e in items) {
            ensureActive()
            try {
                if (!fs(e.path).delete(e.path)) fails++
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                fails++
            }
        }
        fails
    }

    suspend fun rename(e: FsEntry, newName: String): Boolean = withContext(Dispatchers.IO) {
        val f = fs(e.path)
        val parent = e.path.substringBeforeLast('/')
        if (f.stat("$parent/$newName") != null) false else f.rename(e.path, newName)
    }

    suspend fun mkdir(dir: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val f = fs(dir)
        if (f.stat("$dir/$name") != null) false else f.mkdir(dir, name)
    }

    suspend fun touch(dir: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val f = fs(dir)
        if (f.stat("$dir/$name") != null) {
            false
        } else {
            f.output(dir, name).close()
            true
        }
    }

    // ---- zip ----

    private suspend fun addZip(z: ZipOutputStream, sfs: Fs, e: FsEntry, entryName: String, onFile: (String) -> Unit) {
        coroutineContext.ensureActive()
        if (e.isDir) {
            z.putNextEntry(ZipEntry("$entryName/"))
            z.closeEntry()
            val kids = sfs.list(e.path) ?: emptyList()
            for (k in kids) addZip(z, sfs, k, "$entryName/${k.name}", onFile)
        } else {
            onFile(e.name)
            z.putNextEntry(ZipEntry(entryName))
            sfs.input(e.path).use { pump(it, z) }
            z.closeEntry()
        }
    }

    suspend fun zip(items: List<FsEntry>, dir: String, zipName: String, onFile: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            val dfs = fs(dir)
            val name = if (dfs.stat("$dir/$zipName") != null) unique(dfs, dir, zipName) else zipName
            try {
                ZipOutputStream(dfs.output(dir, name).buffered()).use { z ->
                    for (e in items) addZip(z, fs(e.path), e, e.name, onFile)
                }
            } catch (t: Throwable) {
                try {
                    dfs.delete("$dir/$name")
                } catch (x: Throwable) {
                    // ignore
                }
                throw t
            }
        }

    private fun mkdirs(f: Fs, root: String, rel: String) {
        var cur = root
        for (seg in rel.split('/')) {
            if (seg.isEmpty()) continue
            if (f.stat("$cur/$seg") == null) f.mkdir(cur, seg)
            cur = "$cur/$seg"
        }
    }

    suspend fun unzip(zip: FsEntry, onFile: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val sfs = fs(zip.path)
        val dir = zip.path.substringBeforeLast('/')
        val dfs = fs(dir)
        val wanted = zip.name.substringBeforeLast('.', zip.name)
        val base = if (dfs.stat("$dir/$wanted") != null) unique(dfs, dir, wanted) else wanted
        if (!dfs.mkdir(dir, base)) throw IOException("Can't create folder $base")
        val root = "$dir/$base"
        ZipInputStream(sfs.input(zip.path).buffered()).use { zin ->
            while (true) {
                ensureActive()
                val ze = zin.nextEntry ?: break
                val rel = ze.name.replace('\\', '/').trimStart('/')
                if (rel.isEmpty() || rel.split('/').any { it == ".." }) continue
                if (ze.isDirectory) {
                    mkdirs(dfs, root, rel.trimEnd('/'))
                    continue
                }
                val parentRel = rel.substringBeforeLast('/', "")
                if (parentRel.isNotEmpty()) mkdirs(dfs, root, parentRel)
                val fname = rel.substringAfterLast('/')
                onFile(fname)
                val outDir = if (parentRel.isEmpty()) root else "$root/$parentRel"
                dfs.output(outDir, fname).use { o -> pump(zin, o) }
            }
        }
        root
    }

    /** A real java.io.File for [e] (copied into cache when it lives in a locked folder). */
    fun localFile(ctx: Context, e: FsEntry): File {
        val f = fs(e.path)
        if (f === LocalFs) return File(e.path)
        val dir = File(ctx.cacheDir, "open").apply { mkdirs() }
        val out = File(dir, e.name)
        f.input(e.path).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        return out
    }
}
