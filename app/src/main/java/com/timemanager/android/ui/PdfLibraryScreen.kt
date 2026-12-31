package com.timemanager.android.ui

import android.graphics.pdf.PdfRenderer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.timemanager.android.data.AppRepository
import com.timemanager.android.data.entity.PdfDocumentEntity
import kotlinx.coroutines.launch

/**
 * PDF Library — internal reader via android.graphics.pdf.PdfRenderer (API 21+).
 * No external reader required. SAF import, persisted URI permissions.
 */
@Composable
fun PdfLibraryScreen(repo: AppRepository, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var docs by remember { mutableStateOf<List<PdfDocumentEntity>>(emptyList()) }
    var openedPdfId by remember { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun reload() { scope.launch { docs = repo.listPdfs() } }
    LaunchedEffect(Unit) { reload() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    // Take persistable permission
                    ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // Validate PDF opens
                    val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
                    if (pfd != null) {
                        val renderer = PdfRenderer(pfd)
                        val pages = renderer.pageCount
                        renderer.close(); pfd.close()
                        if (pages == 0) throw IllegalArgumentException("PDF has no pages")
                    }
                    val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) c.getString(idx) else uri.lastPathSegment ?: "document.pdf"
                        } else uri.lastPathSegment ?: "document.pdf"
                    } ?: "document.pdf"
                    repo.addPdf(name, uri.toString(), 0L)
                    reload()
                } catch (e: Exception) { error = "Import failed: ${e.message}" }
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("PDF Library") }, navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }) },
        floatingActionButton = { FloatingActionButton(onClick = { picker.launch(arrayOf("application/pdf")) }) { Icon(Icons.Default.Add, "Import PDF") } }
    ) { padding ->
        val openId = openedPdfId
        if (openId != null) {
            PdfReaderScreen(
                repo = repo,
                pdfId = openId,
                initialPage = 1,
                onClose = { openedPdfId = null },
                onPageChanged = { scope.launch { repo.touchPdf(openId) } }
            )
        } else {
            Column(Modifier.padding(padding).padding(12.dp)) {
                Text("Internal PDF reader — no external app needed. Files stored via SAF; permissions are persisted.", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.height(8.dp))
                if (docs.isEmpty()) {
                    Card { Column(Modifier.padding(20.dp)) { Text("No PDFs yet"); Text("Import one to start reading offline.", style = MaterialTheme.typography.bodySmall) } }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(docs, key = { it.id }) { doc ->
                            PdfRow(doc, onOpen = { id -> openedPdfId = id; scope.launch { repo.touchPdf(id) } },
                                onDelete = { scope.launch { repo.deletePdf(doc.id); reload() } })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfRow(doc: PdfDocumentEntity, onOpen: (Long) -> Unit, onDelete: () -> Unit) {
    Card {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(doc.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text("Imported ${doc.importedAt.take(10)} · ${doc.uri.take(40)}…", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                doc.lastOpenedAt?.let { Text("Last opened ${it.take(10)}", style = MaterialTheme.typography.labelSmall) }
            }
            IconButton(onClick = { onOpen(doc.id) }) { Icon(Icons.Default.MenuBook, "Open") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Delete") }
        }
    }
}
