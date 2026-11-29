package com.nikhil.foldr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: MainVm by viewModels()
    private var allFiles by mutableStateOf(false)
    private var safRel: String? = null

    private val safLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val rel = safRel
        if (uri != null && rel != null) {
            if (Saf.isValid(rel, uri)) {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                Saf.save(rel, uri)
                vm.refresh()
            } else {
                vm.message = "Android refused that folder. Tap Grant access again, or use Shizuku."
            }
        }
    }

    private val permsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allFiles = hasAll()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.openEvents.collect { viewFile(it) }
            }
        }
        setContent {
            FoldrTheme {
                if (allFiles) {
                    FoldrScreen(vm, onGrantSaf = { grantSaf(it) }, onShizuku = { shizukuAction() })
                } else {
                    PermissionScreen { requestAll() }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        allFiles = hasAll()
        ShizukuHub.tryBind()
        ShizukuHub.bump()
        if (allFiles && vm.path != null) vm.refresh()
    }

    private fun hasAll(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestAll() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            permsLauncher.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        }
    }

    private var safTries = 0

    private fun grantSaf(rel: String) {
        safRel = rel
        // alternate URI form on every tap: if the picker opens at the storage root, tap again
        safLauncher.launch(Saf.initialUri(rel, treeForm = safTries++ % 2 == 0))
    }

    private fun shizukuAction() {
        if (ShizukuHub.running()) {
            if (!ShizukuHub.granted()) ShizukuHub.request() else ShizukuHub.tryBind()
        } else {
            val i = packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
            if (i != null) {
                startActivity(i)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
            }
        }
    }

    private fun viewFile(f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
        } catch (e: Exception) {
            vm.message = "No app found to open this file"
        }
    }
}
