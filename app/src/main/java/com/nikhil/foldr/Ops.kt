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
import java.io.RandomAccessFile
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import kotlin.coroutines.coroutineContext

enum class Conflict { ASK, REPLACE, KEEP_BOTH, SKIP }

class NeedPassword : IOException("Password required")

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

    // ---- archives ----

    private val ARCHIVE_EXT = listOf(
        "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "tbz2", "tbz", "xz", "txz", "iso", "cab", "arj", "lzh",
        "lha", "wim", "z", "cpio", "rpm", "deb", "001", "jar", "apk", "xapk", "apks",
    )

    fun isArchive(name: String): Boolean {
        val l = name.lowercase()
        return ARCHIVE_EXT.any { l.endsWith(".$it") }
    }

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

    private suspend fun addTar(t: TarArchiveOutputStream, sfs: Fs, e: FsEntry, entryName: String, onFile: (String) -> Unit) {
        coroutineContext.ensureActive()
        if (e.isDir) {
            val te = TarArchiveEntry("$entryName/")
            t.putArchiveEntry(te)
            t.closeArchiveEntry()
            val kids = sfs.list(e.path) ?: emptyList()
            for (k in kids) addTar(t, sfs, k, "$entryName/${k.name}", onFile)
        } else {
            onFile(e.name)
            val te = TarArchiveEntry(entryName)
            te.setSize(e.size)
            t.putArchiveEntry(te)
            sfs.input(e.path).use { pump(it, t) }
            t.closeArchiveEntry()
        }
    }

    private suspend fun add7z(o: SevenZOutputFile, sfs: Fs, e: FsEntry, entryName: String, onFile: (String) -> Unit) {
        coroutineContext.ensureActive()
        val en = SevenZArchiveEntry()
        en.setName(entryName)
        if (e.isDir) {
            en.setDirectory(true)
            en.setHasStream(false)
            o.putArchiveEntry(en)
            o.closeArchiveEntry()
            val kids = sfs.list(e.path) ?: emptyList()
            for (k in kids) add7z(o, sfs, k, "$entryName/${k.name}", onFile)
        } else {
            onFile(e.name)
            en.setDirectory(false)
            en.setHasStream(e.size > 0)
            en.setSize(e.size)
            o.putArchiveEntry(en)
            if (e.size > 0) {
                sfs.input(e.path).use { i ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        coroutineContext.ensureActive()
                    }
                }
            }
            o.closeArchiveEntry()
        }
    }

    /** Format comes from the file name: .zip, .7z, .tar.gz / .tgz (anything else becomes .zip). */
    suspend fun compress(ctx: Context, items: List<FsEntry>, dir: String, nameIn: String, onFile: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            val l = nameIn.lowercase()
            val is7z = l.endsWith(".7z")
            val isTgz = l.endsWith(".tar.gz") || l.endsWith(".tgz")
            val wanted = if (is7z || isTgz || l.endsWith(".zip")) nameIn else "$nameIn.zip"
            val dfs = fs(dir)
            val name = if (dfs.stat("$dir/$wanted") != null) unique(dfs, dir, wanted) else wanted
            try {
                when {
                    is7z -> {
                        val tmp = File(ctx.cacheDir, "tmp-${System.nanoTime()}.7z")
                        try {
                            SevenZOutputFile(tmp).use { o ->
                                for (e in items) add7z(o, fs(e.path), e, e.name, onFile)
                            }
                            tmp.inputStream().use { i -> dfs.output(dir, name).use { o -> pump(i, o) } }
                        } finally {
                            tmp.delete()
                        }
                    }
                    isTgz -> {
                        val t = TarArchiveOutputStream(GZIPOutputStream(dfs.output(dir, name).buffered()))
                        t.use {
                            it.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                            it.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                            for (e in items) addTar(it, fs(e.path), e, e.name, onFile)
                        }
                    }
                    else -> {
                        ZipOutputStream(dfs.output(dir, name).buffered()).use { z ->
                            for (e in items) addZip(z, fs(e.path), e, e.name, onFile)
                        }
                    }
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

    private fun safeRel(raw: String): String? {
        val rel = raw.replace('\\', '/').trimStart('/')
        if (rel.isEmpty() || rel.split('/').any { it == ".." }) return null
        return rel
    }

    private suspend fun extractJavaZip(zipFile: File, dfs: Fs, root: String, onFile: (String) -> Unit) {
        ZipInputStream(zipFile.inputStream().buffered()).use { zin ->
            while (true) {
                coroutineContext.ensureActive()
                val ze = zin.nextEntry ?: break
                val rel = safeRel(ze.name) ?: continue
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
    }

    private suspend fun extractNative(archive: File, dfs: Fs, root: String, pwd: String?, onFile: (String) -> Unit) {
        RandomAccessFile(archive, "r").use { raf ->
            val stream = RandomAccessFileInStream(raf)
            val arc = try {
                if (pwd == null) SevenZip.openInArchive(null, stream) else SevenZip.openInArchive(null, stream, pwd)
            } catch (e: SevenZipException) {
                if (pwd == null) throw NeedPassword() else throw IOException("Wrong password or unsupported archive")
            }
            try {
                val n = arc.numberOfItems
                for (i in 0 until n) {
                    coroutineContext.ensureActive()
                    val raw = arc.getProperty(i, PropID.PATH) as? String ?: continue
                    val rel = safeRel(raw) ?: continue
                    val isDir = (arc.getProperty(i, PropID.IS_FOLDER) as? Boolean) ?: false
                    if (isDir) {
                        mkdirs(dfs, root, rel.trimEnd('/'))
                        continue
                    }
                    val parentRel = rel.substringBeforeLast('/', "")
                    if (parentRel.isNotEmpty()) mkdirs(dfs, root, parentRel)
                    val fname = rel.substringAfterLast('/')
                    onFile(fname)
                    val outDir = if (parentRel.isEmpty()) root else "$root/$parentRel"
                    val out = dfs.output(outDir, fname)
                    val sink = ISequentialOutStream { data ->
                        out.write(data)
                        data.size
                    }
                    val res = try {
                        if (pwd == null) arc.extractSlow(i, sink) else arc.extractSlow(i, sink, pwd)
                    } finally {
                        out.close()
                    }
                    if (res != ExtractOperationResult.OK) {
                        if (pwd == null &&
                            (res == ExtractOperationResult.WRONG_PASSWORD || res == ExtractOperationResult.DATAERROR)
                        ) {
                            throw NeedPassword()
                        }
                        if (res == ExtractOperationResult.WRONG_PASSWORD) throw IOException("Wrong password")
                        throw IOException("Extract failed ($res) for $fname")
                    }
                }
            } finally {
                try {
                    arc.close()
                } catch (x: Throwable) {
                    // ignore
                }
            }
        }
    }

    /** Extracts any supported archive into a new folder next to it. Throws [NeedPassword] if one is needed. */
    suspend fun extract(ctx: Context, e: FsEntry, pwd: String?, onFile: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            val sfs = fs(e.path)
            val dir = e.path.substringBeforeLast('/')
            val dfs = fs(dir)
            val lower = e.name.lowercase()
            val stripped = when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tar.bz2") || lower.endsWith(".tar.xz") ->
                    e.name.substringBeforeLast('.').substringBeforeLast('.')
                else -> e.name.substringBeforeLast('.', e.name)
            }.ifEmpty { "extracted" }
            val base = if (dfs.stat("$dir/$stripped") != null) unique(dfs, dir, stripped) else stripped
            if (!dfs.mkdir(dir, base)) throw IOException("Can't create folder $base")
            val root = "$dir/$base"

            val tmpDir = File(ctx.cacheDir, "arc").apply { mkdirs() }
            val local: File
            var isTemp = false
            if (sfs === LocalFs) {
                local = File(e.path)
            } else {
                local = File(tmpDir, "src-${System.nanoTime()}")
                isTemp = true
                sfs.input(e.path).use { i -> local.outputStream().use { o -> pump(i, o) } }
            }
            try {
                var done = false
                if (pwd == null && lower.endsWith(".zip")) {
                    try {
                        extractJavaZip(local, dfs, root, onFile)
                        done = true
                    } catch (z: ZipException) {
                        // encrypted or unusual zip: let 7-Zip handle it
                        dfs.delete(root)
                        dfs.mkdir(dir, base)
                    }
                }
                if (!done) extractNative(local, dfs, root, pwd, onFile)

                // .tar.gz / .tar.bz2 / .tar.xz: the first pass only strips the compression layer
                val kids = dfs.list(root)
                if (kids != null && kids.size == 1 && !kids[0].isDir && kids[0].name.lowercase().endsWith(".tar")) {
                    val tarLocal = File(tmpDir, "tar-${System.nanoTime()}")
                    try {
                        dfs.input(kids[0].path).use { i -> tarLocal.outputStream().use { o -> pump(i, o) } }
                        extractNative(tarLocal, dfs, root, null, onFile)
                        dfs.delete(kids[0].path)
                    } finally {
                        tarLocal.delete()
                    }
                }
                root
            } catch (t: Throwable) {
                try {
                    dfs.delete(root)
                } catch (x: Throwable) {
                    // ignore
                }
                throw t
            } finally {
                if (isTemp) local.delete()
            }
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
