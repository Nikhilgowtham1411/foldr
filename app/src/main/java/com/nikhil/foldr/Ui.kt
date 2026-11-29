package com.nikhil.foldr

import android.os.Build
import android.os.StatFs
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dateFmt = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())

private class HomeItem(val title: String, val path: String, val storage: Boolean)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FoldrScreen(vm: MainVm, onGrantSaf: (String) -> Unit, onShizuku: () -> Unit) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        val m = vm.message
        if (m != null) {
            snack.showSnackbar(m)
            vm.message = null
        }
    }
    val selecting = vm.selected.isNotEmpty()
    BackHandler(enabled = selecting || vm.path != null) {
        if (selecting) vm.clearSel() else vm.up()
    }
    val list = remember(vm.entries, vm.showHidden, vm.sort) { vm.sorted() }
    val bg = MaterialTheme.colorScheme.background
    val barColors = TopAppBarDefaults.topAppBarColors(containerColor = bg)
    var menu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = bg,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text("${vm.selected.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = { vm.clearSel() }) { Icon(Icons.Default.Close, contentDescription = "Clear") }
                    },
                    actions = { TextButton(onClick = { vm.selectAll(list) }) { Text("All") } },
                    colors = barColors,
                )
            } else {
                val p = vm.path
                val title = if (p == null) "Foldr" else (vm.volumes.firstOrNull { it.second == p }?.first ?: File(p).name)
                TopAppBar(
                    title = {
                        Column {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p != null) {
                                Text(
                                    p.removePrefix(Paths.ROOT).ifEmpty { "/" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        if (p != null) {
                            IconButton(onClick = { vm.up() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        if (p != null) {
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("New folder") }, onClick = {
                                        menu = false
                                        vm.ask("New folder", "") { vm.newFolder(it) }
                                    })
                                    DropdownMenuItem(text = { Text("New file") }, onClick = {
                                        menu = false
                                        vm.ask("New file", "") { vm.newFile(it) }
                                    })
                                    DropdownMenuItem(text = { Text("Refresh") }, onClick = {
                                        menu = false
                                        vm.refresh()
                                    })
                                    listOf("name", "size", "date").forEachIndexed { i, s ->
                                        DropdownMenuItem(
                                            text = { Text((if (vm.sort == i) "✓  " else "     ") + "Sort by $s") },
                                            onClick = {
                                                menu = false
                                                vm.sort = i
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text((if (vm.showHidden) "✓  " else "     ") + "Show hidden files") },
                                        onClick = {
                                            menu = false
                                            vm.showHidden = !vm.showHidden
                                        },
                                    )
                                }
                            }
                        }
                    },
                    colors = barColors,
                )
            }
        },
        bottomBar = {
            if (selecting) {
                val single = vm.selectedSingle()
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        TextButton(onClick = { vm.copySel(false) }) { Text("Copy") }
                        TextButton(onClick = { vm.copySel(true) }) { Text("Cut") }
                        TextButton(onClick = { vm.confirmDelete = true }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                        Box {
                            TextButton(onClick = { more = true }) { Text("More") }
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                if (single != null) {
                                    DropdownMenuItem(text = { Text("Rename") }, onClick = {
                                        more = false
                                        vm.ask("Rename", single.name) { vm.rename(single, it) }
                                    })
                                }
                                DropdownMenuItem(text = { Text("Compress to zip") }, onClick = {
                                    more = false
                                    vm.ask("Compress as", vm.defaultZipName(), hint = "Use .zip, .7z or .tar.gz") { vm.compress(it) }
                                })
                                if (single != null && !single.isDir && Ops.isArchive(single.name)) {
                                    DropdownMenuItem(text = { Text("Extract here") }, onClick = {
                                        more = false
                                        vm.extract(single)
                                    })
                                }
                            }
                        }
                    }
                }
            } else if (vm.clip.isNotEmpty() && vm.path != null) {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${vm.clip.size} to ${if (vm.clipMove) "move" else "copy"}",
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { vm.clearClip() }) { Text("Cancel") }
                        Button(onClick = { vm.paste() }) { Text("Paste here") }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val p = vm.path
            when {
                p == null -> HomeList(vm)
                vm.needsAccess -> AccessCard(p, onGrantSaf, onShizuku)
                list.isEmpty() && !vm.loading -> Text(
                    "Empty folder",
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.path }) { e ->
                        EntryRow(
                            e = e,
                            selected = e.path in vm.selected,
                            onClick = { if (selecting) vm.toggle(e) else vm.openEntry(e) },
                            onLong = { vm.toggle(e) },
                        )
                    }
                }
            }
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }

    // ---- dialogs ----

    vm.busy?.let { label ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(label) },
            text = {
                Column {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Text(
                        vm.busyFile,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.cancel() }) { Text("Cancel") } },
        )
    }

    if (vm.confirmDelete) {
        AlertDialog(
            onDismissRequest = { vm.confirmDelete = false },
            title = { Text("Delete ${vm.selected.size} item(s)?") },
            text = { Text("This can't be undone.") },
            confirmButton = { TextButton(onClick = { vm.doDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { vm.confirmDelete = false }) { Text("Cancel") } },
        )
    }

    vm.pending?.let { names ->
        AlertDialog(
            onDismissRequest = { vm.pending = null },
            title = { Text("${names.size} already exist") },
            text = { Text(names.take(4).joinToString("\n") + if (names.size > 4) "\n…" else "") },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        vm.pending = null
                        vm.paste(Conflict.KEEP_BOTH)
                    }) { Text("Keep both") }
                    TextButton(onClick = {
                        vm.pending = null
                        vm.paste(Conflict.REPLACE)
                    }) { Text("Replace") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.pending = null }) { Text("Cancel") } },
        )
    }

    vm.input?.let { req ->
        var text by remember(req) { mutableStateOf(req.initial) }
        AlertDialog(
            onDismissRequest = { vm.input = null },
            title = { Text(req.title) },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        visualTransformation = if (req.secret) PasswordVisualTransformation() else VisualTransformation.None,
                    )
                    if (req.hint != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            req.hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val t = if (req.secret) text else text.trim()
                    vm.input = null
                    if (t.isNotEmpty() && (req.secret || !t.contains('/'))) req.action(t)
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { vm.input = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HomeList(vm: MainVm) {
    val ctx = LocalContext.current
    val homeItems = remember(vm.volumes) {
        vm.volumes.map { HomeItem(it.first, it.second, true) } + listOf(
            HomeItem("Download", Paths.ROOT + "/Download", false),
            HomeItem("Android/data", Paths.ROOT + "/Android/data", false),
            HomeItem("Android/obb", Paths.ROOT + "/Android/obb", false),
        )
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(homeItems, key = { it.path }) { h ->
            val sub = remember(h.path) {
                if (h.storage) {
                    try {
                        val st = StatFs(h.path)
                        Formatter.formatShortFileSize(ctx, st.availableBytes) + " free of " +
                            Formatter.formatShortFileSize(ctx, st.totalBytes)
                    } catch (e: Exception) {
                        ""
                    }
                } else {
                    ""
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickableCompat { vm.open(h.path) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FolderGlyph(MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(h.title)
                    if (sub.isNotEmpty()) {
                        Text(
                            sub,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier =
    this.combinedClickable(onClick = onClick)

@Composable
private fun AccessCard(path: String, onGrantSaf: (String) -> Unit, onShizuku: () -> Unit) {
    val ctx = LocalContext.current
    val parts = path.removePrefix(Paths.ROOT + "/").split('/')
    val pkg = if (parts.size >= 3) parts[2] else null
    val grantRel = parts.take(3).joinToString("/")
    val tick by ShizukuHub.status.collectAsState()
    val installed = remember(tick) {
        try {
            ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            true
        } catch (e: Exception) {
            false
        }
    }
    val running = remember(tick) { ShizukuHub.running() }
    val granted = remember(tick) { ShizukuHub.granted() }
    val label = when {
        !installed -> "Get Shizuku"
        !running -> "Open Shizuku and start it"
        !granted -> "Allow Shizuku"
        else -> "Connecting…"
    }
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "${pkg ?: "This folder"} is locked",
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (Build.VERSION.SDK_INT >= 33) {
                "Android ${Build.VERSION.RELEASE} often blocks this. Shizuku is the reliable way; Grant access may work on some phones."
            } else {
                "Give Foldr access to this app's folder once. In the picker, tap 'Use this folder', then Allow."
            },
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        if (Build.VERSION.SDK_INT >= 33) {
            Button(onClick = onShizuku, modifier = Modifier.fillMaxWidth()) { Text("Shizuku: $label") }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { onGrantSaf(grantRel) }, modifier = Modifier.fillMaxWidth()) { Text("Grant access") }
        } else {
            Button(onClick = { onGrantSaf(grantRel) }, modifier = Modifier.fillMaxWidth()) { Text("Grant access") }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onShizuku, modifier = Modifier.fillMaxWidth()) { Text("Shizuku: $label") }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "If 'Use this folder' is greyed out on your phone, Shizuku opens every app folder at once (start it with Wireless debugging).",
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(e: FsEntry, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    val ctx = LocalContext.current
    val sub = remember(e) {
        val d = if (e.modified > 0) dateFmt.format(Date(e.modified)) else ""
        if (e.isDir) d else (if (d.isEmpty()) "" else "$d  ·  ") + Formatter.formatShortFileSize(ctx, e.size)
    }
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (e.isDir) FolderGlyph(MaterialTheme.colorScheme.primary) else FileGlyph(e.name)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) Text("✓", color = MaterialTheme.colorScheme.primary, fontSize = 18.sp)
    }
}

@Composable
private fun FolderGlyph(color: Color) {
    Canvas(Modifier.size(40.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color.copy(alpha = 0.7f),
            topLeft = Offset(w * 0.08f, h * 0.18f),
            size = Size(w * 0.40f, h * 0.2f),
            cornerRadius = CornerRadius(w * 0.06f),
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.28f),
            size = Size(w * 0.84f, h * 0.55f),
            cornerRadius = CornerRadius(w * 0.09f),
        )
    }
}

@Composable
private fun FileGlyph(name: String) {
    val ext = name.substringAfterLast('.', "").lowercase()
    val color = when (ext) {
        "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp" -> Color(0xFFD6336C)
        "mp4", "mkv", "webm", "mov", "avi", "3gp" -> Color(0xFFE03131)
        "mp3", "m4a", "wav", "flac", "ogg", "aac", "opus" -> Color(0xFFF76707)
        "zip", "rar", "7z", "tar", "gz" -> Color(0xFFF59F00)
        "apk", "xapk", "apks" -> Color(0xFF2F9E44)
        "pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx", "csv", "json", "xml" -> Color(0xFF1C7ED6)
        else -> Color(0xFF868E96)
    }
    val label = if (ext.isEmpty()) "FILE" else ext.take(4).uppercase()
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
fun PermissionScreen(onGrant: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Foldr", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                "Allow access to all files so Foldr can browse and manage your storage.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onGrant) { Text("Allow access") }
        }
    }
}
