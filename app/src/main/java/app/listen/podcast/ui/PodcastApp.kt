package app.listen.podcast.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.OpenEpisode
import app.listen.podcast.OpenLink
import app.listen.podcast.R
import app.listen.podcast.ui.components.BottomBar
import app.listen.podcast.ui.components.LocalMiniArtwork
import app.listen.podcast.ui.components.LocalTabTaps
import app.listen.podcast.ui.components.MiniArtworkAnchor
import app.listen.podcast.ui.components.MiniPlayer
import app.listen.podcast.ui.components.MiniPlayerPull
import app.listen.podcast.ui.components.SearchPill
import app.listen.podcast.ui.components.RestoreDialog
import app.listen.podcast.ui.components.rememberBackupSaver
import app.listen.podcast.ui.components.rememberNotificationSwitch
import app.listen.podcast.ui.components.rememberFilePicker
import app.listen.podcast.ui.components.rememberOpmlSaver
import app.listen.podcast.ui.episode.EpisodeScreen
import app.listen.podcast.ui.explore.ExploreTab
import app.listen.podcast.ui.explore.TopicScreen
import app.listen.podcast.ui.home.HomeTab
import app.listen.podcast.ui.library.DownloadsScreen
import app.listen.podcast.ui.library.HistoryScreen
import app.listen.podcast.ui.library.LibraryTab
import app.listen.podcast.ui.library.NewEpisodesScreen
import app.listen.podcast.ui.player.PlayerScreen
import app.listen.podcast.ui.search.SearchScreen
import app.listen.podcast.ui.settings.LicenseScreen
import app.listen.podcast.ui.settings.SettingsScreen
import app.listen.podcast.ui.show.ShowScreen
import kotlinx.coroutines.launch

/** The bottom tabs, in order: what to play now, finding new shows, and everything kept. */
enum class Tab(@param:StringRes val label: Int, val icon: ImageVector, val selectedIcon: ImageVector) {
    Home(R.string.tab_home, Icons.Outlined.Home, Icons.Filled.Home),
    Explore(R.string.tab_explore, Icons.Outlined.Explore, Icons.Filled.Explore),
    Library(R.string.tab_library, Icons.Outlined.Subscriptions, Icons.Filled.Subscriptions),
}

/**
 * Root of the app. Screens live in a back stack with Home at the bottom. The full player is drawn
 * as an animated overlay above the screen below it, which stays composed underneath while the
 * player shrinks onto the mini artwork. Screens enter and leave on springs; predictive back gives
 * the current screen a small receding scale.
 */
