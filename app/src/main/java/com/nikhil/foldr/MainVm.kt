package com.nikhil.foldr

import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class InputReq(
    val title: String,
    val initial: String,
    val secret: Boolean,
    val hint: String?,
    val action: (String) -> Unit,
)

class MainVm(app: Application) : AndroidViewModel(app) {
    val volumes: List<Pair<String, String>> = Backends.volumes(app)

    var path by mutableStateOf<String?>(null)
    var entries by mutableStateOf<List<FsEntry>>(emptyList())
    var loading by mutableStateOf(false)
    var needsAccess by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var clip by mutableStateOf<List<FsEntry>>(emptyList())
    var clipMove by mutableStateOf(false)
    var showHidden by mutableStateOf(false)
    var sort by mutableStateOf(0)
    var busy by mutableStateOf<String?>(null)
    var busyFile by mutableStateOf("")
    var message by mutableStateOf<String?>(null)
    var pending by mutableStateOf<List<String>?>(null)
    var confirmDelete by mutableStateOf(false)
    var input by mutableStateOf<InputReq?>(null)

    val openEvents = MutableSharedFlow<File>(extraBufferCapacity = 1)

    private var job: Job? = null
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            ShizukuHub.status.drop(1).collect {
                val p = path
                if (p != null && Paths.kind(p) != null) refresh()
            }
        }
    }

    fun open(p: String?) {
        path = p
        selected = emptySet()
        entries = emptyList()
        refresh()
    }

    fun up() {
        val p = path ?: return
        val par = if (volumes.any { it.second == p }) null else File(p).parent
        open(par)
    }

    fun refresh() {
        loadJob?.cancel()
        val p = path
        if (p == null) {
            entries = emptyList()
            needsAccess = false
            loading = false
            return
        }
        loading = true
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            val list = try {
                Backends.fsFor(p)?.list(p)
            } catch (t: Throwable) {
                null
            }
            withContext(Dispatchers.Main) {
                if (path == p) {
                    val locked = list == null && Paths.kind(p) != null && Build.VERSION.SDK_INT >= 30
                    val isRoot = p == Paths.ROOT + "/Android/data" || p == Paths.ROOT + "/Android/obb"
                    // Android hides other apps' folders: show installed apps so each can be opened/granted
                    val shown = if (locked && isRoot) installedApps(p) else list
                    needsAccess = locked && !isRoot
                    if (list == null && !locked) message = "Can't read this folder"
                    entries = shown ?: emptyList()
                    loading = false
                }
            }
        }
    }

    private fun installedApps(root: String): List<FsEntry> =
        getApplication<Application>().packageManager.getInstalledPackages(0)
            .map { it.packageName }
            .sorted()
            .map { FsEntry("$root/$it", it, true, 0L, 0L) }

    fun sorted(): List<FsEntry> {
        val l = if (showHidden) entries else entries.filter { !it.hidden }
        val c: Comparator<FsEntry> = when (sort) {
            1 -> compareByDescending<FsEntry> { it.size }
            2 -> compareByDescending<FsEntry> { it.modified }
            else -> compareBy<FsEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        return l.sortedWith(compareByDescending<FsEntry> { it.isDir }.then(c))
    }

    // ---- selection ----

    fun toggle(e: FsEntry) {
        selected = if (e.path in selected) selected - e.path else selected + e.path
    }

    fun selectAll(list: List<FsEntry>) {
        selected = list.map { it.path }.toSet()
    }

    fun clearSel() {
        selected = emptySet()
    }

    private fun selectedEntries(): List<FsEntry> = entries.filter { it.path in selected }

    fun copySel(move: Boolean) {
        clip = selectedEntries()
        clipMove = move
        selected = emptySet()
    }

    fun clearClip() {
        clip = emptyList()
    }

    // ---- operations ----

    private fun run(label: String, block: suspend () -> String?) {
        busy = label
        busyFile = ""
        job = viewModelScope.launch {
            try {
                val msg = block()
                if (msg != null) message = msg
            } catch (e: CancellationException) {
                message = "Cancelled"
            } catch (t: Throwable) {
                message = t.message ?: "Failed"
            } finally {
                busy = null
                refresh()
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun paste(policy: Conflict = Conflict.ASK) {
        val dest = path ?: return
        val items = clip
        val mv = clipMove
        if (items.isEmpty()) return
        if (policy == Conflict.ASK) {
            viewModelScope.launch {
                val c = withContext(Dispatchers.IO) {
                    try {
                        Ops.conflicts(items, dest)
                    } catch (t: Throwable) {
                        emptyList<String>()
                    }
                }
                if (c.isNotEmpty()) pending = c else doPaste(items, dest, mv, Conflict.REPLACE)
            }
        } else {
            doPaste(items, dest, mv, policy)
        }
    }

    private fun doPaste(items: List<FsEntry>, dest: String, mv: Boolean, policy: Conflict) {
        run(if (mv) "Moving" else "Copying") {
            val fails = Ops.paste(items, dest, mv, policy) { busyFile = it }
            if (mv) clip = emptyList()
            if (fails > 0) "$fails item(s) failed" else null
        }
    }

    fun doDelete() {
        val items = selectedEntries()
        confirmDelete = false
        selected = emptySet()
        run("Deleting") {
            val f = Ops.delete(items)
            if (f > 0) "$f item(s) failed" else null
        }
    }

    fun rename(e: FsEntry, name: String) {
        selected = emptySet()
        run("Renaming") { if (Ops.rename(e, name)) null else "Rename failed" }
    }

    fun newFolder(name: String) {
        val p = path ?: return
        run("Creating") { if (Ops.mkdir(p, name)) null else "Couldn't create folder" }
    }

    fun newFile(name: String) {
        val p = path ?: return
        run("Creating") { if (Ops.touch(p, name)) null else "Couldn't create file" }
    }

    fun compress(name: String) {
        val p = path ?: return
        val items = selectedEntries()
        selected = emptySet()
        run("Compressing") {
            Ops.compress(getApplication(), items, p, name) { busyFile = it }
            null
        }
    }

    fun extract(e: FsEntry, pwd: String? = null) {
        selected = emptySet()
        run("Extracting") {
            try {
                Ops.extract(getApplication(), e, pwd) { busyFile = it }
                null
            } catch (np: NeedPassword) {
                ask("Password for ${e.name}", "", secret = true) { extract(e, it) }
                null
            }
        }
    }

    fun openEntry(e: FsEntry) {
        if (e.isDir) {
            open(e.path)
            return
        }
        viewModelScope.launch {
            val f = withContext(Dispatchers.IO) {
                try {
                    Ops.localFile(getApplication(), e)
                } catch (t: Throwable) {
                    null
                }
            }
            if (f != null) openEvents.emit(f) else message = "Can't open file"
        }
    }

    fun ask(
        title: String,
        initial: String,
        secret: Boolean = false,
        hint: String? = null,
        action: (String) -> Unit,
    ) {
        input = InputReq(title, initial, secret, hint, action)
    }

    // ---- helpers for the UI ----

    fun selectedSingle(): FsEntry? = selectedEntries().singleOrNull()

    fun defaultZipName(): String {
        val s = selectedEntries()
        return if (s.size == 1) s[0].name.substringBeforeLast('.', s[0].name) + ".zip" else "archive.zip"
    }
}
