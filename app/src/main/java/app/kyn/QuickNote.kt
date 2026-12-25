package app.kyn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Quick note from the ✎ of the task list widget: every save is a new note in the inbox, named after its first line. */
object QuickNote {
    private const val FOLDER = "inbox"

    /** Only the file write, returns the new path. Runs under the git lock like [QuickTask.write]. */
    fun write(root: File, text: String): String {
        val body = text.trim()
        val path = Vault.uniquePath(root, FOLDER, Vault.titleFrom(body))
        Vault.write(root, path, listOf("created: ${Vault.nowIso()}"), body + "\n")
        return path
    }

    /** Widgets and alarms first (no git lock needed), then commit and push. */
    suspend fun afterWrite(ctx: Context, path: String) {
        runCatching { Reminders.rescan(ctx) } // the text may contain a task with ⏰
        runCatching { NotesWidget.refresh(ctx) }
        runCatching { GitSync.commit(ctx, ctx.getString(R.string.commit_note, titleOf(path))) }
        SyncWorker.enqueue(ctx) // also commits the file if the commit above failed or the process died
    }

    /** Opens the quick note dialog. */
    fun newNote(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 22,
        Intent(ctx, QuickNoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Dialog over the home screen, started by [TasksWidget]. Write-only, so like [QuickTaskActivity] it needs no PIN. */
class QuickNoteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ready = Prefs.load(this).repoUrl.isNotBlank() && Vault.accessible(this) && GitSync.isCloned(this)
        if (!ready) { // not set up yet: open the app (settings)
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        setContent { KynTheme { QuickNoteDialog(onSave = ::save, onCancel = ::finish) } }
    }

    private var saving = false

    private fun save(text: String) {
        if (saving) return
        saving = true
        val app = applicationContext
        finish() // the write may wait for a running sync: never keep the dialog open for that
        App.scope.launch {
            val path = runCatching { GitSync.exclusive { QuickNote.write(Vault.dir(app), text) } }.getOrNull()
            withContext(Dispatchers.Main) {
                Toast.makeText(app, app.getString(if (path != null) R.string.quicknote_saved else R.string.quicktask_save_failed), Toast.LENGTH_SHORT).show()
            }
            if (path != null) QuickNote.afterWrite(app, path)
        }
    }
}

@Composable
private fun QuickNoteDialog(onSave: (String) -> Unit, onCancel: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onCancel,
        // a stray tap next to the dialog must not throw away typed text
        properties = DialogProperties(dismissOnClickOutside = text.isBlank()),
        title = { Text(stringResource(R.string.quicknote_title)) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(stringResource(R.string.quicknote_placeholder)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                minLines = 3,
                maxLines = 8,
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.quicknote_save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.quicktask_cancel)) } },
    )
}
