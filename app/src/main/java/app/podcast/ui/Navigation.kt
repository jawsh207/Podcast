package app.podcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList

/** Every destination in the app. Home contains the four bottom tabs. */
sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data class Show(val id: String) : Screen
    data object Player : Screen
    data object Settings : Screen
    data object Licenses : Screen
}

private const val HOME_TOKEN = "home"
private const val SEARCH_TOKEN = "search"
private const val PLAYER_TOKEN = "player"
private const val SETTINGS_TOKEN = "settings"
private const val LICENSES_TOKEN = "licenses"
private const val SHOW_PREFIX = "show:"

/** A stable text token for saving one screen in the back stack. */
private fun Screen.toToken(): String = when (this) {
    Screen.Home -> HOME_TOKEN
    Screen.Search -> SEARCH_TOKEN
    is Screen.Show -> SHOW_PREFIX + id
    Screen.Player -> PLAYER_TOKEN
    Screen.Settings -> SETTINGS_TOKEN
    Screen.Licenses -> LICENSES_TOKEN
}

/** Reads back a token written by [toToken], or returns null when it is not recognised. */
private fun screenFromToken(token: String): Screen? = when {
    token == HOME_TOKEN -> Screen.Home
    token == SEARCH_TOKEN -> Screen.Search
    token == PLAYER_TOKEN -> Screen.Player
    token == SETTINGS_TOKEN -> Screen.Settings
    token == LICENSES_TOKEN -> Screen.Licenses
    token.startsWith(SHOW_PREFIX) &&
        token.length > SHOW_PREFIX.length -> Screen.Show(token.substring(SHOW_PREFIX.length))
    else -> null
}

/** The navigation stack, restored after recreation. Home is always the first entry. */
@Composable
fun rememberBackStack(): SnapshotStateList<Screen> = rememberSaveable(
    saver = listSaver(
        save = { entries -> entries.map(Screen::toToken) },
        restore = { tokens ->
            tokens.mapNotNull(::screenFromToken)
                .ifEmpty { listOf(Screen.Home) }
                .toMutableStateList()
        },
    ),
) { listOf<Screen>(Screen.Home).toMutableStateList() }
