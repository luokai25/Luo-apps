package com.luo.apps

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.provider.CalendarContract
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

private val PlannerBg get() = LuoPalette.background
private val PlannerSilver get() = LuoPalette.text
private val PlannerMuted get() = LuoPalette.muted

private data class LuoTask(val id: String, val title: String, val detail: String, val due: Long, val priority: Int, val done: Boolean, val created: Long, val repeat: Int = 0)

internal object LuoPlannerDocumentBridge {
    const val EXTRA_TASK_TITLE = "com.luo.apps.planner.DOCUMENT_TASK_TITLE"
    const val EXTRA_TASK_DETAIL = "com.luo.apps.planner.DOCUMENT_TASK_DETAIL"
    const val EXTRA_TASK_DUE = "com.luo.apps.planner.DOCUMENT_TASK_DUE"
}

private class PlannerStore(context: Context) : SQLiteOpenHelper(context, "luo_planner.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tasks (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, detail TEXT NOT NULL, due INTEGER NOT NULL, priority INTEGER NOT NULL, done INTEGER NOT NULL, created INTEGER NOT NULL, repeat_rule INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX tasks_due_idx ON tasks(done, due)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE tasks ADD COLUMN repeat_rule INTEGER NOT NULL DEFAULT 0")
    }
    fun save(task: LuoTask) {
        val values = ContentValues().apply {
            put("id", task.id); put("title", task.title); put("detail", task.detail); put("due", task.due)
            put("priority", task.priority); put("done", if (task.done) 1 else 0); put("created", task.created); put("repeat_rule", task.repeat)
        }
        writableDatabase.insertWithOnConflict("tasks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun all(): List<LuoTask> {
        val result = mutableListOf<LuoTask>()
        readableDatabase.query("tasks", null, null, null, null, null, "done ASC, due ASC, priority DESC").use { c ->
            while (c.moveToNext()) result += LuoTask(c.getString(c.getColumnIndexOrThrow("id")), c.getString(c.getColumnIndexOrThrow("title")), c.getString(c.getColumnIndexOrThrow("detail")), c.getLong(c.getColumnIndexOrThrow("due")), c.getInt(c.getColumnIndexOrThrow("priority")), c.getInt(c.getColumnIndexOrThrow("done")) == 1, c.getLong(c.getColumnIndexOrThrow("created")), c.getInt(c.getColumnIndexOrThrow("repeat_rule")))
        }
        return result
    }
    fun delete(id: String) { writableDatabase.delete("tasks", "id=?", arrayOf(id)) }
}

class PlannerActivity : ComponentActivity() {
    private lateinit var store: PlannerStore
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = PlannerStore(this)
        if (savedInstanceState == null) {
            val suggestedTitle = intent.getStringExtra(LuoPlannerDocumentBridge.EXTRA_TASK_TITLE).orEmpty().trim()
            if (suggestedTitle.isNotBlank()) {
                val now = System.currentTimeMillis()
                store.save(LuoTask(
                    UUID.randomUUID().toString(),
                    suggestedTitle.take(120),
                    intent.getStringExtra(LuoPlannerDocumentBridge.EXTRA_TASK_DETAIL).orEmpty().take(1200),
                    intent.getLongExtra(LuoPlannerDocumentBridge.EXTRA_TASK_DUE, now + 24L * 60L * 60L * 1000L),
                    1,
                    false,
                    now
                ))
                intent.removeExtra(LuoPlannerDocumentBridge.EXTRA_TASK_TITLE)
                intent.removeExtra(LuoPlannerDocumentBridge.EXTRA_TASK_DETAIL)
                intent.removeExtra(LuoPlannerDocumentBridge.EXTRA_TASK_DUE)
                Toast.makeText(this, "Reminder added from Luo Scanner.", Toast.LENGTH_SHORT).show()
            }
        }
        setContent { MaterialTheme(colorScheme = darkColorScheme(background = PlannerBg, surface = LuoPalette.surface, primary = PlannerSilver)) { LuoPlannerScreen(store) { finish() } } }
    }
    override fun onDestroy() { if (::store.isInitialized) store.close(); super.onDestroy() }
}