@Composable
fun PodcastApp(
    viewModel: PodcastViewModel,
    openPlayerRequest: Int = 0,
    openEpisode: OpenEpisode? = null,
    openLink: OpenLink? = null,
) {
    val context = LocalContext.current
    val stack = rememberBackStack()
    val saved = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    var playerMinimized by remember { mutableStateOf(false) }
    // The player between full size and the mini player, whichever way it's going.
    val scope = rememberCoroutineScope()
    val pull = remember { ScreenPull(scope) }
    // Show the full player, whether it is closed, minimised, or still shrinking away.
    val showPlayer: () -> Unit = {
        playerMinimized = false
        if (stack.last() == Screen.Player) {
            pull.expand()
        } else {
            pull.reset()
            stack.add(Screen.Player)
        }
    }
    val open: (Screen) -> Unit = { screen -> if (stack.last() != screen) stack.add(screen) }
    // A tap on the playback notification opens Now playing.
    LaunchedEffect(openPlayerRequest) { if (openPlayerRequest > 0) showPlayer() }
    // A tap on a new-episode notification opens the episode.
    LaunchedEffect(openEpisode) { openEpisode?.let { open(Screen.Episode(it.id)) } }
    // A podcast link from another app opens its show, once the feed has been read.
    LaunchedEffect(openLink) { openLink?.let { viewModel.openLink(it.text) } }
    val back: () -> Unit = {
        if (stack.size > 1) {
            saved.removeState(stackKey(stack.lastIndex, stack.last()))
            stack.removeAt(stack.lastIndex)
        }
    }
    // The player shrinks first and then closes itself. By then it may no longer be on top.
    val closePlayer: () -> Unit = {
        if (stack.last() == Screen.Player) {
            playerMinimized = true
            back()
        }
    }
    val miniPull = remember {
        object : MiniPlayerPull {
            override fun start() {
                playerMinimized = false
                if (stack.last() != Screen.Player) pull.startOpening { stack.add(Screen.Player) }
            }
            override fun drag(amount: Float) = pull.drag(amount)
            override fun release(far: Float, velocity: Float) = pull.releaseOpening(far, velocity, closePlayer)
            override fun interrupted() = pull.expand()
        }
    }
    val openFromPlayer: (Screen) -> Unit = { screen ->
        closePlayer()
        open(screen)
    }
    // Track Android's predictive back gesture so the top screen can recede while the user swipes.
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = stack.size > 1) { events ->
        try {
            events.collect { backProgress = it.progress }
            if (stack.last() == Screen.Player) pull.collapse(closePlayer) else back()
        } finally {
            backProgress = 0f
        }
    }

    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val artworkAnchor = remember { MiniArtworkAnchor() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                // A pasted RSS link can open a show after the feed is read.
                is AppEvent.OpenShow -> {
                    snackbar.currentSnackbarData?.dismiss()
                    open(Screen.Show(event.id))
                }
                is AppEvent.Message -> launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(context.getString(event.text))
                }
                is AppEvent.Problem -> launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(event.text)
                }
                is AppEvent.Count -> launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(context.resources.getQuantityString(event.text, event.count, event.count))
                }
                is AppEvent.Unfollowed -> launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val answer = snackbar.showSnackbar(
                        context.getString(R.string.unfollowed, event.show.title),
                        actionLabel = context.getString(R.string.undo),
                        duration = SnackbarDuration.Long,
                    )
                    if (answer == SnackbarResult.ActionPerformed) viewModel.followAgain(event.show)
                }
                is AppEvent.QueueClosed -> launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val answer = snackbar.showSnackbar(
                        context.getString(R.string.queue_closed),
                        actionLabel = context.getString(R.string.undo),
                        duration = SnackbarDuration.Long,
                    )
                    if (answer == SnackbarResult.ActionPerformed) viewModel.reopenPlayer(event.queue)
                }
            }
        }
    }

    val importFile = rememberFilePicker(viewModel::importSubscriptions)
    val exportFile = rememberOpmlSaver(viewModel::exportSubscriptions)
    val saveBackup = rememberBackupSaver(viewModel::backUp)
    val pickBackup = rememberFilePicker(viewModel::openBackup)
    val openedBackup by viewModel.backup.collectAsStateWithLifecycle()
    openedBackup?.let { RestoreDialog(it, viewModel::restoreBackup, viewModel::closeBackup) }
    val setNotify = rememberNotificationSwitch(viewModel::setNotify, viewModel::notificationsRefused)

    val miniPlayer: @Composable () -> Unit = { MiniPlayer(viewModel, onOpen = showPlayer, pull = miniPull) }

    val screenContent: @Composable (Screen) -> Unit = { screen ->
        when (screen) {
            Screen.Home -> Home(viewModel, open, importFile, miniPlayer, backEnabled = stack.size == 1)
            Screen.Search -> SearchScreen(viewModel, back, open, miniPlayer)
            is Screen.Show -> ShowScreen(viewModel, screen.id, back, open, miniPlayer)
            is Screen.Episode -> EpisodeScreen(viewModel, screen.id, back, open, miniPlayer)
            is Screen.TopicShows -> TopicScreen(viewModel, screen.name, back, open, miniPlayer)
            Screen.NewEpisodes -> NewEpisodesScreen(viewModel, back, open, miniPlayer)
            Screen.Downloads -> DownloadsScreen(viewModel, back, open, miniPlayer)
            Screen.History -> HistoryScreen(viewModel, back, open, miniPlayer)
            Screen.Player -> PlayerScreen(
                viewModel = viewModel,
                onBack = closePlayer,
                onOpenShow = { openFromPlayer(Screen.Show(it)) },
                pull = pull,
            )
            Screen.Settings -> SettingsScreen(
                settings = stored.settings,
                onTheme = viewModel::setTheme,
                onSkipBack = viewModel::setSkipBack,
                onSkipForward = viewModel::setSkipForward,
                onSpeed = viewModel::setPlaybackSpeed,
                onSkipSilence = viewModel::setSkipSilence,
                onWifiOnly = viewModel::setWifiOnly,
                onRefreshOnOpen = viewModel::setRefreshOnOpen,
                onBackgroundRefresh = viewModel::setBackgroundRefresh,
                onNotify = setNotify,
                onImport = importFile,
                onExport = { if (stored.subscriptions.isEmpty()) viewModel.nothingToExport() else exportFile() },
                onAutoDownloadAll = viewModel::setAutoDownloadAll,
                onDeleteFinished = viewModel::setDeleteFinished,
                onBackUp = saveBackup,
                onRestore = pickBackup,
                onBack = back,
                onLicenses = { open(Screen.Licenses) },
            )
            Screen.Licenses -> LicenseScreen(onBack = back)
        }
    }

    CompositionLocalProvider(LocalMiniArtwork provides artworkAnchor) {
        Box(Modifier.fillMaxSize()) {
            val playerOnTop = stack.last() == Screen.Player && stack.size > 1
            val underIndex = if (playerOnTop) stack.lastIndex - 1 else stack.lastIndex
            // It shrinks onto the mini player's artwork, or slides off without one.
            pull.height = (artworkAnchor.rect?.top ?: LocalWindowInfo.current.containerSize.height.toFloat()).coerceAtLeast(1f)
            AnimatedContent(
                targetState = underIndex to stack[underIndex],
                contentKey = { (position, screen) -> stackKey(position, screen) },
                transitionSpec = { screenMotion(initialState, targetState) },
                label = "screens",
            ) { (position, screen) ->
                Box(Modifier.fillMaxSize().backSwipeLayer(if (position == stack.lastIndex) backProgress else 0f)) {
                    saved.SaveableStateProvider(stackKey(position, screen)) { screenContent(screen) }
                }
            }
            var previousDepth by remember { mutableIntStateOf(stack.size) }
            val addedScreen = stack.size > previousDepth
            SideEffect { previousDepth = stack.size }
            AnimatedContent(
                targetState = if (playerOnTop) stack.lastIndex to stack.last() else null,
                contentKey = { entry -> entry?.let { (position, screen) -> stackKey(position, screen) } },
                transitionSpec = { playerMotion(initialState, targetState, addedScreen, playerMinimized, pull.opening) },
                label = "player",
            ) { entry ->
                val (position, screen) = entry ?: return@AnimatedContent
                Box(Modifier.fillMaxSize().backSwipeLayer(if (position == stack.lastIndex) backProgress else 0f)) {
                    saved.SaveableStateProvider(stackKey(position, screen)) { screenContent(screen) }
                }
            }
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 144.dp),
            )
        }
    }
}

