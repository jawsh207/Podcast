package app.listen.podcast.ui

import android.app.Application
import android.net.Uri
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.listen.podcast.R
import app.listen.podcast.data.BackgroundRefresh
import app.listen.podcast.data.BackupContents
import app.listen.podcast.data.BackupProblem
import app.listen.podcast.data.Chapter
import app.listen.podcast.data.Episode
import app.listen.podcast.data.PLAYBACK_SPEEDS
import app.listen.podcast.data.ShowSettings
import app.listen.podcast.data.playFrom
import app.listen.podcast.data.speedOf
import app.listen.podcast.data.withShowSettings
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.PodcastRepository
import app.listen.podcast.data.Settings
import app.listen.podcast.data.StoredState
import app.listen.podcast.data.ThemeMode
import app.listen.podcast.data.Topic
import app.listen.podcast.data.continueListening
import app.listen.podcast.data.discoverKey
import app.listen.podcast.data.friendlyError
import app.listen.podcast.data.hasFeedUrl
import app.listen.podcast.data.isFeedUrl
import app.listen.podcast.data.newEpisodes
import app.listen.podcast.data.queueToRestore
import app.listen.podcast.data.sameShow
import app.listen.podcast.data.subscribed
import app.listen.podcast.data.unsubscribed
import app.listen.podcast.data.withProgress
import app.listen.podcast.data.withRecent
import app.listen.podcast.data.withSearch
import app.listen.podcast.playback.AudioChapters
import app.listen.podcast.playback.PlaybackController
import app.listen.podcast.playback.QueueItem
import app.listen.podcast.work.BackgroundRefreshScheduler
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Whether something is being loaded, and what went wrong the last time. */
data class LoadState(val loading: Boolean = false, val error: String? = null)

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<Podcast> = emptyList(),
    val error: String? = null,
    val hasSearched: Boolean = false,
    val addingFeed: Boolean = false,
    val feedError: String? = null,
)

/** The episodes of one show that are too old to be kept on the phone. */
data class OlderEpisodes(
    val showId: String,
    val loading: Boolean = true,
    val episodes: List<Episode> = emptyList(),
    val error: String? = null,
)

/** What the Home tab shows from the listener's own library. */
data class HomeUiState(
    val continueListening: List<Episode> = emptyList(),
    val newEpisodes: List<Episode> = emptyList(),
    val shows: List<Podcast> = emptyList(),
)

sealed interface AppEvent {
    data class OpenShow(val id: String) : AppEvent
    data class Message(@param:StringRes val text: Int) : AppEvent

    /** A message with a number in it. */
    data class Count(@param:PluralsRes val text: Int, val count: Int) : AppEvent

    /** Something went wrong, already put into words. */
    data class Problem(val text: String) : AppEvent

    /** [show] was unfollowed, which can still be undone. */
    data class Unfollowed(val show: Podcast) : AppEvent

    /** The player was closed with more up next; [queue] is everything it had, which can still be undone. */
    data class QueueClosed(val queue: List<Episode>) : AppEvent
}

class PodcastViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = PodcastRepository.get(application)
    private val controller = PlaybackController(application, viewModelScope)

    val stored: StateFlow<StoredState> = repository.state
    val ready: StateFlow<Boolean> = repository.ready
    val downloads = repository.downloads.progress
    val player = controller.state
    val position = controller.position

    /** The Home rows, worked out again only when something in them can have changed. */
    val home: StateFlow<HomeUiState> = stored
        .distinctUntilChanged { old, new ->
            old.subscriptions === new.subscriptions && old.episodesByPodcast === new.episodesByPodcast &&
                old.recent === new.recent && old.playedIds === new.playedIds && old.positions === new.positions
        }
        .map(::homeFrom)
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    private val _explore = MutableStateFlow<Map<String, LoadState>>(emptyMap())

    /** Loading state of each Explore row, by [discoverKey]. The shows themselves are in [stored]. */
    val explore: StateFlow<Map<String, LoadState>> = _explore.asStateFlow()

    private val _shows = MutableStateFlow<Map<String, LoadState>>(emptyMap())

    /** Loading state of each opened show, by id. */
    val shows: StateFlow<Map<String, LoadState>> = _shows.asStateFlow()

    private val _opened = MutableStateFlow<Map<String, Podcast>>(emptyMap())

    /** Shows opened from a search result or an Explore card, until their feed has been saved. */
    val opened: StateFlow<Map<String, Podcast>> = _opened.asStateFlow()

    private val _older = MutableStateFlow<OlderEpisodes?>(null)

    /** The older episodes last asked for. Only one show's are kept, since there can be thousands. */
    val older: StateFlow<OlderEpisodes?> = _older.asStateFlow()
    private var olderJob: Job? = null

    private val _chapters = MutableStateFlow<List<Chapter>>(emptyList())

    /** The chapters of the episode in the player, or none. */
    val chapters: StateFlow<List<Chapter>> = _chapters.asStateFlow()

    private val _backup = MutableStateFlow<BackupContents?>(null)

    /** A backup that was opened and is waiting for a yes before it replaces the library. */
    val backup: StateFlow<BackupContents?> = _backup.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _search = MutableStateFlow(SearchUiState())
    val search: StateFlow<SearchUiState> = _search.asStateFlow()

    private val _events = Channel<AppEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val loadedTopics = mutableSetOf<String>()
    private var searchJob: Job? = null
    private var feedJob: Job? = null
    private var linkJob: Job? = null

    init {
        viewModelScope.launch {
            if (!repository.load()) {
                _events.send(AppEvent.Message(R.string.library_unreadable))
                return@launch
            }
            val saved = stored.value
            BackgroundRefreshScheduler.update(application, saved.settings.backgroundRefresh)
            if (saved.settings.refreshOnOpen) refreshSubscriptions(quietly = true)
        }
        viewModelScope.launch { repository.downloads.watch() }
        viewModelScope.launch {
            player.map { it.current?.episodeId }.distinctUntilChanged().collectLatest { id ->
                _chapters.value = emptyList()
                if (id != null) findChapters(id)
            }
        }
    }

    /** Shows the feed's chapters, or the ones in the audio file once it has been opened. */
    private suspend fun findChapters(episodeId: String) {
        repository.load()
        val listed = findEpisode(episodeId)?.let { repository.chapters(it) }.orEmpty()
        if (listed.isNotEmpty()) {
            _chapters.value = listed
        } else {
            AudioChapters.found.collect { found ->
                if (found?.episodeId == episodeId) _chapters.value = found.chapters
            }
        }
    }

    /** Finds an episode by its id, whether it's saved or among the older ones on screen. */
    fun findEpisode(id: String): Episode? =
        repository.findEpisode(id) ?: _older.value?.episodes?.firstOrNull { it.id == id }?.also(repository::keep)

    private fun homeFrom(saved: StoredState): HomeUiState {
        val newest = saved.episodesByPodcast.mapValues { (_, list) -> list.maxOfOrNull { it.publishedAt } ?: 0L }
        return HomeUiState(
            continueListening = saved.continueListening(),
            newEpisodes = saved.newEpisodes(60).filter { it.id !in saved.playedIds }.take(20),
            shows = saved.subscriptions.sortedByDescending { newest[it.id] ?: 0L },
        )
    }

    private fun message(@StringRes text: Int) {
        _events.trySend(AppEvent.Message(text))
    }

    // ---- Explore ----

    /**
     * Loads a topic's row, or the well-known shows when [topic] is null. Saved shows stay on screen
     * meanwhile. Each row loads once while the app runs, unless [again] is set.
     */
    fun loadTopic(topic: Topic?, again: Boolean = false) {
        val key = discoverKey(topic?.name)
        if (_explore.value[key]?.loading == true) return
        if (!again && key in loadedTopics) return
        val saved = stored.value
        if (!again && !saved.settings.refreshOnOpen && !saved.discoverByTopic[key].isNullOrEmpty()) return
        loadedTopics += key
        _explore.update { it + (key to LoadState(loading = true)) }
        viewModelScope.launch {
            val error = errorOf { repository.refreshTopic(topic) }
            _explore.update { it + (key to LoadState(error = error)) }
        }
    }

    // ---- Search ----

    fun prepareSearch() {
        searchJob?.cancel()
        feedJob?.cancel()
        _search.value = SearchUiState()
    }

    fun search(query: String) {
        searchJob?.cancel()
        feedJob?.cancel()
        val term = query.trim()
        val remote = term.length >= 2 && !isFeedUrl(term)
        _search.value = SearchUiState(query = query, loading = remote)
        if (!remote) return
        searchJob = viewModelScope.launch {
            delay(450)
            try {
                val found = repository.search(term)
                _search.update { it.copy(loading = false, results = found, hasSearched = true) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _search.update { it.copy(loading = false, error = friendlyError(error), hasSearched = true) }
            }
        }
    }

    /** Remembers the current search, once a result was opened or Search was pressed. */
    fun rememberSearch() {
        val term = _search.value.query
        if (!isFeedUrl(term)) repository.edit { it.withSearch(term) }
    }

    fun forgetSearch(term: String) = repository.edit { it.copy(searches = it.searches - term) }

    fun addFeed(url: String) {
        if (_search.value.addingFeed) return
        val known = stored.value.subscriptions.firstOrNull { it.hasFeedUrl(url) }
        if (known != null) {
            openShow(known)
            _events.trySend(AppEvent.OpenShow(known.id))
            return
        }
        _search.update { it.copy(addingFeed = true, feedError = null) }
        feedJob = viewModelScope.launch {
            try {
                val show = repository.addFeed(url).podcast
                _search.update { it.copy(addingFeed = false) }
                _events.send(AppEvent.OpenShow(show.id))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _search.update { it.copy(addingFeed = false, feedError = friendlyError(error)) }
            }
        }
    }

    /** Opens the show behind a link from another app. It isn't followed unless the listener does so. */
    fun openLink(text: String) {
        linkJob?.cancel()
        message(R.string.opening_link)
        linkJob = viewModelScope.launch {
            try {
                _events.send(AppEvent.OpenShow(repository.openLink(text).podcast.id))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _events.send(AppEvent.Problem(friendlyError(error)))
            }
        }
    }

    // ---- Shows ----

    /** Gets a show ready to open and looks for new episodes. Returns the id to open it by. */
    fun openShow(podcast: Podcast): String {
        val show = repository.resolve(podcast)
        _opened.update { it + (show.id to show) }
        refreshShow(show.id)
        return show.id
    }

    private fun showById(id: String): Podcast? =
        stored.value.subscriptions.firstOrNull { it.id == id }
            ?: stored.value.podcastCache[id]
            ?: _opened.value[id]

    fun refreshShow(id: String) {
        if (_shows.value[id]?.loading == true) return
        _shows.update { it + (id to LoadState(loading = true)) }
        viewModelScope.launch {
            repository.load()
            val show = showById(id)
            val error = if (show == null) {
                getApplication<Application>().getString(R.string.show_not_saved)
            } else {
                errorOf { repository.refreshShow(show) }
            }
            _shows.update { it + (id to LoadState(error = error)) }
        }
    }

    /** Reads the whole feed of a show, for the episodes before the ones that are kept. */
    fun loadOlder(podcast: Podcast) {
        olderJob?.cancel()
        _older.value = OlderEpisodes(podcast.id)
        olderJob = viewModelScope.launch {
            var episodes = emptyList<Episode>()
            val error = errorOf { episodes = repository.allEpisodes(podcast) }
            _older.value = OlderEpisodes(podcast.id, loading = false, episodes = episodes, error = error)
        }
    }

    fun followAgain(show: Podcast) = repository.edit { it.subscribed(show, show.subscribedAt) }

    fun toggleSubscription(podcast: Podcast) {
        val followed = stored.value.subscriptions.firstOrNull { it.sameShow(podcast) }
        if (followed != null) {
            repository.edit { it.unsubscribed(followed) }
            _events.trySend(AppEvent.Unfollowed(followed))
            return
        }
        repository.edit { it.subscribed(podcast, System.currentTimeMillis()) }
        // Its episodes are wanted on Home straight away.
        viewModelScope.launch { errorOf { repository.refreshShow(podcast) } }
    }

    /** Follows the shows in an OPML file from another app, then reads their episodes. */
    fun importSubscriptions(file: Uri) {
        viewModelScope.launch {
            val result = try {
                repository.importOpml(file)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message(R.string.import_failed)
                return@launch
            }
            if (result.found == 0) {
                message(R.string.import_empty)
                return@launch
            }
            if (result.added.isEmpty()) {
                message(R.string.import_nothing_new)
                return@launch
            }
            _events.send(AppEvent.Count(R.plurals.import_added, result.added.size))
            _refreshing.first { !it }
            refreshSubscriptions(only = result.added)
        }
    }

    /** Writes the followed shows to [file] as OPML. */
    fun exportSubscriptions(file: Uri) {
        viewModelScope.launch {
            try {
                _events.send(AppEvent.Count(R.plurals.exported, repository.exportOpml(file)))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message(R.string.export_failed)
            }
        }
    }

    fun nothingToExport() = message(R.string.export_empty)

    /** Saves the library and settings to [file]. */
    fun backUp(file: Uri) {
        viewModelScope.launch {
            try {
                _events.send(AppEvent.Count(R.plurals.backed_up, repository.backUp(file)))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message(R.string.backup_failed)
            }
        }
    }

    /** Opens a backup and asks whether to restore it, through [backup]. */
    fun openBackup(file: Uri) {
        viewModelScope.launch {
            try {
                _backup.value = repository.readBackup(file)
            } catch (error: CancellationException) {
                throw error
            } catch (problem: BackupProblem) {
                message(if (problem.newer) R.string.backup_newer else R.string.backup_not_one)
            } catch (_: Exception) {
                message(R.string.backup_unreadable)
            }
        }
    }

    fun closeBackup() {
        _backup.value = null
    }

    /** Replaces everything with the opened backup, then reads the shows' episodes from their feeds. */
    fun restoreBackup(notificationsAllowed: Boolean) {
        val opened = _backup.value ?: return
        _backup.value = null
        val settings = opened.state.settings
        val usable = settings.copy(notifyNewEpisodes = settings.notifyNewEpisodes && notificationsAllowed)
        viewModelScope.launch {
            repository.load()
            controller.clear()
            // The player's last position and empty queue are saved first, so they can't replace the backup's.
            delay(500)
            if (!repository.restore(opened.copy(state = opened.state.copy(settings = usable)))) {
                message(R.string.restore_failed)
                return@launch
            }
            val restored = stored.value
            val queue = restored.queueToRestore()
            if (queue.isNotEmpty()) {
                controller.load(
                    queue.map { it to repository.downloads.fileFor(it.id) },
                    restored.playFrom(queue.first()),
                    restored.speedOf(queue.first().podcastId),
                )
            }
            BackgroundRefreshScheduler.update(getApplication(), restored.settings.backgroundRefresh)
            message(R.string.restored)
            _refreshing.first { !it }
            refreshSubscriptions()
        }
    }

    /** Looks for new episodes of every followed show, or of [only] these. */
    fun refreshSubscriptions(quietly: Boolean = false, only: List<Podcast>? = null) {
        if (_refreshing.value) return
        if (stored.value.subscriptions.isEmpty()) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                val result = repository.refreshSubscriptions(only)
                when {
                    quietly || result.failed == 0 -> Unit
                    result.updated == 0 -> message(R.string.refresh_failed)
                    else -> message(R.string.refresh_partly_failed)
                }
            } finally {
                _refreshing.value = false
            }
        }
    }

    // ---- Playback ----

    /** Plays [episode] from where it was left, or pauses it when it's the one playing. */
    fun play(episode: Episode) {
        if (player.value.current?.episodeId == episode.id) {
            controller.togglePlayback()
            return
        }
        repository.keep(episode)
        viewModelScope.launch {
            repository.load()
            val saved = stored.value
            val start = saved.playFrom(episode)
            repository.edit {
                it.withRecent(episode).withProgress(episode.id, start, System.currentTimeMillis(), played = false)
            }
            controller.play(episode, repository.downloads.fileFor(episode.id), start, saved.speedOf(episode.podcastId))
        }
    }

    fun playNext(episode: Episode) = enqueue(episode, next = true)

    fun addToQueue(episode: Episode) = enqueue(episode, next = false)

    private fun enqueue(episode: Episode, next: Boolean) {
        repository.keep(episode)
        val saved = stored.value
        controller.enqueue(
            episode,
            repository.downloads.fileFor(episode.id),
            saved.playFrom(episode),
            saved.speedOf(episode.podcastId),
            next,
        )
        message(if (next) R.string.queued_next else R.string.queued_last)
    }

    fun playFromQueue(item: QueueItem) {
        controller.playFromQueue(item, findEpisode(item.episodeId)?.let(stored.value::playFrom) ?: 0L)
    }

    fun moveInQueue(item: QueueItem, place: Int) = controller.moveInQueue(item, place)

    fun removeFromQueue(item: QueueItem) = controller.removeFromQueue(item)

    fun togglePlayback() = controller.togglePlayback()

    /** Stops playback and empties the queue. With more up next, it can be undone. */
    fun closePlayer() {
        val state = player.value
        val queue = (listOfNotNull(state.current) + state.upNext).mapNotNull { findEpisode(it.episodeId) }
        controller.clear()
        if (state.upNext.isNotEmpty()) _events.trySend(AppEvent.QueueClosed(queue))
    }

    /** Puts back the [queue] that [closePlayer] emptied, paused, unless something else has been played since. */
    fun reopenPlayer(queue: List<Episode>) {
        val first = queue.firstOrNull() ?: return
        queue.forEach(repository::keep)
        val saved = stored.value
        controller.load(queue.map { it to repository.downloads.fileFor(it.id) }, saved.playFrom(first), saved.speedOf(first.podcastId))
    }

    fun seekTo(positionMs: Long) = controller.seekTo(positionMs)

    fun skipBack() = controller.seekBy(-stored.value.settings.skipBackSeconds * 1_000L)

    fun skipForward() = controller.seekBy(stored.value.settings.skipForwardSeconds * 1_000L)

    /** The usual speed, for every show without its own. */
    fun setPlaybackSpeed(speed: Float) {
        if (stored.value.showSettings[currentShow()]?.speed == null) controller.setSpeed(speed)
        updateSettings { it.copy(speed = speed) }
    }

    /** Sets how [showId] is played; the player follows by itself. */
    fun setShowSettings(showId: String, show: ShowSettings) = repository.edit { it.withShowSettings(showId, show) }

    private fun currentShow(): String? = player.value.current?.let { findEpisode(it.episodeId) }?.podcastId

    /** Goes to the next speed: the playing show's own if it has one, or else the usual one. */
    fun cyclePlaybackSpeed() {
        val current = player.value.speed
        val index = PLAYBACK_SPEEDS.indexOfFirst { abs(it - current) < 0.01f }
        val next = PLAYBACK_SPEEDS[(index + 1) % PLAYBACK_SPEEDS.size]
        val show = currentShow()
        val own = stored.value.showSettings[show]
        if (show != null && own?.speed != null) {
            controller.setSpeed(next)
            setShowSettings(show, own.copy(speed = next))
        } else {
            setPlaybackSpeed(next)
        }
    }

    fun togglePlayed(episode: Episode) {
        val played = episode.id !in stored.value.playedIds
        val loaded = player.value.current?.episodeId == episode.id
        if (loaded) controller.pause()
        if (loaded && !played) controller.seekTo(0L)
        repository.edit { state ->
            val position = if (played) state.positions[episode.id] ?: 0L else 0L
            state.withProgress(episode.id, position, System.currentTimeMillis(), played)
        }
    }

    // ---- Downloads ----

    fun download(episode: Episode) = repository.downloads.start(episode)

    fun removeDownload(episode: Episode) {
        controller.streamInstead(episode)
        repository.downloads.remove(episode.id)
    }

    /** Turns automatic downloads of a followed show's new episodes on or off. */
    fun toggleAutoDownload(podcast: Podcast) {
        if (stored.value.settings.autoDownloadAll) {
            message(R.string.auto_download_all_on)
            return
        }
        val on = podcast.id !in stored.value.autoDownload
        repository.edit { it.copy(autoDownload = if (on) it.autoDownload + podcast.id else it.autoDownload - podcast.id) }
        if (on) {
            needBackgroundUpdates { it }
            message(R.string.auto_download_on)
        }
    }

    // ---- Settings ----

    private fun updateSettings(transform: (Settings) -> Settings) {
        viewModelScope.launch { repository.updateSettings(transform) }
    }

    fun setTheme(theme: ThemeMode) = updateSettings { it.copy(theme = theme) }

    fun setSkipBack(seconds: Int) = updateSettings { it.copy(skipBackSeconds = seconds) }

    fun setSkipForward(seconds: Int) = updateSettings { it.copy(skipForwardSeconds = seconds) }

    fun setWifiOnly(wifiOnly: Boolean) = updateSettings { it.copy(wifiOnlyDownloads = wifiOnly) }

    fun setRefreshOnOpen(enabled: Boolean) = updateSettings { it.copy(refreshOnOpen = enabled) }

    fun setBackgroundRefresh(mode: BackgroundRefresh) {
        viewModelScope.launch {
            val saved = repository.updateSettings { it.copy(backgroundRefresh = mode) }
            if (saved) BackgroundRefreshScheduler.update(getApplication(), mode)
        }
    }

    /** Turns new-episode notifications on or off. */
    fun setNotify(on: Boolean) =
        if (on) needBackgroundUpdates { it.copy(notifyNewEpisodes = true) } else updateSettings { it.copy(notifyNewEpisodes = false) }

    /** Turns automatic downloads for every followed show on or off. */
    fun setAutoDownloadAll(on: Boolean) =
        if (on) needBackgroundUpdates { it.copy(autoDownloadAll = true) } else updateSettings { it.copy(autoDownloadAll = false) }

    fun setSkipSilence(on: Boolean) = updateSettings { it.copy(skipSilence = on) }

    fun setDeleteFinished(on: Boolean) = updateSettings { it.copy(deleteFinished = on) }

    /** Makes a [change] that only works with background updates, so those start too when they were off. */
    private fun needBackgroundUpdates(change: (Settings) -> Settings) {
        viewModelScope.launch {
            val saved = repository.updateSettings {
                val updates = it.backgroundRefresh
                change(it).copy(backgroundRefresh = if (updates == BackgroundRefresh.Off) BackgroundRefresh.Every6Hours else updates)
            }
            if (saved) BackgroundRefreshScheduler.update(getApplication(), stored.value.settings.backgroundRefresh)
        }
    }

    fun notificationsRefused() = message(R.string.notify_not_allowed)

    /** Runs [block] and returns what went wrong in words, or null when nothing did. */
    private suspend fun errorOf(block: suspend () -> Unit): String? = try {
        block()
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        friendlyError(error)
    }

    override fun onCleared() {
        controller.release()
        super.onCleared()
    }
}