@Composable
private fun LuoPlannerScreen(store: PlannerStore, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<LuoTask>>(emptyList()) }
    var filter by remember { mutableStateOf("TODAY") }
    var selectedDay by remember { mutableLongStateOf(dayStart(System.currentTimeMillis())) }
    var monthOffset by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var due by remember { mutableLongStateOf(dayStart(System.currentTimeMillis()) + 9 * 60 * 60 * 1000L) }
    var priority by remember { mutableIntStateOf(1) }
    var repeatRule by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var pendingDelete by remember { mutableStateOf<LuoTask?>(null) }
    var editingTask by remember { mutableStateOf<LuoTask?>(null) }

    LaunchedEffect(refresh) { tasks = withContext(Dispatchers.IO) { store.all() }; LuoPlannerWidgetProvider.refresh(context) }
    val today = dayStart(System.currentTimeMillis())
    // Advance by a calendar day, not a fixed 24 hours, so DST transitions don't shift task boundaries.
    val tomorrow = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
    val monthCalendar = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, monthOffset) }
    val monthYear = monthCalendar.get(Calendar.YEAR)
    val monthNumber = monthCalendar.get(Calendar.MONTH)
    val daysInMonth = monthCalendar.getActualMaximum(Calendar.DAY_OF_MONTH)
    val firstWeekdayOffset = monthCalendar.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY
    val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(monthCalendar.time)
    val filtered = tasks.filter { task ->
        when (filter) {
            "SELECTED" -> dayStart(task.due) == selectedDay
            "TODAY" -> !task.done && task.due >= today && task.due < tomorrow
            "UPCOMING" -> !task.done && task.due >= tomorrow
            "DONE" -> task.done
            else -> !task.done
        }
    }
    val dayTasks = tasks.filter { it.due >= today && it.due < tomorrow }
    val dayCompleted = dayTasks.count { it.done }
    val progress = if (dayTasks.isEmpty()) 0f else dayCompleted.toFloat() / dayTasks.size.toFloat()
    val dueToday = tasks.count { !it.done && it.due >= today && it.due < tomorrow }
    val overdue = tasks.count { !it.done && it.due < today }

    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBack, "Back", tint = PlannerSilver) }
                Column(Modifier.weight(1f)) {
                    Text("LUO PLANNER", color = PlannerSilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.4.sp)
                    Text(SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date()), color = PlannerMuted, fontSize = 11.sp)
                }
                IconButton(onClick = { editingTask = null; title = ""; detail = ""; due = dayStart(System.currentTimeMillis()) + 9 * 60 * 60 * 1000L; priority = 1; repeatRule = 0; showCreate = true }) { Icon(Icons.Rounded.Add, "Add task", tint = PlannerSilver) }
            }
            LuoGlassPanel(Modifier.fillMaxWidth(), radius = 24.dp) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Your day, in focus", color = PlannerSilver, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                            Text(tasks.count { !it.done }.toString() + " open tasks · " + overdue.toString() + " overdue", color = PlannerMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        Text((progress * 100).toInt().toString() + "%", color = PlannerSilver, fontSize = 25.sp, fontWeight = FontWeight.Light)
                    }
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 15.dp).height(7.dp), color = PlannerSilver, trackColor = LuoThemeColor(Color(0x33FFFFFF)))
                    Text(dayCompleted.toString() + " of " + dayTasks.size + " scheduled today completed · " + dueToday + " still due", color = PlannerMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
            CalendarMonthCard(
                monthTitle = monthTitle, year = monthYear, month = monthNumber, daysInMonth = daysInMonth,
                firstWeekdayOffset = firstWeekdayOffset, selectedDay = selectedDay, tasks = tasks,
                onSelectDay = { selectedDay = it; filter = "SELECTED" },
                onMonthChange = { monthOffset += it }
            )
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("SELECTED", "TODAY", "UPCOMING", "ALL", "DONE").forEach { key ->
                    FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(key.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 10.sp) })
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(filtered, key = { it.id }) { task ->
                    LuoGlassPanel(Modifier.fillMaxWidth(), radius = 18.dp, subtle = true) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = task.done, onCheckedChange = { checked ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        if (checked && task.repeat > 0) {
                                            store.save(task.copy(done = true))
                                            val next = nextPlannerOccurrence(task.due, task.repeat)
                                            store.save(task.copy(id = UUID.randomUUID().toString(), due = next, done = false, created = System.currentTimeMillis()))
                                        } else store.save(task.copy(done = checked))
                                    }
                                    refresh++
                                }
                            }, colors = CheckboxDefaults.colors(checkedColor = PlannerSilver, checkmarkColor = PlannerBg))
                            LuoGlassPressable(
                                onClick = {
                                    editingTask = task
                                    title = task.title
                                    detail = task.detail
                                    due = task.due
                                    priority = task.priority
                                    repeatRule = task.repeat
                                    showCreate = true
                                },
                                modifier = Modifier.weight(1f).padding(start = 6.dp).luoMotionGestures(
                                    onLongPress = {
                                        val shareText = listOf(
                                            task.title,
                                            task.detail,
                                            "Due: " + SimpleDateFormat("EEE, d MMM yyyy · h:mm a", Locale.getDefault()).format(Date(task.due)),
                                            "Priority: " + listOf("Low", "Normal", "High")[task.priority.coerceIn(0, 2)]
                                        ).filter { it.isNotBlank() }.joinToString("\n")
                                        if (!LuoShare.shareText(context, shareText, task.title, "Share planner task")) {
                                            Toast.makeText(context, "Couldn't share this task.", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(task.title, color = if (task.done) PlannerMuted else PlannerSilver, fontWeight = FontWeight.Medium)
                                if (task.detail.isNotBlank()) Text(task.detail, color = PlannerMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                                val dateLabel = when { task.due < today -> "Overdue · " + SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(task.due)); task.due < tomorrow -> "Today"; else -> SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(task.due)) }
                                Text(dateLabel + " · " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(task.due)) + " · " + listOf("Low", "Normal", "High")[task.priority.coerceIn(0, 2)] + " priority" + if (task.repeat > 0) " · " + listOf("", "Daily", "Weekly", "Monthly")[task.repeat.coerceIn(1, 3)] else "", color = PlannerMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
                                }
                            }
                            IconButton(onClick = {
                                val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                                    .putExtra(CalendarContract.Events.TITLE, task.title)
                                    .putExtra(CalendarContract.Events.DESCRIPTION, task.detail)
                                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, task.due)
                                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, task.due + 60 * 60 * 1000L)
                                runCatching { context.startActivity(intent) }.onFailure {
                                    Toast.makeText(context, "No calendar app is available.", Toast.LENGTH_SHORT).show()
                                }
                            }) { Icon(Icons.Rounded.Event, "Add to device calendar", tint = PlannerMuted) }
                            IconButton(onClick = { pendingDelete = task }) { Icon(Icons.Rounded.DeleteOutline, "Delete task", tint = PlannerMuted) }
                        }
                    }
                }
                if (filtered.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.EventAvailable, null, tint = PlannerMuted, modifier = Modifier.size(42.dp))
                        Text("Nothing scheduled here", color = PlannerMuted, modifier = Modifier.padding(top = 9.dp))
                        Text("Enjoy the space, or add something new.", color = PlannerMuted, fontSize = 11.sp)
                    }
                }
            }
        }
        FloatingActionButton(onClick = { editingTask = null; title = ""; detail = ""; due = dayStart(System.currentTimeMillis()) + 9 * 60 * 60 * 1000L; priority = 1; repeatRule = 0; showCreate = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp), containerColor = PlannerSilver, contentColor = PlannerBg) { Icon(Icons.Rounded.Add, "Add task") }
    }

    if (showCreate) AlertDialog(onDismissRequest = { showCreate = false; editingTask = null }, title = { Text(if (editingTask == null) "Create a task" else "Edit task") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text("What needs to get done?") }, singleLine = true)
            OutlinedTextField(detail, { detail = it }, label = { Text("Notes (optional)") }, minLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val calendar = Calendar.getInstance().apply { timeInMillis = due }
                    DatePickerDialog(context, { _, year, month, day ->
                        calendar.set(year, month, day, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), 0)
                        calendar.set(Calendar.MILLISECOND, 0); due = calendar.timeInMillis
                    }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH)).show()
                }, modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.CalendarMonth, null); Spacer(Modifier.width(5.dp)); Text(SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(due)), maxLines = 1) }
                OutlinedButton(onClick = {
                    val calendar = Calendar.getInstance().apply { timeInMillis = due }
                    TimePickerDialog(context, { _, hour, minute ->
                        calendar.set(Calendar.HOUR_OF_DAY, hour); calendar.set(Calendar.MINUTE, minute); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0); due = calendar.timeInMillis
                    }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), false).show()
                }, modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.Schedule, null); Spacer(Modifier.width(5.dp)); Text(SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(due)), maxLines = 1) }
            }
            Text("Repeat", color = PlannerMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("Never", "Daily", "Weekly", "Monthly").forEachIndexed { index, label ->
                    FilterChip(selected = repeatRule == index, onClick = { repeatRule = index }, label = { Text(label, fontSize = 10.sp) })
                }
            }
            Text("Priority", color = PlannerMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("Low", "Normal", "High").forEachIndexed { index, label -> FilterChip(selected = priority == index, onClick = { priority = index }, label = { Text(label) }) }
            }
        }
    }, confirmButton = {
        TextButton(onClick = {
            val clean = title.trim()
            if (clean.isNotEmpty()) scope.launch {
                val now = System.currentTimeMillis()
                val existing = editingTask
                withContext(Dispatchers.IO) {
                    store.save(if (existing == null) LuoTask(UUID.randomUUID().toString(), clean, detail.trim(), due, priority, false, now, repeatRule)
                    else existing.copy(title = clean, detail = detail.trim(), due = due, priority = priority, repeat = repeatRule))
                }
                title = ""; detail = ""; priority = 1; repeatRule = 0; due = dayStart(now) + 9 * 60 * 60 * 1000L; editingTask = null; showCreate = false; refresh++
            } else Toast.makeText(context, "Add a task title first", Toast.LENGTH_SHORT).show()
        }) { Text(if (editingTask == null) "Save task" else "Save changes") }
    }, dismissButton = { TextButton(onClick = { showCreate = false; editingTask = null }) { Text("Cancel") } })

    pendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete this task?") },
            text = { Text("\u0022" + task.title + "\u0022 will be permanently removed from your planner.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        withContext(Dispatchers.IO) { store.delete(task.id) }
                        refresh++
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Keep task") } }
        )
    }
}


