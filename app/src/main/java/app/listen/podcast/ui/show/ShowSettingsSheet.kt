package app.listen.podcast.ui.show

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.listen.podcast.R
import app.listen.podcast.data.PLAYBACK_SPEEDS
import app.listen.podcast.data.ShowSettings
import app.listen.podcast.data.formatSpeed
import kotlin.math.abs

/** How much of an episode's start or end can be skipped, in seconds. */
private val SKIPPED = listOf(0, 10, 15, 30, 45, 60, 90, 120)

/** How one show is played: its own speed, and how much of each episode's intro and outro to skip. */
@Composable
fun ShowSettingsSheet(show: ShowSettings, usualSpeed: Float, onChange: (ShowSettings) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            Text(
                stringResource(R.string.show_playback_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Choices(stringResource(R.string.show_speed)) {
                FilterChip(
                    selected = show.speed == null,
                    onClick = { onChange(show.copy(speed = null)) },
                    label = { Text(stringResource(R.string.show_speed_usual, formatSpeed(usualSpeed))) },
                )
                PLAYBACK_SPEEDS.forEach { speed ->
                    FilterChip(
                        selected = show.speed?.let { abs(it - speed) < 0.01f } == true,
                        onClick = { onChange(show.copy(speed = speed)) },
                        label = { Text(formatSpeed(speed)) },
                    )
                }
            }
            Choices(stringResource(R.string.show_intro)) {
                SKIPPED.forEach { seconds -> SkippedChip(seconds, show.introSeconds) { onChange(show.copy(introSeconds = seconds)) } }
            }
            Choices(stringResource(R.string.show_outro)) {
                SKIPPED.forEach { seconds -> SkippedChip(seconds, show.outroSeconds) { onChange(show.copy(outroSeconds = seconds)) } }
            }
            Text(
                stringResource(R.string.show_playback_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

/** A title with a row of [chips] under it, which scrolls sideways when they don't fit. */
@Composable
private fun Choices(title: String, chips: @Composable () -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp),
    )
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { chips() }
}

@Composable
private fun SkippedChip(seconds: Int, chosen: Int, onClick: () -> Unit) {
    FilterChip(
        selected = seconds == chosen,
        onClick = onClick,
        label = { Text(if (seconds == 0) stringResource(R.string.off) else stringResource(R.string.seconds_short, seconds)) },
    )
}
