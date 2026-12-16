package app.listen.podcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList

/** Every destination in the app. Home holds the three bottom tabs; the others cover them. */
sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data class Show(val id: String) : Screen

    /** One episode's notes and actions. Opening it doesn't disturb what's playing. */
    data class Episode(val id: String) : Screen

    /** All the shows of one Explore row; a null name is the overall list of well-known shows. */
    data class TopicShows(val name: String?) : Screen

    /** Every new episode from followed shows. */
    data object NewEpisodes : Screen
    data object Downloads : Screen
    data object History : Screen
    data object Player : Screen
    data object Settings : Screen
    data object Licenses : Screen
}

private val FIXED = mapOf(
    "home" to Screen.Home,
    "search" to Screen.Search,
    "new" to Screen.NewEpisodes,
    "downloads" to Screen.Downloads,
    "history" to Screen.History,
    "player" to Screen.Player,
    "settings" to Screen.Settings,
    "licenses" to Screen.Licenses,
)

/** The screen as text, for saving the back stack. */
internal fun Screen.toToken(): String = when (this) {
    is Screen.Show -> "show:$id"
    is Screen.Episode -> "episode:$id"
    is Screen.TopicShows -> "topic:${name.orEmpty()}"
    else -> FIXED.entries.first { it.value == this }.key
}

/** Reads back [toToken]'s text, or returns null when it isn't recognised. */
internal fun screenFromToken(token: String): Screen? {
    val value = token.substringAfter(':', "")
    return when (token.substringBefore(':')) {
        "show" -> value.ifEmpty { null }?.let { Screen.Show(it) }
        "episode" -> value.ifEmpty { null }?.let { Screen.Episode(it) }
        "topic" -> Screen.TopicShows(value.ifEmpty { null })
        else -> FIXED[token]
    }
}

/** The navigation stack, restored after recreation. Home is always the first entry. */
@Composable
fun rememberBackStack(): SnapshotStateList<Screen> = rememberSaveable(
    saver = listSaver(
        save = { entries -> entries.map { it.toToken() } },
        restore = { tokens ->
            tokens.mapNotNull(::screenFromToken)
                .ifEmpty { listOf(Screen.Home) }
                .toMutableStateList()
        },
    ),
) { listOf<Screen>(Screen.Home).toMutableStateList() }
