package com.timemanager.android.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.timemanager.android.data.AppRepository
import com.timemanager.android.data.entity.PdfDocumentEntity
import com.timemanager.android.data.setPdfPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The book, inside the app: the framework PDF renderer, no external reader.
 *
 * [initialPage] is where the sitting's plan says to start, or the page he last
 * reached; [onPageChanged] lets the caller remember it per subject.
 */
@Composable
fun PdfReaderScreen(
    repo: AppRepository,
    pdfId: Long,
    initialPage: Int,
    onClose: () -> Unit,
    onPageChanged: ((Int) -> Unit)? = null
) {
    val arabic = isArabicUi()
    val context = LocalContext.current

    var document by remember { mutableStateOf<PdfDocumentEntity?>(null) }
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
    var fileDescriptor by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var pageCount by remember { mutableStateOf(0) }
    var pageIndex by remember { mutableStateOf(0) }
    var zoom by remember { mutableStateOf(1f) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pdfId) {
        document = repo.db.pdfDao().getById(pdfId)
        try {
            val uri = android.net.Uri.parse(document?.uri ?: return@LaunchedEffect)
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            fileDescriptor = pfd
            val opened = pfd?.let { PdfRenderer(it) }
            renderer = opened
            pageCount = opened?.pageCount ?: 0
            if (pageCount == 0) failure = t(arabic, "This PDF has no pages.", "الملف ده مفيهوش صفحات.")
            pageIndex = (initialPage - 1).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        } catch (e: Exception) {
            failure = t(arabic, "Could not open the PDF: ${e.message}", "مش قادر أفتح الملف: ${e.message}")
        }
    }

    DisposableEffect(pdfId) {
        onDispose {
            runCatching { renderer?.close() }
            runCatching { fileDescriptor?.close() }
        }
    }

    LaunchedEffect(pageIndex, zoom, renderer) {
        val open = renderer ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) { renderPage(open, pageIndex, zoom) }
        if (pageCount > 0) {
            repo.setPdfPage(pdfId, pageIndex + 1)
            onPageChanged?.invoke(pageIndex + 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        document?.displayName ?: t(arabic, "Book", "الكتاب"),
                        maxLines = 1
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.ArrowBack, t(arabic, "Back", "رجوع"))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { zoom = (zoom - 0.5f).coerceAtLeast(1f) },
                        enabled = zoom > 1f
                    ) { Icon(Icons.Default.Remove, t(arabic, "Smaller", "أصغر")) }
                    IconButton(
                        onClick = { zoom = (zoom + 0.5f).coerceAtMost(3f) },
                        enabled = zoom < 3f
                    ) { Icon(Icons.Default.Add, t(arabic, "Bigger", "أكبر")) }
                }
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = { if (pageIndex > 0) pageIndex-- },
                    enabled = pageIndex > 0
                ) {
                    Icon(Icons.Default.ChevronLeft, null)
                    Text(t(arabic, "Previous", "السابق"))
                }
                Text(
                    t(
                        arabic,
                        "Page ${pageIndex + 1} of $pageCount",
                        "صفحة ${pageIndex + 1} من $pageCount"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 14.dp)
                )
                TextButton(
                    onClick = { if (pageIndex + 1 < pageCount) pageIndex++ },
                    enabled = pageIndex + 1 < pageCount
                ) {
                    Text(t(arabic, "Next", "التالي"))
                    Icon(Icons.Default.ChevronRight, null)
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            failure?.let {
                Text(
                    it,
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            bitmap?.let { image ->
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = t(arabic, "Page", "صفحة"),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun renderPage(renderer: PdfRenderer, index: Int, zoom: Float): Bitmap? {
    if (index < 0 || index >= renderer.pageCount) return null
    return try {
        renderer.openPage(index).use { page ->
            val targetWidth = (page.width * 1.5f * zoom).toInt().coerceIn(320, 2400)
            val scale = targetWidth.toFloat() / page.width
            val height = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(targetWidth, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    } catch (_: Exception) {
        null
    }
}
