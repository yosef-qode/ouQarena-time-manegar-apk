package com.timemanager.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.timemanager.android.data.AppRepository
import com.timemanager.android.data.StudyDay
import com.timemanager.android.data.StudyHistoryRow
import com.timemanager.android.data.StudyImportOutcome
import com.timemanager.android.data.StudyRow
import com.timemanager.android.data.clearStudyPlan
import com.timemanager.android.data.importStudyPlan
import com.timemanager.android.data.setSubjectBook
import com.timemanager.android.data.skipStudySession
import com.timemanager.android.data.startStudyRun
import com.timemanager.android.data.studyDay
import com.timemanager.android.data.studyHistory
import com.timemanager.android.data.studySubjectsWithBooks
import com.timemanager.android.domain.PageRange
import com.timemanager.android.domain.SessionStatus
import com.timemanager.android.domain.StudyClock
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * The exam-period screen: what is planned for a day, whether it is done, and
 * the one action that moves it forward.
 *
 * The list is a day, so it reads as a timeline: the time is the gutter, the
 * subject is the line, the sitting's own name carries the page range.
 */
@Composable
fun StudyScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onOpenRun: (Long) -> Unit,
    onOpenBook: (Long, Int) -> Unit
) {
    val arabic = isArabicUi()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var day by remember { mutableStateOf(LocalDate.now()) }
    var data by remember { mutableStateOf<StudyDay?>(null) }
    var subjects by remember { mutableStateOf<List<Pair<String, com.timemanager.android.data.entity.SubjectBookEntity?>>>(emptyList()) }
    var history by remember { mutableStateOf<List<StudyHistoryRow>>(emptyList()) }
    var pdfNames by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var pdfLastPages by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var importOutcome by remember { mutableStateOf<StudyImportOutcome?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var pendingSubject by remember { mutableStateOf<String?>(null) }
    var showClearPlan by remember { mutableStateOf(false) }

    suspend fun reload() {
        data = repo.studyDay(day)
        subjects = repo.studySubjectsWithBooks()
        history = repo.studyHistory(10)
        val pdfs = repo.listPdfs()
        pdfNames = pdfs.associate { it.id to it.displayName }
        pdfLastPages = pdfs.mapNotNull { doc -> doc.lastPage?.let { doc.id to it } }.toMap()
    }

    LaunchedEffect(day) { reload() }

    val planPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            working = true
            error = null
            try {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                importOutcome = repo.importStudyPlan(text, displayName(context, uri))
                reload()
            } catch (e: Exception) {
                error = t(arabic, "Could not read the file: ${e.message}", "مش قادر أقرا الملف: ${e.message}")
            } finally {
                working = false
            }
        }
    }

    val bookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val subject = pendingSubject
        pendingSubject = null
        if (uri != null && subject != null) scope.launch {
            error = null
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                val pdfId = repo.addPdf(displayName(context, uri), uri.toString(), 0L)
                repo.setSubjectBook(subject, pdfId)
                reload()
            } catch (e: Exception) {
                error = t(arabic, "Could not add the book: ${e.message}", "مش قادر أضيف الكتاب: ${e.message}")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t(arabic, "Study", "المذاكرة")) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(t(arabic, "Back", "رجوع")) }
                },
                actions = {
                    IconButton(onClick = {
                        planPicker.launch(
                            arrayOf("application/json", "text/plain", "application/octet-stream")
                        )
                    }) { Icon(Icons.Default.FileOpen, t(arabic, "Import plan", "استيراد الخطة")) }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            item {
                DayHeader(
                    day = day,
                    data = data,
                    arabic = arabic,
                    onPrevious = { day = day.minusDays(1) },
                    onNext = { day = day.plusDays(1) },
                    onToday = { day = LocalDate.now() }
                )
            }

            if (working) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(t(arabic, "Reading the plan…", "بيقرا الخطة…"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            error?.let { message ->
                item {
                    Text(
                        message,
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            val rows = data?.rows.orEmpty()
            if (!working && rows.isEmpty()) {
                item {
                    EmptyDay(
                        arabic = arabic,
                        onImport = {
                            planPicker.launch(
                                arrayOf("application/json", "text/plain", "application/octet-stream")
                            )
                        }
                    )
                }
            } else {
                items(rows, key = { it.session.id }) { row ->
                    SessionRow(
                        row = row,
                        arabic = arabic,
                        onStart = {
                            scope.launch {
                                val runId = repo.startStudyRun(row.session, day)
                                reload()
                                onOpenRun(runId)
                            }
                        },
                        onContinue = { row.run?.let { onOpenRun(it.id) } },
                        onSkip = { scope.launch { repo.skipStudySession(row.session, day); reload() } },
                        onOpenBook = { pdfId, page -> onOpenBook(pdfId, page) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }

            if (subjects.isNotEmpty()) {
                item { SectionHeader(t(arabic, "Books", "الكتب")) }
                items(subjects, key = { "book-" + it.first }) { (subject, book) ->
                    BookRow(
                        subject = subject,
                        bookName = book?.pdfId?.let { id -> pdfNames[id] },
                        arabic = arabic,
                        onPick = { pendingSubject = subject; bookPicker.launch(arrayOf("application/pdf")) },
                        onOpen = { book?.pdfId?.let { id -> onOpenBook(id, pdfLastPages[id] ?: 1) } }
                    )
                }
            }

            if (history.isNotEmpty()) {
                item { SectionHeader(t(arabic, "Recent sittings", "آخر الجلسات")) }
                items(history.size) { index ->
                    HistoryRow(history[index], arabic)
                }
            }

            if ((data?.rows?.isNotEmpty() == true) || subjects.isNotEmpty()) {
                item {
                    TextButton(
                        onClick = { showClearPlan = true },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
                    ) {
                        Text(t(arabic, "Clear the imported plan", "مسح الخطة المستوردة"))
                    }
                }
            }
        }
    }

    importOutcome?.let { outcome ->
        ImportResultDialog(outcome, arabic) { importOutcome = null }
    }

    if (showClearPlan) {
        AlertDialog(
            onDismissRequest = { showClearPlan = false },
            title = { Text(t(arabic, "Clear the plan?", "نمسح الخطة؟")) },
            text = {
                Text(
                    t(
                        arabic,
                        "The sittings and their runs are removed. Books you picked stay.",
                        "الجلسات وسجلاتها هتتشال. الكتب اللي اخترتها هتفضل."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearPlan = false
                    scope.launch { repo.clearStudyPlan(); reload() }
                }) { Text(t(arabic, "Clear", "امسح")) }
            },
            dismissButton = {
                TextButton(onClick = { showClearPlan = false }) { Text(t(arabic, "Cancel", "إلغاء")) }
            }
        )
    }
}

@Composable
private fun DayHeader(
    day: LocalDate,
    data: StudyDay?,
    arabic: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit
) {
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dayLabel(day, arabic), style = MaterialTheme.typography.titleLarge)
                Text(
                    when {
                        data == null -> t(arabic, "Loading…", "بيحمّل…")
                        data.isEmpty -> t(arabic, "Nothing planned", "مفيش حاجة متخططة")
                        else -> t(
                            arabic,
                            "${data.rows.size} sittings · ${StudyClock.formatLength(data.plannedSeconds)}",
                            "${data.rows.size} جلسات · ${StudyClock.formatLength(data.plannedSeconds)}"
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onPrevious) {
                Icon(Icons.Default.ChevronLeft, t(arabic, "Previous day", "اليوم اللي فات"))
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Default.ChevronRight, t(arabic, "Next day", "اليوم اللي بعده"))
            }
        }
        if (day != LocalDate.now()) {
            TextButton(onClick = onToday, contentPadding = PaddingValues(0.dp)) {
                Text(t(arabic, "Back to today", "ارجع لليوم"))
            }
        }
        val planned = data?.plannedSeconds ?: 0
        val studied = data?.studiedSeconds ?: 0
        if (planned > 0) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (studied.toFloat() / planned).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                t(
                    arabic,
                    "${StudyClock.formatLength(studied)} studied of ${StudyClock.formatLength(planned)}",
                    "ذاكرت ${StudyClock.formatLength(studied)} من ${StudyClock.formatLength(planned)}"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EmptyDay(arabic: Boolean, onImport: () -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Text(
            t(arabic, "No sittings on this day", "مفيش جلسات في اليوم ده"),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(6.dp))
        Text(
            t(
                arabic,
                "Import the plan file the desktop app uses. Every sitting brings its date, " +
                    "its start time, its subject and the book it opens.",
                "استورد ملف الخطة اللي بيستخدمه برنامج الكمبيوتر. كل جلسة بتيجي بتاريخها ووقتها " +
                    "ومادتها والكتاب اللي تفتحه."
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onImport) {
            Text(t(arabic, "Import the plan", "استورد الخطة"))
        }
    }
}

@Composable
private fun SessionRow(
    row: StudyRow,
    arabic: Boolean,
    onStart: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit,
    onOpenBook: (Long, Int) -> Unit
) {
    val session = row.session
    val isRunning = row.run?.outcome == "RUNNING"
    val book = row.book
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.width(64.dp)) {
            Text(session.startTime, style = MaterialTheme.typography.titleMedium)
            Text(
                StudyClock.formatLength(row.plannedSeconds),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(session.subject, style = MaterialTheme.typography.titleSmall)
            Text(
                session.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                statusLabel(row, arabic),
                style = MaterialTheme.typography.labelSmall,
                color = when (row.status) {
                    SessionStatus.DUE -> MaterialTheme.colorScheme.primary
                    SessionStatus.MISSED -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            when {
                isRunning -> Button(onClick = onContinue) {
                    Text(t(arabic, "Resume", "كمّل"))
                }
                row.status == SessionStatus.DONE || row.status == SessionStatus.SKIPPED -> {
                    if (book != null) {
                        TextButton(onClick = { onOpenBook(book.id, book.lastPage ?: PageRange.openingPage(session.name, null)) }) {
                            Text(t(arabic, "Book", "الكتاب"))
                        }
                    }
                }
                else -> Column(horizontalAlignment = Alignment.End) {
                    Button(onClick = onStart) { Text(t(arabic, "Start", "ابدأ")) }
                    TextButton(onClick = onSkip) {
                        Text(t(arabic, "Skip", "تخطي"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

private fun statusLabel(row: StudyRow, arabic: Boolean): String = when (row.status) {
    SessionStatus.UPCOMING -> t(arabic, "Not started", "لسه ما بدأتش")
    SessionStatus.DUE -> t(arabic, "Due now", "وقتها دلوقتي")
    SessionStatus.DONE -> t(
        arabic,
        "Done · ${StudyClock.formatLength(row.studiedSeconds)}",
        "خلصت · ${StudyClock.formatLength(row.studiedSeconds)}"
    )
    SessionStatus.PARTIAL -> t(
        arabic,
        "Partly · ${StudyClock.formatLength(row.studiedSeconds)} of ${StudyClock.formatLength(row.plannedSeconds)}",
        "جزئية · ${StudyClock.formatLength(row.studiedSeconds)} من ${StudyClock.formatLength(row.plannedSeconds)}"
    )
    SessionStatus.SKIPPED -> t(arabic, "Skipped", "متخطية")
    SessionStatus.MISSED -> t(arabic, "Missed", "فاتت")
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall
    )
}

@Composable
private fun BookRow(
    subject: String,
    bookName: String?,
    arabic: Boolean,
    onPick: () -> Unit,
    onOpen: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(subject, style = MaterialTheme.typography.bodyLarge)
            Text(
                bookName ?: t(arabic, "No book chosen", "مفيش كتاب متحدد"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (bookName != null) {
            TextButton(onClick = onOpen) { Text(t(arabic, "Open", "افتح")) }
        }
        TextButton(onClick = onPick) {
            Text(
                if (bookName == null) t(arabic, "Choose", "اختار")
                else t(arabic, "Change", "غيّر")
            )
        }
    }
}

@Composable
private fun HistoryRow(row: StudyHistoryRow, arabic: Boolean) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
        Row {
            Text(
                shortDayLabel(row.day, arabic),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(80.dp)
            )
            Text(row.subject, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                t(
                    arabic,
                    "${StudyClock.formatLength(row.studiedSeconds)} / ${StudyClock.formatLength(row.plannedSeconds)}",
                    "${StudyClock.formatLength(row.studiedSeconds)} / ${StudyClock.formatLength(row.plannedSeconds)}"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        row.note?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 80.dp)
            )
        }
    }
}

@Composable
private fun ImportResultDialog(outcome: StudyImportOutcome, arabic: Boolean, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(
                if (outcome.ok) t(arabic, "Plan imported", "الخطة اتستوردت")
                else t(arabic, "Nothing was imported", "مفيش حاجة اتستوردت")
            )
        },
        text = {
            Column {
                Text(
                    t(
                        arabic,
                        "${outcome.imported} sittings added" +
                            (if (outcome.duplicates > 0) ", ${outcome.duplicates} already there" else "") +
                            (if (outcome.linkedBooks > 0) ", ${outcome.linkedBooks} books linked" else ""),
                        "${outcome.imported} جلسة اتضافت" +
                            (if (outcome.duplicates > 0) "، ${outcome.duplicates} كانت موجودة" else "") +
                            (if (outcome.linkedBooks > 0) "، ${outcome.linkedBooks} كتاب اتربط" else "")
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (outcome.problems.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        t(arabic, "Entries the importer refused:", "إدخالات الملف رفضها المستورد:"),
                        style = MaterialTheme.typography.bodySmall
                    )
                    outcome.problems.forEach { problem ->
                        Text(
                            "• ${if (problem.index > 0) "${problem.index}. ${problem.name}: " else ""}${problem.reason(arabic)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (outcome.overlaps.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        t(arabic, "Worth checking:", "يستاهل تراجع:"),
                        style = MaterialTheme.typography.bodySmall
                    )
                    outcome.overlaps.forEach {
                        Text("• $it", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(t(arabic, "OK", "تمام")) } }
    )
}

private fun displayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) {
                cursor.getString(index)?.let { return it }
            }
        }
    }
    return uri.lastPathSegment ?: "document"
}
