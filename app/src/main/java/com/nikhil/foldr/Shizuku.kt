package com.nikhil.foldr

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.flow.MutableStateFlow
import rikka.shizuku.Shizuku
import java.io.File
import java.io.InputStream
import java.io.OutputStream

const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

/** Runs inside the Shizuku (shell) process, so it can read/write Android/data and Android/obb. */
class FileService : IFileService.Stub() {
    private fun line(f: File): String {
        val d = f.isDirectory
        return (if (d) "d" else "f") + "\t" + (if (d) 0L else f.length()) + "\t" + f.lastModified() + "\t" + f.path
    }

    override fun destroy() {
        System.exit(0)
    }

    override fun list(dir: String): Array<String>? = File(dir).listFiles()?.map { line(it) }?.toTypedArray()

    override fun stat(path: String): String? {
        val f = File(path)
        return if (f.exists()) line(f) else null
    }

    override fun mkdirs(path: String): Boolean {
        val f = File(path)
        return f.isDirectory || f.mkdirs()
    }

    override fun delete(path: String): Boolean = File(path).deleteRecursively()

    override fun rename(from: String, to: String): Boolean = File(from).renameTo(File(to))

    override fun openRead(path: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun openWrite(path: String): ParcelFileDescriptor = ParcelFileDescriptor.open(
        File(path),
        ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
    )
}

object ShizukuHub {
    private var pkg = ""
    private var bound = false

    val service = MutableStateFlow<IFileService?>(null)

    /** Bumped whenever anything about Shizuku changes, so the UI/VM can refresh. */
    val status = MutableStateFlow(0)

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                service.value = IFileService.Stub.asInterface(binder)
            }
            bump()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service.value = null
            bound = false
            bump()
        }
    }

    fun init(app: Application) {
        pkg = app.packageName
        Shizuku.addBinderReceivedListenerSticky {
            tryBind()
            bump()
        }
        Shizuku.addBinderDeadListener {
            service.value = null
            bound = false
            bump()
        }
        Shizuku.addRequestPermissionResultListener { _, result ->
            if (result == PackageManager.PERMISSION_GRANTED) tryBind()
            bump()
        }
    }

    fun bump() {
        status.value = status.value + 1
    }

    fun running(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun granted(): Boolean = try {
        running() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    fun request() {
        try {
            Shizuku.requestPermission(1001)
        } catch (t: Throwable) {
            // Shizuku not ready
        }
    }

    fun tryBind() {
        if (bound || service.value != null || !granted()) return
        try {
            bound = true
            val args = Shizuku.UserServiceArgs(ComponentName(pkg, FileService::class.java.name))
                .daemon(false)
                .processNameSuffix("fs")
                .debuggable(false)
                .version(1)
            Shizuku.bindUserService(args, conn)
        } catch (t: Throwable) {
            bound = false
        }
    }

    fun fs(): Fs? {
        val s = service.value ?: return null
        return if (s.asBinder().isBinderAlive) ShizukuFs(s) else null
    }
}

class ShizukuFs(private val s: IFileService) : Fs {
    private fun parse(line: String): FsEntry? {
        val p = line.split('\t', limit = 4)
        if (p.size < 4) return null
        return FsEntry(
            path = p[3],
            name = p[3].substringAfterLast('/'),
            isDir = p[0] == "d",
            size = p[1].toLongOrNull() ?: 0L,
            modified = p[2].toLongOrNull() ?: 0L,
        )
    }

    override fun list(dir: String): List<FsEntry>? = s.list(dir)?.mapNotNull { parse(it) }

    override fun stat(path: String): FsEntry? = s.stat(path)?.let { parse(it) }

    override fun mkdir(parent: String, name: String): Boolean = s.mkdirs("$parent/$name")

    override fun delete(path: String): Boolean = s.delete(path)

    override fun rename(path: String, newName: String): Boolean =
        s.rename(path, path.substringBeforeLast('/') + "/" + newName)

    override fun move(path: String, newParent: String): Boolean =
        s.rename(path, newParent + "/" + path.substringAfterLast('/'))

    override fun input(path: String): InputStream = ParcelFileDescriptor.AutoCloseInputStream(s.openRead(path))

    override fun output(parent: String, name: String): OutputStream =
        ParcelFileDescriptor.AutoCloseOutputStream(s.openWrite("$parent/$name"))
}
