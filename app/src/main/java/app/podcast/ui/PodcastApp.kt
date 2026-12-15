package app.podcast.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.data.Podcast
import app.podcast.ui.components.BottomBar
import app.podcast.ui.components.LocalMiniArtwork
import app.podcast.ui.components.MiniArtworkAnchor
import app.podcast.ui.components.MiniPlayer
import app.podcast.ui.components.SearchPill
import app.podcast.ui.downloads.DownloadsTab
import app.podcast.ui.episodes.EpisodesTab
import app.podcast.ui.home.DiscoverTab
import app.podcast.ui.player.PlayerScreen
import app.podcast.ui.search.SearchScreen
import app.podcast.ui.settings.LicenseScreen
import app.podcast.ui.settings.SettingsScreen
import app.podcast.ui.show.ShowScreen
import app.podcast.ui.subscriptions.SubscriptionsTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The bottom tabs, in order. Home is discovery, then the listener's library. */
enum class Tab(@param:StringRes val label: Int, val icon: ImageVector, val selectedIcon: ImageVector) {
    Home(R.string.tab_home, Icons.Outlined.Home, Icons.Filled.Home),
    Subscriptions(R.string.tab_subscriptions, Icons.Outlined.Subscriptions, Icons.Filled.Subscriptions),
    Episodes(R.string.tab_episodes, Icons.Outlined.PlayCircle, Icons.Filled.PlayCircle),
    Downloads(R.string.tab_downloads, Icons.Outlined.Download, Icons.Filled.Download),
}

/**
 * Root of the app. Screens live in a back stack with Home at the bottom. The full player is drawn
 * as an animated overlay above the screen below it, which stays composed underneath while the
 * player shrinks onto the mini artwork. Screens enter and leave on springs; predictive back gives
 * the current screen a small receding scale.
 */
@Composable
fun PodcastApp(viewModel: PodcastViewModel, openPlayerRequest: Int = 0) {
    AskForNotifications()

    val stack = rememberBackStack()
    val saved = rememberSaveableStateHolder()
    var playerMinimized by remember { mutableStateOf(false) }
    var playerReopenTicket by remember { mutableIntStateOf(0) }
    var playerCloseTicket by remember { mutableIntStateOf(0) }
    // Show the full player, whether it is closed, minimised, or still shrinking away.
    val showPlayer: () -> Unit = {
        playerMinimized = false
        playerReopenTicket += 1
        playerCloseTicket = 0
        if (stack.lastOrNull() != Screen.Player) stack.add(Screen.Player)
    }
    val open: (Screen) -> Unit = { screen ->
        if (screen == Screen.Player) {
            showPlayer()
        } else if (stack.last() != screen) {
            stack.add(screen)
        }
    }
    // A tap on the playback notification opens Now playing.
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) showPlayer()
    }
    val back: () -> Unit = {
        if (stack.size > 1) {
            saved.removeState(stackKey(stack.lastIndex, stack.last()))
            stack.removeAt(stack.lastIndex)
        }
    }
    // Back on Now playing asks the player to shrink first; other screens pop normally.
    val closeTop: () -> Unit = {
        if (stack.lastOrNull() == Screen.Player) playerCloseTicket += 1 else back()
    }
    // Track Android's predictive back gesture so the top screen can recede while the user swipes.
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = stack.size > 1) { events ->
        try {
            events.collect { backProgress = it.progress }
            closeTop()
        } catch (error: CancellationException) {
            throw error
        } finally {
            backProgress = 0f
        }
    }

    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val artworkAnchor = remember { MiniArtworkAnchor() }

    // A pasted RSS link can open a show after the feed is read.
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is AppEvent.OpenShow -> open(Screen.Show(event.id))
                AppEvent.Back -> closeTop()
            }
        }
    }

    val miniPlayer: @Composable () -> Unit = {
        MiniPlayer(
            playback = playback,
            onClick = { open(Screen.Player) },
            onPlayPause = viewModel::togglePlayPause,
        )
    }

    val screenContent: @Composable (Screen) -> Unit = { screen ->
        when (screen) {
            Screen.Home -> Home(
                viewModel = viewModel,
                tab = tab,
                onTabChange = { tab = it },
                open = open,
                miniPlayer = miniPlayer,
                backEnabled = stack.size == 1,
            )

            Screen.Search -> SearchScreen(
                viewModel = viewModel,
                onBack = back,
                onOpenShow = { podcast -> openShow(viewModel, open, podcast) },
            )

            is Screen.Show -> {
                // After process death only the show id is restored.
                LaunchedEffect(screen.id) { viewModel.ensureShow(screen.id) }
                ShowScreen(
                    viewModel = viewModel,
                    onBack = back,
                    onOpenPlayer = { open(Screen.Player) },
                )
            }

            Screen.Player -> PlayerScreen(
                viewModel = viewModel,
                onBack = {
                    playerMinimized = true
                    back()
                },
                reopenTicket = playerReopenTicket,
                closeTicket = playerCloseTicket,
            )

            Screen.Settings -> SettingsScreen(
                settings = stored.settings,
                onTheme = viewModel::setTheme,
                onSkipBack = viewModel::setSkipBack,
                onSkipForward = viewModel::setSkipForward,
                onSpeed = viewModel::setPlaybackSpeed,
                onPlayButtonOnCards = viewModel::setPlayButtonOnCards,
                onWifiOnly = viewModel::setWifiOnly,
                onRefreshOnOpen = viewModel::setRefreshOnOpen,
                onBackgroundRefresh = viewModel::setBackgroundRefresh,
                onBack = back,
                onLicenses = { open(Screen.Licenses) },
            )

            Screen.Licenses -> LicenseScreen(onBack = back)
        }
    }

    CompositionLocalProvider(LocalMiniArtwork provides artworkAnchor) {
        Box(Modifier.fillMaxSize()) {
            val playerOnTop = stack.lastOrNull() == Screen.Player && stack.size > 1
            val underIndex = if (playerOnTop) stack.lastIndex - 1 else stack.lastIndex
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
            val underlay = stack[underIndex]
            if (underlay != Screen.Home) {
                Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { miniPlayer() }
            }
            var previousDepth by remember { mutableIntStateOf(stack.size) }
            val addedScreen = stack.size > previousDepth
            SideEffect { previousDepth = stack.size }
            AnimatedContent(
                targetState = if (playerOnTop) stack.lastIndex to stack.last() else null,
                contentKey = { entry -> entry?.let { (position, screen) -> stackKey(position, screen) } },
                transitionSpec = { playerMotion(initialState, targetState, addedScreen, playerMinimized) },
                label = "player",
            ) { entry ->
                val (position, screen) = entry ?: return@AnimatedContent
                Box(Modifier.fillMaxSize().backSwipeLayer(if (position == stack.lastIndex) backProgress else 0f)) {
                    saved.SaveableStateProvider(stackKey(position, screen)) { screenContent(screen) }
                }
            }
        }
    }
}