/**
 * The three tabs, as swipeable pages. The search bar sits above every tab with the settings
 * shortcut at its end, and the mini player sits just above the bottom bar. Tapping the open tab
 * again takes its list back to the top.
 */
@Composable
private fun Home(
    viewModel: PodcastViewModel,
    open: (Screen) -> Unit,
    importFile: () -> Unit,
    miniPlayer: @Composable () -> Unit,
    backEnabled: Boolean,
) {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { Tab.entries.size }
    val taps = remember { mutableStateMapOf<Tab, Int>() }
    // targetPage, not currentPage, so the bar follows a swipe as soon as it is let go.
    val current = Tab.entries[pager.targetPage]
    BackHandler(enabled = backEnabled && current != Tab.Home) {
        scope.launch { pager.animateScrollToPage(Tab.Home.ordinal) }
    }

    Scaffold(
        topBar = {
            Box(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding(),
            ) {
                SearchPill(
                    onClick = {
                        viewModel.prepareSearch()
                        open(Screen.Search)
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = stringResource(R.string.search_podcasts),
                    trailing = {
                        IconButton(onClick = { open(Screen.Settings) }) {
                            Icon(Icons.Rounded.Settings, stringResource(R.string.settings))
                        }
                    },
                )
            }
        },
        bottomBar = {
            Column {
                miniPlayer()
                BottomBar {
                    Tab.entries.forEach { entry ->
                        val selected = entry == current
                        ShortNavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (selected) {
                                    taps[entry] = (taps[entry] ?: 0) + 1
                                } else {
                                    scope.launch { pager.animateScrollToPage(entry.ordinal) }
                                }
                            },
                            icon = {
                                Icon(if (selected) entry.selectedIcon else entry.icon, contentDescription = null)
                            },
                            label = { Text(stringResource(entry.label)) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { Tab.entries[it] }) { page ->
            val tab = Tab.entries[page]
            CompositionLocalProvider(LocalTabTaps provides (taps[tab] ?: 0)) {
                when (tab) {
                    Tab.Home -> HomeTab(viewModel, open, Modifier.padding(padding))
                    Tab.Explore -> ExploreTab(viewModel, open, Modifier.padding(padding))
                    Tab.Library -> LibraryTab(viewModel, open, importFile, Modifier.padding(padding))
                }
            }
        }
    }
}

/**
 * Page motion for pushes and pops. A push brings the next page in from the trailing edge while
 * moving the previous page slightly the opposite way; a pop plays that in reverse. All motion
 * uses medium-low stiffness springs and a short cross-fade.
 */
private fun AnimatedContentTransitionScope<Pair<Int, Screen>>.screenMotion(
    initial: Pair<Int, Screen>,
    target: Pair<Int, Screen>,
): ContentTransform {
    val travel = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
    val fadeCurve = spring<Float>(stiffness = Spring.StiffnessMedium)
    if (target.first == initial.first) {
        return fadeIn(fadeCurve) togetherWith fadeOut(fadeCurve)
    }
    val pushing = target.first > initial.first
    val enterOffset: (Int) -> Int = if (pushing) {
        { width -> width / 4 }
    } else {
        { width -> -width / 10 }
    }
    val leaveOffset: (Int) -> Int = if (pushing) {
        { width -> -width / 10 }
    } else {
        { width -> width / 4 }
    }
    val entering = slideInHorizontally(travel, enterOffset) + fadeIn(fadeCurve)
    val leaving = slideOutHorizontally(travel, leaveOffset) + fadeOut(fadeCurve)
    return (entering togetherWith leaving)
        .using(SizeTransform(clip = false))
        .apply { targetContentZIndex = target.first.toFloat() }
}

/**
 * Vertical motion for the full player overlay. Opening from a new push slides it up from below;
 * closing normally drops it down. A swipe-down or drag that already shrank the player removes the
 * overlay without an exit transition, since the shrink animation has placed it on the mini art.
 * Pulled up out of the mini player, it starts there, so it needs no entrance either.
 */
private fun AnimatedContentTransitionScope<Pair<Int, Screen>?>.playerMotion(
    initial: Pair<Int, Screen>?,
    target: Pair<Int, Screen>?,
    addedScreen: Boolean,
    minimized: Boolean,
    pulledUp: Boolean,
): ContentTransform {
    val rise = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
    val fadeCurve = spring<Float>(stiffness = Spring.StiffnessMedium)
    val motion = when {
        target == null && minimized -> EnterTransition.None togetherWith ExitTransition.None
        initial == null && pulledUp -> EnterTransition.None togetherWith ExitTransition.None
        initial == null && addedScreen ->
            (slideInVertically(rise) { it / 3 } + fadeIn(fadeCurve)) togetherWith ExitTransition.None
        initial == null -> fadeIn(fadeCurve) togetherWith ExitTransition.None
        target == null && !addedScreen ->
            EnterTransition.None togetherWith (slideOutVertically(rise) { it / 3 } + fadeOut(fadeCurve))
        else -> fadeIn(fadeCurve) togetherWith fadeOut(fadeCurve)
    }
    return motion.using(SizeTransform(clip = false))
}

/** Key under which a stack entry's saved UI state is stored. */
private fun stackKey(index: Int, screen: Screen): String = "$index|${screen.toToken()}"

/** Scales and rounds a page slightly while the predictive back gesture is in progress. */
private fun Modifier.backSwipeLayer(progress: Float): Modifier = graphicsLayer {
    val amount = progress.coerceIn(0f, 1f)
    scaleX = 1f - 0.08f * amount
    scaleY = 1f - 0.08f * amount
    translationX = 24.dp.toPx() * amount
    shape = RoundedCornerShape(32.dp * amount)
    clip = amount > 0f
}
