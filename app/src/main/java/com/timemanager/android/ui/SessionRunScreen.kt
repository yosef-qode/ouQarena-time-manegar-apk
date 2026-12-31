package com.timemanager.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.timemanager.android.data.AppRepository
import com.timemanager.android.data.entity.StudyRunEntity
import com.timemanager.android.data.entity.StudySessionEntity
import com.timemanager.android.data.finishStudyRun
import com.timemanager.android.data.pauseStudyRun
import com.timemanager.android.data.resumeStudyRun
import com.timemanager.android.data.pdfById
import com.timemanager.android.data.studyBookFor
import com.timemanager.android.data.studyRun
import com.timemanager.android.data.studySession
import com.timemanager.android.domain.PageRange
import com.timemanager.android.domain.StudyClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One sitting, running.
 *
 * The clock is read from the stored segment start, not from a counter, so the
 * remaining time is right after the app was closed, the phone slept, or the
 * process was killed. Leaving this screen does not stop the sitting; it keeps
 * counting and the study list offers "resume" until it is finished.
 */
@Composable
fun SessionRunScreen(
    repo: AppRepository,
    runId: Long,
    onBack: () -> Unit,
    onOpenBook: (Long, Int) -> Unit
) {
    val arabic = isArabicUi()
    val scope = rememberCoroutineScope()

    var run by remember { mutableStateOf<StudyRunEntity?>(null) }
    var session by remember { mutableStateOf<StudySessionEntity?>(null) }
    var bookId by remember { mutableStateOf<Long?>(null) }
    var bookPage by remember { mutableStateOf<Int?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var finishOutcome by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }

    suspend fun reload() {
        val loaded = repo.studyRun(runId)
        run = loaded
        session = loaded?.let { repo.studySession(it.sessionId) }
        session?.let { s ->
            val book = repo.studyBookFor(s.subject)
            bookId = book?.pdfId
            bookPage = book?.pdfId?.let { repo.pdfById(it)?.lastPage }
        }
    }

    LaunchedEffect(runId) { reload() }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val current = run
    val planned = current?.plannedSeconds ?: 0
    val studied = current?.let {
        StudyClock.studiedSeconds(it.accumulatedSeconds, it.segmentStartedAt, it.plannedSeconds, now)
    } ?: 0
    val paused = current != null && current.segmentStartedAt == null && current.outcome == StudyClock.OUTCOME_RUNNING
    val remaining = (planned - studied).coerceAtLeast(0)

    // Reaching the planned length ends the sitting on its own.
    LaunchedEffect(studied, planned, current?.outcome) {
        if (current != null && current.outcome == StudyClock.OUTCOME_RUNNING && planned > 0 && studied >= planned) {
            finishOutcome = StudyClock.OUTCOME_DONE
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(session?.subject ?: t(arabic, "Sitting", "جلسة")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, t(arabic, "Back", "رجوع"))
                    }
                }
            )
        }
    ) { padding ->
        if (current == null) {
            Column(Modifier.fillMaxSize().padding(padding).padding(24.dp)) {
                Text(t(arabic, "This sitting is no longer here.", "الجلسة دي مش موجودة خلاص."))
            }
            return@Scaffold
        }
        val active = current

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                session?.name.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))

            Box(contentAlignment = Alignment.Center) {
                val accent = MaterialTheme.colorScheme.primary
                val track = MaterialTheme.colorScheme.surfaceVariant
                Canvas(Modifier.size(240.dp)) {
                    val stroke = 14.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(
                        color = track,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                    val fraction = if (planned > 0) (studied.toFloat() / planned).coerceIn(0f, 1f) else 0f
                    if (fraction > 0f) {
                        drawArc(
                            color = accent,
                            startAngle = -90f,
                            sweepAngle = 360f * fraction,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        StudyClock.formatClock(remaining),
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum"
                        )
                    )
                    Text(
                        if (paused) t(arabic, "Paused", "متوقف")
                        else t(arabic, "left of ${StudyClock.formatClock(planned)}", "فاضل من ${StudyClock.formatClock(planned)}"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (paused) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                t(
                    arabic,
                    "Studied ${StudyClock.formatLength(studied)} of ${StudyClock.formatLength(planned)}",
                    "ذاكرت ${StudyClock.formatLength(studied)} من ${StudyClock.formatLength(planned)}"
                ),
                style = MaterialTheme.typography.bodyMedium
            )

            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (paused) {
                    Button(onClick = {
                        scope.launch { repo.resumeStudyRun(active); reload() }
                    }) { Text(t(arabic, "Resume", "كمّل")) }
                } else {
                    OutlinedButton(onClick = {
                        scope.launch { repo.pauseStudyRun(active); reload() }
                    }) { Text(t(arabic, "Pause", "إيقاف مؤقت")) }
                }
                Button(
                    onClick = {
                        val id = bookId
                        if (id != null) {
                            val page = PageRange.openingPage(session?.name.orEmpty(), bookPage)
                            onOpenBook(id, page)
                        }
                    },
                    enabled = bookId != null
                ) {
                    Text(t(arabic, "Open the book", "افتح الكتاب"))
                }
            }

            Spacer(Modifier.height(12.dp))
            TextButton(onClick = { finishOutcome = StudyClock.OUTCOME_PARTIAL }) {
                Text(t(arabic, "Finish early", "إنهاء بدري"))
            }

            if (bookId == null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    t(
                        arabic,
                        "No book is chosen for this subject yet. Pick one in the study screen.",
                        "مفيش كتاب متحدد للمادة دي. اختاره من شاشة المذاكرة."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    finishOutcome?.let { outcome ->
        val reached = studied
        AlertDialog(
            onDismissRequest = { finishOutcome = null },
            title = {
                Text(
                    if (outcome == StudyClock.OUTCOME_DONE) t(arabic, "Sitting finished", "الجلسة خلصت")
                    else t(arabic, "Finish this sitting?", "ننهي الجلسة؟")
                )
            },
            text = {
                Column {
                    Text(
                        t(
                            arabic,
                            "Studied ${StudyClock.formatLength(reached)} of ${StudyClock.formatLength(planned)}.",
                            "ذاكرت ${StudyClock.formatLength(reached)} من ${StudyClock.formatLength(planned)}."
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text(t(arabic, "What did you cover? (optional)", "وصلت لفين؟ (اختياري)")) },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = outcome
                    finishOutcome = null
                    scope.launch {
                        run?.let { target ->
                            repo.finishStudyRun(target, chosen, note.trim().ifEmpty { null })
                        }
                        onBack()
                    }
                }) { Text(t(arabic, "Save", "حفظ")) }
            },
            dismissButton = {
                if (outcome == StudyClock.OUTCOME_PARTIAL) {
                    TextButton(onClick = { finishOutcome = null }) {
                        Text(t(arabic, "Keep going", "كمّل"))
                    }
                }
            }
        )
    }
}
