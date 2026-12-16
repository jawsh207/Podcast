package app.listen.podcast.ui.settings

import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Balance
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.listen.podcast.R
import app.listen.podcast.data.BackgroundRefresh
import app.listen.podcast.data.PLAYBACK_SPEEDS
import app.listen.podcast.data.Settings
import app.listen.podcast.data.ThemeMode
import app.listen.podcast.data.formatSpeed
import app.listen.podcast.ui.components.BackTopAppBar
import app.listen.podcast.ui.components.ListRow
import app.listen.podcast.ui.components.SEGMENT_GAP
import app.listen.podcast.ui.components.SectionHeader
import app.listen.podcast.ui.components.segmentShape
import app.listen.podcast.widget.PlayerWidget
import kotlin.math.abs
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map

/** One choice in a settings dialog: its value and the text that shows it. */
private data class Option(val value: Int, val text: String)

private val SKIP_BACK_VALUES = listOf(10, 15, 30)
private val SKIP_FORWARD_VALUES = listOf(15, 30, 45, 60)

/** Which choice dialog is open, if any. */
private enum class Dialog { Theme, SkipBack, SkipForward, Speed, Background }

/**
 * Settings page with appearance, playback, update, download and about groups. Each group is a
 * set of icon rows; choice rows open a radio dialog and switches save immediately. The large
 * page title collapses into the top bar while scrolling.
 */
