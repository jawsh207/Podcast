package app.listen.podcast.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * Returns an action that opens Android's file picker for a subscription list and gives the chosen
 * file to [onPicked]. All files are offered, because apps and websites label OPML files in
 * different ways.
 */
@Composable
fun rememberOpmlPicker(onPicked: (Uri) -> Unit): () -> Unit {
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
        val allowed = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (on && !allowed) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else onChange(on)
    }
}
