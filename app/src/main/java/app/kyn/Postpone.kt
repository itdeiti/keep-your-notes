package app.kyn

import android.app.DatePickerDialog
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Postpone a reminder or make its task recurring, from the notification. The new time is written to the task line. */
object Postpone {
    private val DAY = Regex("""(📅|⏳) ?(\d{4}-\d{2}-\d{2})""")

    fun inHours(h: Long, now: LocalDateTime = LocalDateTime.now()): LocalDateTime =
        now.plusHours(h).truncatedTo(ChronoUnit.MINUTES)

    /**
     * The line(s) that replace the open task [line] when its reminder moves to [at].
     * For a recurring task only this occurrence moves: it becomes a single task and the next one is added
     * above it, so the series keeps its days and time. Rules with "when done" count from the tick anyway
     * and must not start the next occurrence early, so there the task itself moves.
     */
    fun lines(line: String, at: LocalDateTime, today: LocalDate = LocalDate.now()): List<String> {
        val series = Recurrence.of(line)?.whenDone == false
        val next = if (series) Recurrence.nextLine(line, today)?.takeIf { it != line } else null
        if (next == null) return listOf(move(line, at))
        val single = line.replace(Regex("""\s*""" + Recurrence.RULE.pattern), " ").trimEnd()
        return listOf(next, move(single, at))
    }

    /** ⏰ becomes [at]; 📅 and ⏳ follow only if they would lie before it (a later due date stays). */
    private fun move(line: String, at: LocalDateTime): String {
        val date = at.toLocalDate()
        val remind = "⏰ $date ${at.toLocalTime().truncatedTo(ChronoUnit.MINUTES)}"
        val old = Tasks.REMIND.find(line)
        val due = Tasks.DUE.find(line)
        val l = when {
            old != null -> line.replaceRange(old.range, remind)
            due != null -> line.replaceRange(due.range, due.value + " " + remind)
            else -> line.trimEnd() + " " + remind
        }
        return DAY.replace(l) { m ->
            val d = runCatching { LocalDate.parse(m.groupValues[2]) }.getOrNull()
            if (d != null && d < date) "${m.groupValues[1]} $date" else m.value
        }
    }

    /** [line] with the 🔁 [rule], or without one (null). */
    fun withRule(line: String, rule: String?): String = Markdown.setRecurrence(TextFieldValue(line), rule).text

    /** Time of day of the reminder in [line], else the default time from the settings. */
    fun timeOf(ctx: Context, line: String): LocalTime {
        fun parse(s: String?) = s?.let { runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull() }
        return parse(Tasks.REMIND.find(line)?.groupValues?.get(2)) ?: parse(Prefs.load(ctx).defaultTime) ?: LocalTime.of(9, 0)
    }

    fun label(ctx: Context, at: LocalDateTime): String {
        val time = Dates.time(ctx, at.toLocalTime())
        return if (at.toLocalDate() == LocalDate.now()) time else Dates.weekdayDate(ctx, at.toLocalDate()) + " " + time
    }

    suspend fun postpone(ctx: Context, id: Int, path: String, line: String, at: LocalDateTime) {
        val ok = change(ctx, path, line, R.string.commit_postponed, onWritten = {
            NotificationManagerCompat.from(ctx).cancel(id)
            toast(ctx, ctx.getString(R.string.reminder_postponed, label(ctx, at)))
        }) { lines(line, at) }
        if (!ok) toast(ctx, ctx.getString(R.string.reminder_change_failed))
    }

    suspend fun repeat(ctx: Context, id: Int, path: String, line: String, rule: String?) {
        val new = withRule(line, rule)
        if (new == line) return
        val ok = change(ctx, path, line, R.string.commit_repeat, onWritten = {
            // the task is still due: show it again (silently) with buttons that know the changed line
            NotificationManagerCompat.from(ctx).cancel(id)
            Reminders.notify(ctx, "$path|$new".hashCode(), path, new, Markdown.stripTaskMeta(new.substringAfter("] ")), silent = true)
            val label = Recurrence.of(new)?.label(ctx.resources)
            toast(ctx, if (label != null) ctx.getString(R.string.reminder_repeats, label) else ctx.getString(R.string.reminder_repeats_not))
        }) { listOf(new) }
        if (!ok) toast(ctx, ctx.getString(R.string.reminder_change_failed))
    }

    /** False if the task line is no longer in the note (edited or ticked meanwhile) or could not be written. */
    private suspend fun change(
        ctx: Context, path: String, line: String, commit: Int, onWritten: suspend () -> Unit, new: () -> List<String>,
    ): Boolean {
        val ok = runCatching {
            Reminders.rewrite(ctx, path, line) { text, i ->
                val all = text.split("\n").toMutableList()
                val cr = if (all[i].endsWith("\r")) "\r" else ""
                all.removeAt(i)
                all.addAll(i, new().map { it + cr })
                all.joinToString("\n")
            }
        }.getOrDefault(false)
        if (!ok) return false
        onWritten()
        Reminders.afterRewrite(ctx, ctx.getString(commit, Markdown.stripTaskMeta(line.substringAfter("] "))))
        return true
    }

