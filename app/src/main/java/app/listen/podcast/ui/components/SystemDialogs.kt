package app.listen.podcast.ui.components

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.listen.podcast.R
import app.listen.podcast.data.BackupContents
import app.listen.podcast.data.formatDate
import java.time.LocalDate

/**
 * Returns an action that opens Android's file picker for a subscription list or a backup and gives
 * the chosen file to [onPicked]. All files are offered, because apps and websites label them in
 * different ways.
 */
@Composable
fun rememberFilePicker(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) onPicked(file)
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/** Returns an action that asks where to save the subscription list and gives the new file to [onPicked]. */
@Composable
fun rememberOpmlSaver(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { file ->
        if (file != null) onPicked(file)
    }
    return { launcher.launch("podcasts.opml") }
}

/** Returns an action that asks where to save a backup, named after today, and gives the file to [onPicked]. */
@Composable
fun rememberBackupSaver(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { file ->
        if (file != null) onPicked(file)
    }
    return { launcher.launch("podcast-backup-${LocalDate.now()}.json") }
}

/** Says what is in a backup and asks whether it may replace what's in the app. */
@Composable
fun RestoreDialog(backup: BackupContents, onRestore: (notificationsAllowed: Boolean) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val shows = backup.state.subscriptions.size
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.restore_title)) },
        text = {
            Text(
                pluralStringResource(R.plurals.restore_body, shows, shows, formatDate(backup.savedAt)),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = { onRestore(context.mayNotify()) }) { Text(stringResource(R.string.restore)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun Context.mayNotify(): Boolean =
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/**
 * Returns what the notification switch does: turning it on first asks for Android's permission when
 * that's still needed. [onRefused] is called when the listener says no.
 */
@Composable
fun rememberNotificationSwitch(onChange: (Boolean) -> Unit, onRefused: () -> Unit): (Boolean) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) onChange(true) else onRefused()
    }
    return { on ->
        if (on && !context.mayNotify()) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else onChange(on)
    }
}