@Composable
fun SettingsScreen(
    settings: Settings,
    onTheme: (ThemeMode) -> Unit,
    onSkipBack: (Int) -> Unit,
    onSkipForward: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onWifiOnly: (Boolean) -> Unit,
    onRefreshOnOpen: (Boolean) -> Unit,
    onBackgroundRefresh: (BackgroundRefresh) -> Unit,
    onNotify: (Boolean) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onAutoDownloadAll: (Boolean) -> Unit,
    onDeleteFinished: (Boolean) -> Unit,
    onBackUp: () -> Unit,
    onRestore: () -> Unit,
    onBack: () -> Unit,
    onLicenses: () -> Unit,
) {
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L),
            ).versionName
        }.getOrNull().orEmpty().ifBlank { "0.1.1" }
    }
    val canAddWidget = remember(context) { PlayerWidget.canBeAdded(context) }
    val themeOptions = listOf(
        Option(ThemeMode.System.ordinal, stringResource(R.string.theme_system)),
        Option(ThemeMode.Light.ordinal, stringResource(R.string.theme_light)),
        Option(ThemeMode.Dark.ordinal, stringResource(R.string.theme_dark)),
    )
    val skipBackOptions = SKIP_BACK_VALUES.map { seconds ->
        Option(seconds, pluralStringResource(R.plurals.seconds_count, seconds, seconds))
    }
    val skipForwardOptions = SKIP_FORWARD_VALUES.map { seconds ->
        Option(seconds, pluralStringResource(R.plurals.seconds_count, seconds, seconds))
    }
    val speedOptions = PLAYBACK_SPEEDS.mapIndexed { index, speed ->
        Option(index, formatSpeed(speed))
    }
    val selectedSpeed = PLAYBACK_SPEEDS.indexOfFirst { abs(it - settings.speed) < 0.01f }
        .coerceAtLeast(0)
    val backgroundOptions = listOf(
        Option(BackgroundRefresh.Off.ordinal, stringResource(R.string.background_off)),
        Option(BackgroundRefresh.Every6Hours.ordinal, stringResource(R.string.background_6_hours)),
        Option(BackgroundRefresh.Every12Hours.ordinal, stringResource(R.string.background_12_hours)),
        Option(BackgroundRefresh.EveryDay.ordinal, stringResource(R.string.background_daily)),
    )

    val topBarState = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(topBarState.nestedScrollConnection),
        topBar = {
            BackTopAppBar(stringResource(R.string.settings), onBack, topBarState)
        },
    ) { padding ->
        val row = Modifier.padding(horizontal = 16.dp)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 120.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(SEGMENT_GAP),
        ) {
            item(key = "appearance") { SectionHeader(stringResource(R.string.settings_appearance)) }
            item(key = "theme") {
                ListRow(
                    Icons.Outlined.Palette,
                    stringResource(R.string.settings_theme),
                    segmentShape(0, if (canAddWidget) 2 else 1),
                    row,
                    summary = themeOptions.firstOrNull { it.value == settings.theme.ordinal }?.text.orEmpty(),
                    onClick = { dialog = Dialog.Theme },
                )
            }
            if (canAddWidget) {
                item(key = "widget") {
                    ListRow(
                        Icons.Outlined.Widgets,
                        stringResource(R.string.settings_widget),
                        segmentShape(1, 2),
                        row,
                        summary = stringResource(R.string.settings_widget_body),
                        onClick = { PlayerWidget.askToAdd(context) },
                    )
                }
            }

            item(key = "playback") { SectionHeader(stringResource(R.string.settings_playback)) }
            item(key = "skip-back") {
                ListRow(
                    Icons.Rounded.FastRewind,
                    stringResource(R.string.settings_skip_back),
                    segmentShape(0, 3),
                    row,
                    summary = skipBackOptions.firstOrNull { it.value == settings.skipBackSeconds }?.text.orEmpty(),
                    onClick = { dialog = Dialog.SkipBack },
                )
            }
            item(key = "skip-forward") {
                ListRow(
                    Icons.Rounded.FastForward,
                    stringResource(R.string.settings_skip_forward),
                    segmentShape(1, 3),
                    row,
                    summary = skipForwardOptions.firstOrNull { it.value == settings.skipForwardSeconds }?.text.orEmpty(),
                    onClick = { dialog = Dialog.SkipForward },
                )
            }
            item(key = "speed") {
                ListRow(
                    Icons.Rounded.Speed,
                    stringResource(R.string.settings_speed),
                    segmentShape(2, 3),
                    row,
                    summary = speedOptions.firstOrNull { it.value == selectedSpeed }?.text.orEmpty(),
                    onClick = { dialog = Dialog.Speed },
                )
            }

            item(key = "updates") { SectionHeader(stringResource(R.string.settings_updates)) }
            item(key = "refresh-on-open") {
                SwitchRow(
                    icon = Icons.Rounded.Refresh,
                    title = stringResource(R.string.settings_refresh_on_open),
                    summary = stringResource(R.string.settings_refresh_on_open_body),
                    checked = settings.refreshOnOpen,
                    shape = segmentShape(0, 3),
                    modifier = row,
                    onChange = onRefreshOnOpen,
                )
            }
            item(key = "background-updates") {
                ListRow(
                    Icons.Rounded.Schedule,
                    stringResource(R.string.settings_background_updates),
                    segmentShape(1, 3),
                    row,
                    summary = backgroundOptions.firstOrNull {
                        it.value == settings.backgroundRefresh.ordinal
                    }?.text.orEmpty(),
                    onClick = { dialog = Dialog.Background },
                )
            }
            item(key = "notify") {
                SwitchRow(
                    icon = Icons.Outlined.Notifications,
                    title = stringResource(R.string.settings_notify),
                    summary = stringResource(R.string.settings_notify_body),
                    checked = settings.notifyNewEpisodes && settings.backgroundRefresh != BackgroundRefresh.Off,
                    shape = segmentShape(2, 3),
                    modifier = row,
                    onChange = onNotify,
                )
            }

            item(key = "downloads") { SectionHeader(stringResource(R.string.settings_downloads)) }
            item(key = "wifi-only") {
                SwitchRow(
                    icon = Icons.Outlined.Wifi,
                    title = stringResource(R.string.settings_wifi_only),
                    summary = stringResource(R.string.settings_wifi_only_body),
                    checked = settings.wifiOnlyDownloads,
                    shape = segmentShape(0, 3),
                    modifier = row,
                    onChange = onWifiOnly,
                )
            }
            item(key = "auto-download") {
                SwitchRow(
                    icon = Icons.Outlined.DownloadForOffline,
                    title = stringResource(R.string.settings_auto_download),
                    summary = stringResource(R.string.settings_auto_download_body),
                    checked = settings.autoDownloadAll,
                    shape = segmentShape(1, 3),
                    modifier = row,
                    onChange = onAutoDownloadAll,
                )
            }
            item(key = "delete-finished") {
                SwitchRow(
                    icon = Icons.Outlined.AutoDelete,
                    title = stringResource(R.string.settings_delete_finished),
                    summary = stringResource(R.string.settings_delete_finished_body),
                    checked = settings.deleteFinished,
                    shape = segmentShape(2, 3),
                    modifier = row,
                    onChange = onDeleteFinished,
                )
            }

            item(key = "library") { SectionHeader(stringResource(R.string.settings_library)) }
            item(key = "import") {
                ListRow(
                    Icons.Outlined.FileOpen,
                    stringResource(R.string.settings_import),
                    segmentShape(0, 4),
                    row,
                    summary = stringResource(R.string.settings_import_body),
                    onClick = onImport,
                )
            }
            item(key = "export") {
                ListRow(
                    Icons.Outlined.SaveAlt,
                    stringResource(R.string.settings_export),
                    segmentShape(1, 4),
                    row,
                    summary = stringResource(R.string.settings_export_body),
                    onClick = onExport,
                )
            }
            item(key = "back-up") {
                ListRow(
                    Icons.Outlined.Backup,
                    stringResource(R.string.settings_backup),
                    segmentShape(2, 4),
                    row,
                    summary = stringResource(R.string.settings_backup_body),
                    onClick = onBackUp,
                )
            }
            item(key = "restore") {
                ListRow(
                    Icons.Outlined.SettingsBackupRestore,
                    stringResource(R.string.settings_restore),
                    segmentShape(3, 4),
                    row,
                    summary = stringResource(R.string.settings_restore_body),
                    onClick = onRestore,
                )
            }

            item(key = "about") { SectionHeader(stringResource(R.string.settings_about)) }
            item(key = "licenses") {
                ListRow(
                    Icons.Outlined.Balance,
                    stringResource(R.string.settings_licenses),
                    segmentShape(0, 2),
                    row,
                    summary = stringResource(R.string.settings_licenses_body),
                    onClick = onLicenses,
                )
            }
            item(key = "version") {
                ListRow(
                    Icons.Outlined.Info,
                    stringResource(R.string.settings_version),
                    segmentShape(1, 2),
                    row,
                    summary = stringResource(R.string.settings_version_body, versionName),
                )
            }
        }
    }

    when (dialog) {
        Dialog.Theme -> Choice(
            title = stringResource(R.string.settings_theme),
            options = themeOptions,
            selected = settings.theme.ordinal,
            onPick = { value -> ThemeMode.entries.getOrNull(value)?.let(onTheme) },
            onDismiss = { dialog = null },
        )
        Dialog.SkipBack -> Choice(
            title = stringResource(R.string.settings_skip_back),
            options = skipBackOptions,
            selected = settings.skipBackSeconds,
            onPick = onSkipBack,
            onDismiss = { dialog = null },
        )
        Dialog.SkipForward -> Choice(
            title = stringResource(R.string.settings_skip_forward),
            options = skipForwardOptions,
            selected = settings.skipForwardSeconds,
            onPick = onSkipForward,
            onDismiss = { dialog = null },
        )
        Dialog.Speed -> Choice(
            title = stringResource(R.string.settings_speed),
            options = speedOptions,
            selected = selectedSpeed,
            onPick = { index -> PLAYBACK_SPEEDS.getOrNull(index)?.let(onSpeed) },
            onDismiss = { dialog = null },
        )
        Dialog.Background -> Choice(
            title = stringResource(R.string.settings_background_updates),
            options = backgroundOptions,
            selected = settings.backgroundRefresh.ordinal,
            onPick = { value -> BackgroundRefresh.entries.getOrNull(value)?.let(onBackgroundRefresh) },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

/** A settings row with a switch at the end; tapping anywhere on the row flips the switch. */
@Composable
private fun SwitchRow(
    icon: ImageVector,
    title: String,
    summary: String,
    checked: Boolean,
    shape: Shape,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    ListRow(
        icon,
        title,
        shape,
        modifier,
        summary = summary,
        onClick = { onChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onChange,
            )
        },
    )
}

/** Modal list of [options] with one selected radio value; a tap saves and dismisses it. */
@Composable
private fun Choice(
    title: String,
    options: List<Option>,
    selected: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onPick(option.value); onDismiss() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option.value == selected,
                            onClick = { onPick(option.value); onDismiss() },
                        )
                        Text(
                            option.text,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
