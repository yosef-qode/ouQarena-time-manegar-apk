package com.timemanager.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.timemanager.android.data.AppRepository
import kotlinx.coroutines.launch

@Composable
fun SchedulesScreen(vm: AppViewModel, repo: AppRepository, onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val state by vm.dashboard.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }

    // Pick a JSON or CSV timetable written once, apply it to the rules it names.
    val launcherImport = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                val plan = repo.applyScheduleImport(text, uri.lastPathSegment ?: "")
                val names = plan.updates.joinToString(", ") { it.first.name }
                status = when {
                    plan.count == 0 -> "No rule matched" +
                        if (plan.unmatched.isNotEmpty()) ": ${plan.unmatched.joinToString(", ")}" else ""
                    plan.unmatched.isEmpty() -> "Schedule applied to ${plan.count} rule(s): $names ✓"
                    else -> "Applied to ${plan.count} rule(s): $names · not found: ${plan.unmatched.joinToString(", ")}"
                }
                vm.refresh()
            } catch (e: Exception) {
                status = "Import failed: ${e.message}"
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Schedules") }, navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }) }) { padding ->
        LazyColumn(Modifier.padding(padding).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Card {
                    Column(Modifier.padding(12.dp)) {
                        Text("Weekly & One-time Schedules", style = MaterialTheme.typography.titleMedium)
                        Text("• Weekly: set days (Mon–Sun) and time window (e.g. 08:00–22:00, overnight 22:00–02:00 handled).\n• One-time: create a rule and toggle Enabled for the date you need; or keep a single weekly window for the exam period.", style = MaterialTheme.typography.bodySmall)
                        Text("Overlapping schedules: if any window covers 'now', the rule is active. Device reboot and time-zone changes are handled via BOOT_COMPLETED + TIMEZONE_CHANGED receivers that reschedule midnight resets.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(12.dp)) {
                        Text("Import a ready-made schedule", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "CSV, one row per window (rule may be * for every rule):\n" +
                                "rule,day,start,end\n" +
                                "Instagram,MON,08:00,12:00\n" +
                                "YouTube,WED,18:00,22:00\n\n" +
                                "Or JSON: {\"rules\": {\"Instagram\": {\"days\": [\"MON\"], " +
                                "\"windows\": [[\"08:00\",\"12:00\"]]}}}\n\n" +
                                "Days: MON..SUN, WEEKDAYS, WEEKENDS, EVERYDAY, or Arabic day names. " +
                                "Several windows a day are allowed; a window may cross midnight. " +
                                "Names match the rule name, package or domain, and unknown names are skipped.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                launcherImport.launch(
                                    arrayOf("application/json", "text/csv", "text/comma-separated-values", "text/plain")
                                )
                            }) { Text("Import schedule (SAF)") }
                        }
                        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            items(state.rules) { rs ->
                Card {
                    Column(Modifier.padding(12.dp)) {
                        Text(rs.rule.name, style = MaterialTheme.typography.titleSmall)
                        Text(rs.rule.schedule?.let { com.timemanager.android.domain.ScheduleImport.describe(it) } ?: "Always active", style = MaterialTheme.typography.bodySmall)
                        Text("State: ${rs.stateText} · ${rs.remainingToday?.let { com.timemanager.android.domain.TimeUtils.formatDuration(it) + " left"} ?: "No daily cap"}", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onEdit(rs.rule.id ?: -1) }) { Text("Edit rule →") }
                    }
                }
            }
        }
    }
}
