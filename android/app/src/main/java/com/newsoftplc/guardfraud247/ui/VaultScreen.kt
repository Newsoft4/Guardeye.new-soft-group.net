package com.newsoftplc.guardfraud247.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.vault.VaultItem
import com.newsoftplc.guardfraud247.vault.VaultKind
import com.newsoftplc.guardfraud247.vault.VaultStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The secure vault (spec 3.5). While it is open the whole window is marked secure, so Android refuses
 * screenshots, screen recording, casting and the recent-apps preview.
 * Everything is drawn inside this one window: pop-up dialogs are separate windows and would not be covered.
 */
@Composable
fun VaultScreen(activity: MainActivity) {
    val context = LocalContext.current
    val unlocked by AppModel.vaultUnlocked.collectAsState()
    var noLock by remember { mutableStateOf(false) }

    if (!unlocked) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ScreenTitle(stringResource(R.string.tab_vault))
            Panel {
                Text(stringResource(R.string.vault_intro))
                Text(stringResource(R.string.vault_warning), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            }
            Button(
                onClick = {
                    authenticate(
                        activity, context.getString(R.string.auth_vault),
                        onSuccess = { AppModel.vaultUnlocked.value = true },
                        onUnavailable = { noLock = true },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.vault_unlock)) }
            if (noLock) {
                Panel(color = Palette.WarnBg, contentColor = OnTint) {
                    Text(stringResource(R.string.vault_needs_lock))
                    OutlinedButton(onClick = { openSettings(context, Settings.ACTION_SECURITY_SETTINGS) }) {
                        Text(stringResource(R.string.action_open_settings))
                    }
                }
            }
        }
        return
    }

    DisposableEffect(Unit) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    val store = remember { VaultStore(context) }
    var items by remember { mutableStateOf<List<VaultItem>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var writingNote by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<VaultItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var exportTo by remember { mutableStateOf<Pair<VaultItem, Uri>?>(null) }
    var exportItem by remember { mutableStateOf<VaultItem?>(null) }

    LaunchedEffect(reload) {
        items = withContext(Dispatchers.IO) { runCatching { store.items() }.getOrDefault(emptyList()) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        AppModel.pickerOpen = false
        pickedUri = uri
    }
    LaunchedEffect(pickedUri) {
        val uri = pickedUri ?: return@LaunchedEffect
        val ok = withContext(Dispatchers.IO) { runCatching { importFile(context, store, uri) }.getOrDefault(false) }
        message = context.getString(if (ok) R.string.vault_added else R.string.vault_add_failed)
        pickedUri = null
        reload++
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        AppModel.pickerOpen = false
        val item = exportItem
        if (uri != null && item != null) exportTo = item to uri
        exportItem = null
    }
    LaunchedEffect(exportTo) {
        val (item, uri) = exportTo ?: return@LaunchedEffect
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri)!!.use { it.write(store.read(item.id)) }
            }.isSuccess
        }
        message = context.getString(if (ok) R.string.vault_exported else R.string.vault_export_failed)
        exportTo = null
    }

    val open = viewing
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            writingNote -> NoteEditor(
                onSave = { title, text ->
                    store.add(title, VaultKind.NOTE, text.toByteArray(Charsets.UTF_8))
                    writingNote = false
                    reload++
                },
                onCancel = { writingNote = false },
            )

            open != null -> ItemViewer(
                store, open,
                onBack = { viewing = null },
                onDelete = { store.delete(open.id); viewing = null; reload++ },
                onExport = {
                    exportItem = open
                    AppModel.pickerOpen = true
                    exporter.launch(open.name)
                },
            )

            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { ScreenTitle(stringResource(R.string.tab_vault)) }
                    OutlinedButton(onClick = { AppModel.vaultUnlocked.value = false }) { Text(stringResource(R.string.vault_lock)) }
                }
                Text(stringResource(R.string.vault_protected), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                message?.let { Panel(color = MaterialTheme.colorScheme.surfaceVariant) { Text(it) } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { message = null; writingNote = true }) { Text(stringResource(R.string.vault_new_note)) }
                    Button(onClick = {
                        message = null
                        AppModel.pickerOpen = true
                        picker.launch(arrayOf("*/*"))
                    }) { Text(stringResource(R.string.vault_add_file)) }
                }
                if (items.isEmpty()) Panel { Text(stringResource(R.string.vault_empty)) }
                for (item in items) {
                    Surface(
                        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().clickable { message = null; viewing = item },
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(
                                    when (item.kind) {
                                        VaultKind.NOTE -> R.string.vault_kind_note
                                        VaultKind.PHOTO -> R.string.vault_kind_photo
                                        VaultKind.DOCUMENT -> R.string.vault_kind_document
                                    }
                                ),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
                Text(stringResource(R.string.vault_warning), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
}

@Composable
private fun NoteEditor(onSave: (String, String) -> Unit, onCancel: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    ScreenTitle(stringResource(R.string.vault_new_note))
    OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.vault_note_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.vault_note_text)) }, minLines = 6, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onSave(title, text) }, enabled = text.isNotBlank() || title.isNotBlank()) { Text(stringResource(R.string.save)) }
        OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun ItemViewer(store: VaultStore, item: VaultItem, onBack: () -> Unit, onDelete: () -> Unit, onExport: () -> Unit) {
    var note by remember(item.id) { mutableStateOf<String?>(null) }
    var photo by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = store.read(item.id)
                when (item.kind) {
                    VaultKind.NOTE -> note = String(bytes, Charsets.UTF_8)
                    VaultKind.PHOTO -> photo = decodeScaled(bytes)
                    VaultKind.DOCUMENT -> {}
                }
            }
        }
    }

    OutlinedButton(onClick = onBack) { Text(stringResource(R.string.back)) }
    ScreenTitle(item.name)
    when (item.kind) {
        VaultKind.NOTE -> Panel { Text(note ?: "") }
        VaultKind.PHOTO -> photo?.let {
            Image(it.asImageBitmap(), contentDescription = item.name, modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp))
        }
        VaultKind.DOCUMENT -> Panel { Text(stringResource(R.string.vault_document_note)) }
    }
    if (item.kind != VaultKind.NOTE) {
        OutlinedButton(onClick = onExport) { Text(stringResource(R.string.vault_export)) }
        Text(stringResource(R.string.vault_export_warning), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
    }
    if (confirmDelete) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onDelete) { Text(stringResource(R.string.vault_delete_confirm)) }
            OutlinedButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
        }
    } else {
        OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.vault_delete)) }
    }
}

private fun decodeScaled(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Copies a file the owner picked into the vault. The original stays where it was. */
private fun importFile(context: Context, store: VaultStore, uri: Uri): Boolean {
    val cr = context.contentResolver
    var name = "File"
    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
    }
    val bytes = cr.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > VaultStore.MAX_BYTES) return false
        }
        out.toByteArray()
    } ?: return false
    val kind = if (cr.getType(uri)?.startsWith("image/") == true) VaultKind.PHOTO else VaultKind.DOCUMENT
    store.add(name, kind, bytes)
    return true
}