@Composable
private fun CalendarMonthCard(
    monthTitle: String, year: Int, month: Int, daysInMonth: Int, firstWeekdayOffset: Int,
    selectedDay: Long, tasks: List<LuoTask>, onSelectDay: (Long) -> Unit, onMonthChange: (Int) -> Unit
) {
    val daysWithTasks = tasks.map { dayStart(it.due) }.toSet()
    LuoGlassPanel(Modifier.fillMaxWidth(), radius = 21.dp) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("CALENDAR", color = PlannerMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { onMonthChange(-1) }, modifier = Modifier.size(30.dp)) { Icon(Icons.Rounded.ChevronLeft, "Previous month", tint = PlannerSilver) }
                Text(monthTitle, color = PlannerSilver, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { onMonthChange(1) }, modifier = Modifier.size(30.dp)) { Icon(Icons.Rounded.ChevronRight, "Next month", tint = PlannerSilver) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 4.dp)) {
                listOf("S", "M", "T", "W", "T", "F", "S").forEach { day ->
                    Text(day, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = PlannerMuted, fontSize = 9.sp)
                }
            }
            for (week in 0 until 6) {
                Row(Modifier.fillMaxWidth()) {
                    for (column in 0 until 7) {
                        val number = week * 7 + column - firstWeekdayOffset + 1
                        if (number in 1..daysInMonth) {
                            val date = Calendar.getInstance().apply { set(year, month, number, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                            val day = dayStart(date)
                            val selected = day == selectedDay
                            val hasTasks = day in daysWithTasks
                            Box(Modifier.weight(1f).padding(2.dp).aspectRatio(1f).background(if (selected) PlannerSilver else Color.Transparent, CircleShape).clickable { onSelectDay(day) }, contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(number.toString(), color = if (selected) PlannerBg else PlannerSilver, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                    if (hasTasks) Box(Modifier.padding(top = 2.dp).size(3.dp).background(if (selected) PlannerBg else LuoThemeColor(Color(0xFFD6D8DD)), CircleShape))
                                }
                            }
                        } else Spacer(Modifier.weight(1f).padding(2.dp).aspectRatio(1f))
                    }
                }
            }
        }
    }
}

private fun dayStart(time: Long): Long = Calendar.getInstance().apply {
    timeInMillis = time
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis
