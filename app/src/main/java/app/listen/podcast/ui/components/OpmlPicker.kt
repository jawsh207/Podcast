package app.listen.podcast.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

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