private fun openShow(viewModel: PodcastViewModel, open: (Screen) -> Unit, podcast: Podcast) {
    val show = viewModel.openPodcast(podcast)
    open(Screen.Show(show.id))
}

/**
 * The bottom tabs, as swipeable pages, as in Clock. The search bar sits above every tab with
 * the settings shortcut at its end, and the mini player sits just above the bottom bar.
 */
@Composable
private fun Home(
    viewModel: PodcastViewModel,
    tab: Tab,
    onTabChange: (Tab) -> Unit,
    open: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
    backEnabled: Boolean,
) {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = tab.ordinal) { Tab.entries.size }
    // targetPage, not currentPage, so the bar and FAB follow a swipe as soon as it is let go.
    val current = Tab.entries[pager.targetPage]
    LaunchedEffect(pager.settledPage) { onTabChange(Tab.entries[pager.settledPage]) }
    LaunchedEffect(tab) {
        if (pager.settledPage != tab.ordinal) pager.scrollToPage(tab.ordinal)
    }
    BackHandler(enabled = backEnabled && current != Tab.entries.first()) {
        scope.launch { pager.animateScrollToPage(Tab.entries.first().ordinal) }
    }

    val discover by viewModel.discover.collectAsStateWithLifecycle()

    Scaffold(
        // Pinned above the tabs, as in Clock: pages scroll behind it.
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
                    trailing = {
                        IconButton(onClick = { open(Screen.Settings) }) {
                            Icon(Icons.Rounded.Settings, stringResource(R.string.settings))
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            when (current) {
                Tab.Home -> FloatingActionButton(onClick = { viewModel.loadDiscover(discover.topic) }) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.refresh))
                }

                Tab.Subscriptions -> FloatingActionButton(onClick = { viewModel.refreshSubscriptions() }) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.refresh))
                }

                else -> Unit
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
                            onClick = { scope.launch { pager.animateScrollToPage(entry.ordinal) } },
                            icon = {
                                Icon(
                                    if (selected) entry.selectedIcon else entry.icon,
                                    contentDescription = null,
                                )
                            },
                            label = { Text(stringResource(entry.label)) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            key = { Tab.entries[it] },
        ) { page ->
            when (Tab.entries[page]) {
                Tab.Home -> DiscoverTab(
                    viewModel = viewModel,
                    contentPadding = padding,
                    onOpenPodcast = { podcast -> openShow(viewModel, open, podcast) },
                )

                Tab.Subscriptions -> SubscriptionsTab(
                    viewModel = viewModel,
                    contentPadding = padding,
                    onOpenPodcast = { podcast -> openShow(viewModel, open, podcast) },
                    onFindPodcasts = { scope.launch { pager.animateScrollToPage(Tab.Home.ordinal) } },
                )

                Tab.Episodes -> EpisodesTab(
                    viewModel = viewModel,
                    contentPadding = padding,
                    onOpenPlayer = { open(Screen.Player) },
                    onFindPodcasts = { scope.launch { pager.animateScrollToPage(Tab.Home.ordinal) } },
                )

                Tab.Downloads -> DownloadsTab(
                    viewModel = viewModel,
                    contentPadding = padding,
                    onOpenPlayer = { open(Screen.Player) },
                    onFindPodcasts = { scope.launch { pager.animateScrollToPage(Tab.Home.ordinal) } },
                )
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
 */
private fun AnimatedContentTransitionScope<Pair<Int, Screen>?>.playerMotion(
    initial: Pair<Int, Screen>?,
    target: Pair<Int, Screen>?,
    addedScreen: Boolean,
    minimized: Boolean,
): ContentTransform {
    val rise = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
    val fadeCurve = spring<Float>(stiffness = Spring.StiffnessMedium)
    val motion = when {
        target == null && minimized -> EnterTransition.None togetherWith ExitTransition.None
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
private fun stackKey(index: Int, screen: Screen): String = "entry-$index-${screen.javaClass.simpleName}-$screen"

/** Scales and rounds a page slightly while the predictive back gesture is in progress. */
private fun Modifier.backSwipeLayer(progress: Float): Modifier = graphicsLayer {
    val amount = progress.coerceIn(0f, 1f)
    scaleX = 1f - 0.08f * amount
    scaleY = 1f - 0.08f * amount
    translationX = 24.dp.toPx() * amount
    shape = RoundedCornerShape(32.dp * amount)
    clip = amount > 0f
}

/** Playback and downloads announce themselves with notifications, which need permission. */
@Composable
private fun AskForNotifications() {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!asked && !granted) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