    private suspend fun toast(ctx: Context, s: String) =
        withContext(Dispatchers.Main) { Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show() }

    private fun Intent.task(id: Int, path: String, line: String) =
        putExtra("id", id).putExtra("path", path).putExtra("line", line)

    /** "In 1 hour" button: no dialog. */
    fun hourIntent(ctx: Context, id: Int, path: String, line: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, id, Intent(ctx, PostponeReceiver::class.java).setAction("postpone/$id").task(id, path, line),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** "Change …" button: [PostponeActivity]. */
    fun dialogIntent(ctx: Context, id: Int, path: String, line: String): PendingIntent = PendingIntent.getActivity(
        ctx, id,
        Intent(ctx, PostponeActivity::class.java).setAction("change/$id").task(id, path, line)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class PostponeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val path = i.getStringExtra("path") ?: return
        val line = i.getStringExtra("line") ?: return
        val app = ctx.applicationContext
        val pr = goAsync()
        App.scope.launch {
            try { Postpone.postpone(app, i.getIntExtra("id", 0), path, line, Postpone.inHours(1)) } finally { pr.finish() }
        }
    }
}

/** Dialog over whatever is on screen, started from the reminder notification. */
class PostponeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra("id", 0)
        val path = intent.getStringExtra("path")
        val line = intent.getStringExtra("line")
        if (path == null || line == null) { finish(); return }
        val app = applicationContext
        // close first: the write may wait for a running sync
        setContent {
            KynTheme {
                PostponeDialog(
                    line,
                    onPick = { at -> finish(); App.scope.launch { Postpone.postpone(app, id, path, line, at) } },
                    onRepeat = { rule -> finish(); App.scope.launch { Postpone.repeat(app, id, path, line, rule) } },
                    onCancel = ::finish,
                )
            }
        }
    }
}

@Composable
private fun PostponeDialog(line: String, onPick: (LocalDateTime) -> Unit, onRepeat: (String?) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val time = remember { Postpone.timeOf(ctx, line) }
    var picking by remember { mutableStateOf(false) }
    var repeating by remember { mutableStateOf(false) }

    fun pick() {
        picking = true
        val t = LocalDate.now()
        DatePickerDialog(ctx, { _, y, m, d ->
            TimePickerDialog(ctx, { _, h, min ->
                val at = LocalDate.of(y, m + 1, d).atTime(h, min)
                if (at > LocalDateTime.now()) onPick(at) else {
                    Toast.makeText(ctx, ctx.getString(R.string.reminder_in_past), Toast.LENGTH_SHORT).show()
                    picking = false
                }
            }, time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(ctx)).apply {
                setTitle(ctx.getString(R.string.quicktask_remind_at))
                setOnCancelListener { picking = false }
                setButton(DialogInterface.BUTTON_NEGATIVE, ctx.getString(R.string.quicktask_back)) { _, _ -> picking = false }
            }.show()
        }, t.year, t.monthValue - 1, t.dayOfMonth).apply {
            datePicker.minDate = System.currentTimeMillis()
            setOnCancelListener { picking = false }
            setButton(DialogInterface.BUTTON_NEGATIVE, ctx.getString(R.string.quicktask_back)) { _, _ -> picking = false }
        }.show()
    }

    if (picking) return
    if (repeating) { RecurDialog(onPick = onRepeat) { repeating = false }; return }
    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                Markdown.stripTaskMeta(line.substringAfter("] ")).ifBlank { stringResource(R.string.reminder_due) },
                style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.reminder_again), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                // computed again on the tap, the dialog may have been open for a while
                val choices = listOf<Pair<Int, () -> LocalDateTime>>(
                    R.string.reminder_in_1_hour to { Postpone.inHours(1) },
                    R.string.reminder_in_3_hours to { Postpone.inHours(3) },
                    R.string.quicktask_tomorrow to { LocalDate.now().plusDays(1).atTime(time) },
                    R.string.reminder_next_week to { LocalDate.now().plusWeeks(1).atTime(time) },
                )
                for ((label, at) in choices) Choice(stringResource(label), Postpone.label(ctx, at())) { onPick(at()) }
                Choice(stringResource(R.string.quicktask_pick_date), "") { pick() }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Choice(
                    "🔁 " + stringResource(R.string.recur_dialog_title) + " …",
                    Recurrence.of(line)?.label(ctx.resources) ?: "",
                ) { repeating = true }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.quicktask_cancel)) } },
    )
}

@Composable
private fun Choice(label: String, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
    }
}
