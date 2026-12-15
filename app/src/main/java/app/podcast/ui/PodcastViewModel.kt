package app.podcast.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.podcast.data.BackgroundRefresh
import app.podcast.data.DownloadProgress
import app.podcast.data.DownloadRecord
import app.podcast.data.DownloadState
import app.podcast.data.Episode
import app.podcast.data.FeedResult
import app.podcast.data.PLAYBACK_SPEEDS
import app.podcast.data.Podcast
import app.podcast.data.PodcastRepository
import app.podcast.data.Settings
import app.podcast.data.StoredState
import app.podcast.data.ThemeMode
import app.podcast.data.discoverKey
import app.podcast.data.friendlyError
import app.podcast.data.hasFeedUrl
import app.podcast.data.isFeedUrl
import app.podcast.data.mergePodcast
import app.podcast.data.sameShow
import app.podcast.playback.PlaybackController
import app.podcast.work.BackgroundRefreshScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class DiscoverUiState(
    val loading: Boolean = false,
    val shows: List<Podcast> = emptyList(),
    val error: String? = null,
    val topic: String? = null,
)

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<Podcast> = emptyList(),
    val error: String? = null,
    val hasSearched: Boolean = false,
    val addingFeed: Boolean = false,
    val feedError: String? = null,
)

data class ShowUiState(
    val podcast: Podcast? = null,
    val episodes: List<Episode> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

data class PlaybackUiState(
    val episode: Episode? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val error: String? = null,
)

sealed interface AppEvent {
    data class OpenShow(val id: String) : AppEvent
    data object Back : AppEvent
}

class PodcastViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = PodcastRepository.get(application)

    val stored: StateFlow<StoredState> = repository.state

    private val _discover = MutableStateFlow(DiscoverUiState(loading = true))
    val discover: StateFlow<DiscoverUiState> = _discover.asStateFlow()

    private val _search = MutableStateFlow(SearchUiState())
    val search: StateFlow<SearchUiState> = _search.asStateFlow()

    private val _show = MutableStateFlow(ShowUiState())
    val show: StateFlow<ShowUiState> = _show.asStateFlow()

    private val _refreshingSubscriptions = MutableStateFlow(false)
    val refreshingSubscriptions: StateFlow<Boolean> = _refreshingSubscriptions.asStateFlow()

    private val _downloadUi = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val downloadUi: StateFlow<Map<String, DownloadProgress>> = _downloadUi.asStateFlow()

    private val _nowPlaying = MutableStateFlow<Episode?>(null)

    private val controller = PlaybackController(application, viewModelScope) { episodeId ->
        onEpisodeEnded(episodeId)
    }

    val playback: StateFlow<PlaybackUiState> =
        combine(_nowPlaying, controller.state, stored) { episode, player, saved ->
            val loaded = episode != null && player.mediaId == episode.id
            val matches = episode != null && (loaded || player.mediaId == null)
            val duration = when {
                loaded && player.durationMs > 0L -> player.durationMs
                else -> episode?.durationMs ?: 0L
            }
            val position = when {
                loaded -> player.positionMs
                matches -> episode?.let { startPositionFor(it, saved) } ?: 0L
                else -> 0L
            }
            PlaybackUiState(
                episode = episode,
                isPlaying = loaded && player.isPlaying,
                isBuffering = loaded && player.isBuffering,
                positionMs = if (duration > 0L) position.coerceAtMost(duration) else position,
                durationMs = duration,
                speed = if (loaded) player.speed else saved.settings.speed,
                error = if (matches || player.mediaId == null) player.error else null,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackUiState())

    private val _events = Channel<AppEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var discoverJob: Job? = null
    private var discoverRequest = 0
    private var searchJob: Job? = null
    private var feedJob: Job? = null
    private var showJob: Job? = null
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            val loaded = repository.load()
            val saved = repository.state.value
            if (loaded) {
                BackgroundRefreshScheduler.update(application, saved.settings.backgroundRefresh)
            }
            if (saved.settings.refreshOnOpen) {
                loadDiscover(null)
                if (saved.subscriptions.isNotEmpty()) refreshSubscriptions()
            } else {
                val cachedTop = saved.discoverByTopic[discoverKey(null)].orEmpty()
                _discover.value = DiscoverUiState(shows = cachedTop, topic = null)
            }
        }
        startDownloadPoller()
        startProgressSaver()
        restorePlaybackEpisode()
    }

    /**
     * When the activity is recreated while the playback service still holds an episode, put that
     * episode back into the UI state so the mini player and Now playing show what is loaded.
     */
    private fun restorePlaybackEpisode() {
        viewModelScope.launch {
            var attemptedMediaId: String? = null
            controller.state.collect { state ->
                val mediaId = state.mediaId ?: return@collect
                if (_nowPlaying.value != null || mediaId == attemptedMediaId) return@collect
                attemptedMediaId = mediaId
                repository.load()
                val saved = repository.state.value
                val episode = saved.downloads.firstOrNull { it.episode.id == mediaId }?.episode
                    ?: saved.episodesByPodcast.values.asSequence().flatten()
                        .firstOrNull { it.id == mediaId }
                if (episode != null) _nowPlaying.value = episode
            }
        }
    }

    // ---- Discovery ----

    fun loadDiscover(topic: String?) {
        discoverJob?.cancel()
        val request = ++discoverRequest
        val current = _discover.value
        val cached = stored.value.discoverByTopic[discoverKey(topic)].orEmpty()
        // Show saved data at once, then update it with the latest list in the background.
        val shown = if (current.topic == topic) {
            current.shows.ifEmpty { cached }
        } else {
            cached
        }
        _discover.value = DiscoverUiState(loading = true, shows = shown, topic = topic)
        discoverJob = viewModelScope.launch {
            val result = resultOf { repository.refreshDiscover(topic) }
            if (request != discoverRequest) return@launch
            result.onSuccess { shows ->
                _discover.value = DiscoverUiState(loading = false, shows = shows, topic = topic)
            }.onFailure { error ->
                _discover.update {
                    it.copy(loading = false, error = friendlyError(error), topic = topic)
                }
            }
        }
    }

    // ---- Search ----

    private fun cancelSearchJobs() {
        searchJob?.cancel()
        feedJob?.cancel()
        searchJob = null
        feedJob = null
    }

    fun prepareSearch() {
        cancelSearchJobs()
        _search.value = SearchUiState()
    }

    fun search(query: String) {
        cancelSearchJobs()
        val trimmed = query.trim()
        val remote = trimmed.isNotEmpty() && !isFeedUrl(trimmed)
        _search.value = SearchUiState(query = query, loading = remote)
        if (!remote) return

        searchJob = viewModelScope.launch {
            delay(400)
            val result = resultOf { repository.search(trimmed) }
            if (_search.value.query.trim() != trimmed) return@launch
            result.onSuccess { shows ->
                _search.update {
                    it.copy(
                        loading = false,
                        results = shows.distinctBy { show -> show.id },
                        error = null,
                        hasSearched = true,
                    )
                }
            }.onFailure { error ->
                _search.update {
                    it.copy(loading = false, error = friendlyError(error), hasSearched = true)
                }
            }
        }
    }

    fun addFeedFromUrl(url: String) {
        val clean = url.trim()
        if (!isFeedUrl(clean)) {
            _search.update {
                it.copy(feedError = "Enter a full RSS feed link that starts with http:// or https://.")
            }
            return
        }
        if (_search.value.addingFeed) return
        cancelSearchJobs()
        _search.update { it.copy(addingFeed = true, feedError = null) }

        feedJob = viewModelScope.launch {
            val existing = stored.value.subscriptions.firstOrNull { it.hasFeedUrl(clean) }
            if (existing != null) {
                _search.update { it.copy(addingFeed = false) }
                openPodcast(existing)
                _events.send(AppEvent.OpenShow(existing.id))
                return@launch
            }

            val result = resultOf { repository.feedFromUrl(clean) }
            result.onSuccess { feed ->
                val saved = repository.saveFeed(feed.podcast, feed.episodes)
                _search.update { it.copy(addingFeed = false) }
                openPodcast(saved.podcast, prefetched = saved.episodes)
                _events.send(AppEvent.OpenShow(saved.podcast.id))
            }.onFailure { error ->
                _search.update { it.copy(addingFeed = false, feedError = friendlyError(error)) }
            }
        }
    }

    // ---- Show details and subscriptions ----

    /** Opens a show from a directory card, saved copy or search result. */
    fun openPodcast(podcast: Podcast, prefetched: List<Episode>? = null): Podcast {
        showJob?.cancel()
        val resolved = repository.resolvePodcast(podcast)
        val cachedShow = stored.value.podcastCache[resolved.id]
        // Prefer saved feed details for display, filling any gaps from the tapped card.
        val shownPodcast = if (cachedShow != null) mergePodcast(resolved, cachedShow) else resolved
        val cached = prefetched ?: stored.value.episodesByPodcast[resolved.id].orEmpty()
        val canFetch = prefetched == null && shownPodcast.feedUrl.isNotBlank()
        _show.value = ShowUiState(
            podcast = shownPodcast,
            episodes = cached,
            loading = canFetch && cached.isEmpty(),
            refreshing = canFetch && cached.isNotEmpty(),
            loaded = prefetched != null || cached.isNotEmpty() || !canFetch,
        )
        if (canFetch) fetchShow(shownPodcast)
        return resolved
    }

    private fun fetchShow(podcast: Podcast) {
        showJob = viewModelScope.launch {
            val result = resultOf { repository.fetchAndSaveFeed(podcast) }
            if (_show.value.podcast?.sameShow(podcast) != true) return@launch
            result.onSuccess { feed -> updateOpenShow(feed) }.onFailure { error ->
                _show.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        error = friendlyError(error),
                    )
                }
            }
        }
    }

    /** Replaces the open show screen with a freshly saved feed, if that show is on screen. */
    private fun updateOpenShow(feed: FeedResult) {
        if (_show.value.podcast?.sameShow(feed.podcast) != true) return
        _show.value = ShowUiState(
            podcast = feed.podcast,
            episodes = feed.episodes,
            loaded = true,
        )
    }

    fun refreshShow() {
        val current = _show.value
        val podcast = current.podcast ?: return
        showJob?.cancel()
        _show.update {
            it.copy(
                loading = it.episodes.isEmpty(),
                refreshing = it.episodes.isNotEmpty(),
                error = null,
            )
        }
        fetchShow(podcast)
    }

    /** Restores the show screen after process death, when only its id was saved. */
    fun ensureShow(id: String) {
        if (_show.value.podcast?.id == id) return
        viewModelScope.launch {
            repository.load()
            if (_show.value.podcast?.id == id) return@launch
            val saved = stored.value
            val subscription = saved.subscriptions.firstOrNull { it.id == id }
            val cachedShow = saved.podcastCache[id]
            val known = cachedShow ?: subscription
            if (known != null) {
                openPodcast(known)
                return@launch
            }
            val cached = saved.episodesByPodcast[id].orEmpty()
            val downloaded = saved.downloads.firstOrNull { it.episode.podcastId == id }?.episode
            val first = cached.firstOrNull() ?: downloaded
            if (first != null) {
                _show.value = ShowUiState(
                    podcast = Podcast(
                        id = id,
                        title = first.podcastTitle,
                        artworkUrl = first.podcastArtworkUrl,
                        feedUrl = "",
                    ),
                    episodes = cached.ifEmpty { listOf(first) },
                    loaded = true,
                )
            } else {
                _events.send(AppEvent.Back)
            }
        }
    }

    fun toggleSubscription(podcast: Podcast) {
        viewModelScope.launch {
            if (repository.isSubscribed(podcast)) {
                repository.unsubscribe(podcast)
                return@launch
            }
            repository.subscribe(podcast)
            val result = resultOf { repository.fetchAndSaveFeed(podcast) }
            result.onSuccess { feed -> updateOpenShow(feed) }
        }
    }

    fun refreshSubscriptions() {
        if (refreshJob?.isActive == true) return
        if (stored.value.subscriptions.isEmpty()) return

        refreshJob = viewModelScope.launch {
            _refreshingSubscriptions.value = true
            try {
                repository.refreshSubscribedFeeds { feed -> updateOpenShow(feed) }
            } finally {
                _refreshingSubscriptions.value = false
            }
        }
    }

    // ---- Playback ----

    /** Shows an episode in the player without starting audio. */
    fun openEpisode(episode: Episode) {
        val current = _nowPlaying.value
        val player = controller.state.value
        if (current?.id == episode.id && (player.mediaId == episode.id || player.mediaId == null)) {
            return
        }
        controller.clear()
        _nowPlaying.value = episode
    }

    fun playEpisode(episode: Episode) {
        val current = _nowPlaying.value
        val player = controller.state.value
        if (current?.id == episode.id && player.connected && player.mediaId == episode.id) {
            togglePlayPause()
            return
        }

        val saved = stored.value
        val startAt = startPositionFor(episode, saved)
        val localPath = downloadedPath(episode)

        _nowPlaying.value = episode
        controller.play(episode, localPath, startAt, saved.settings.speed)
        viewModelScope.launch {
            repository.saveProgress(
                episodeId = episode.id,
                positionMs = startAt,
                at = System.currentTimeMillis(),
                played = false,
            )
        }
    }

    fun togglePlayPause() {
        val episode = _nowPlaying.value ?: return
        val player = controller.state.value
        if (player.mediaId != episode.id) {
            playEpisode(episode)
            return
        }
        if (player.ended) {
            viewModelScope.launch {
                repository.saveProgress(episode.id, 0L, System.currentTimeMillis(), played = false)
            }
        }
        controller.togglePlayback()
    }

    fun seekTo(positionMs: Long) {
        controller.seekTo(positionMs)
        val episode = _nowPlaying.value ?: return
        viewModelScope.launch {
            repository.saveProgress(episode.id, positionMs, System.currentTimeMillis())
        }
    }

    fun seekBy(deltaMs: Long) {
        controller.seekBy(deltaMs)
        val episode = _nowPlaying.value ?: return
        val state = controller.state.value
        val target = (state.positionMs + deltaMs).coerceAtLeast(0L)
            .let { if (state.durationMs > 0L) it.coerceAtMost(state.durationMs) else it }
        viewModelScope.launch {
            repository.saveProgress(episode.id, target, System.currentTimeMillis())
        }
    }

    /** Tries the current episode again after a playback error. */
    fun retryPlayback() {
        val episode = _nowPlaying.value ?: return
        val saved = stored.value
        val startAt = saved.positions[episode.id] ?: 0L
        controller.play(episode, downloadedPath(episode), startAt, saved.settings.speed)
    }

    private fun downloadedPath(episode: Episode): String? {
        val uiState = _downloadUi.value[episode.id]?.state
        if (uiState != null && uiState != DownloadState.Completed) return null
        val record = stored.value.downloads.firstOrNull { it.episode.id == episode.id } ?: return null
        return record.localPath.takeIf { downloadFileExists(record) }
    }

    private fun downloadFileExists(record: DownloadRecord): Boolean =
        File(record.localPath).let { it.isFile && it.length() > 0L }

    fun setPlaybackSpeed(speed: Float) {
        val normalized = PLAYBACK_SPEEDS.minByOrNull { abs(it - speed) } ?: 1f
        controller.setSpeed(normalized)
        viewModelScope.launch {
            repository.updateSettings { it.copy(speed = normalized) }
        }
    }

    fun cyclePlaybackSpeed() {
        val state = controller.state.value
        val current = if (state.mediaId != null) state.speed else stored.value.settings.speed
        val index = PLAYBACK_SPEEDS.indexOfFirst { abs(it - current) < 0.01f }.coerceAtLeast(0)
        setPlaybackSpeed(PLAYBACK_SPEEDS[(index + 1) % PLAYBACK_SPEEDS.size])
    }

    fun togglePlayed(episode: Episode) {
        val played = episode.id in stored.value.playedIds
        val at = System.currentTimeMillis()
        viewModelScope.launch {
            if (played) {
                repository.saveProgress(episode.id, 0L, at, played = false)
                if (_nowPlaying.value?.id == episode.id) {
                    controller.pause()
                    controller.seekTo(0L)
                }
            } else {
                repository.saveProgress(episode.id, episode.durationMs, at, played = true)
                if (_nowPlaying.value?.id == episode.id) {
                    controller.pause()
                    controller.seekTo(episode.durationMs)
                }
            }
        }
    }

    private fun onEpisodeEnded(episodeId: String) {
        val episode = _nowPlaying.value?.takeIf { it.id == episodeId }
        val duration = controller.state.value.durationMs.takeIf { it > 0L }
            ?: episode?.durationMs
            ?: 0L
        viewModelScope.launch {
            repository.saveProgress(
                episodeId = episodeId,
                positionMs = duration,
                at = System.currentTimeMillis(),
                played = true,
            )
        }
    }

    private fun startProgressSaver() {
        viewModelScope.launch {
            var lastSavedAt = 0L
            var wasPlaying = false
            var lastMediaId: String? = null
            controller.state.collect { state ->
                val episode = _nowPlaying.value
                val mediaId = state.mediaId
                val now = System.currentTimeMillis()
                if (episode != null && mediaId == episode.id && !state.ended) {
                    val shouldSave = state.isPlaying &&
                        (!wasPlaying || now - lastSavedAt >= 5_000L) ||
                        (!state.isPlaying && wasPlaying)
                    if (shouldSave) {
                        lastSavedAt = now
                        repository.saveProgress(episode.id, state.positionMs, now)
                    }
                    wasPlaying = state.isPlaying
                    lastMediaId = mediaId
                } else {
                    if (mediaId != lastMediaId) {
                        wasPlaying = false
                        lastMediaId = mediaId
                    }
                    if (state.ended) wasPlaying = false
                }
            }
        }
    }

    // ---- Downloads ----

    fun handleDownloadAction(episode: Episode) {
        when (_downloadUi.value[episode.id]?.state) {
            null -> {
                val record = stored.value.downloads.firstOrNull { it.episode.id == episode.id }
                if (record != null) {
                    viewModelScope.launch { syncOne(record) }
                } else {
                    downloadEpisode(episode)
                }
            }

            DownloadState.Failed -> retryDownload(episode)
            DownloadState.Queued, DownloadState.Downloading -> removeDownload(episode.id)
            DownloadState.Completed -> Unit
        }
    }

    fun downloadEpisode(episode: Episode) {
        if (repository.state.value.downloads.any { it.episode.id == episode.id }) return
        val wifiOnly = stored.value.settings.wifiOnlyDownloads
        viewModelScope.launch {
            val result = resultOf { repository.enqueueDownload(episode, wifiOnly) }
            result.onSuccess {
                _downloadUi.update { current ->
                    current + (episode.id to DownloadProgress(DownloadState.Queued, null, 0L))
                }
            }.onFailure { error ->
                _downloadUi.update { current ->
                    current + (episode.id to DownloadProgress(
                        DownloadState.Failed, null, 0L, friendlyError(error),
                    ))
                }
            }
        }
    }

    fun retryDownload(episode: Episode) {
        viewModelScope.launch {
            repository.removeDownload(episode.id)
            _downloadUi.update { it - episode.id }
            downloadEpisode(episode)
        }
    }

    fun removeDownload(episodeId: String) {
        viewModelScope.launch {
            repository.removeDownload(episodeId)
            _downloadUi.update { it - episodeId }
        }
    }

    private fun startDownloadPoller() {
        viewModelScope.launch {
            while (isActive) {
                val records = repository.state.value.downloads
                val current = _downloadUi.value
                val pending = records.filter { record ->
                    val state = current[record.episode.id]
                    state == null ||
                        state.state == DownloadState.Queued ||
                        state.state == DownloadState.Downloading ||
                        (state.state == DownloadState.Completed && !downloadFileExists(record))
                }
                if (pending.isNotEmpty()) {
                    coroutineScope {
                        pending.map { record -> async { syncOne(record) } }.awaitAll()
                    }
                }
                // Drop UI rows for records that no longer exist, but keep failed rows so the
                // Retry button and its message stay visible until the user acts on them.
                val ids = records.map { it.episode.id }.toSet()
                val stale = current.keys - ids
                if (stale.isNotEmpty()) {
                    _downloadUi.update { map ->
                        map.filterKeys { key -> key in ids || map[key]?.state == DownloadState.Failed }
                    }
                }
                delay(900)
            }
        }
    }

    private suspend fun syncOne(record: DownloadRecord) {
        val progress = resultOf { repository.syncDownload(record) }.getOrElse { error ->
            DownloadProgress(DownloadState.Failed, null, 0L, friendlyError(error))
        }
        _downloadUi.update { current -> current + (record.episode.id to progress) }
    }

    // ---- Settings ----

    private fun updateSettings(transform: (Settings) -> Settings) {
        viewModelScope.launch { repository.updateSettings(transform) }
    }

    fun setTheme(theme: ThemeMode) = updateSettings { it.copy(theme = theme) }

    fun setSkipBack(seconds: Int) = updateSettings { it.copy(skipBackSeconds = seconds) }

    fun setSkipForward(seconds: Int) = updateSettings { it.copy(skipForwardSeconds = seconds) }

    fun setPlayButtonOnCards(enabled: Boolean) =
        updateSettings { it.copy(playButtonOnCards = enabled) }

    fun setWifiOnly(wifiOnly: Boolean) = updateSettings { it.copy(wifiOnlyDownloads = wifiOnly) }

    fun setRefreshOnOpen(enabled: Boolean) = updateSettings { it.copy(refreshOnOpen = enabled) }

    fun setBackgroundRefresh(mode: BackgroundRefresh) {
        viewModelScope.launch {
            val saved = repository.updateSettings { it.copy(backgroundRefresh = mode) }
            if (saved) BackgroundRefreshScheduler.update(getApplication(), mode)
        }
    }

    private suspend fun <T> resultOf(block: suspend () -> T): Result<T> = try {
        withContext(Dispatchers.IO) { Result.success(block()) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    override fun onCleared() {
        controller.release()
        super.onCleared()
    }
}

/** Where playback should start: the saved position, or the beginning after it was played. */
private fun startPositionFor(episode: Episode, saved: StoredState): Long {
    val savedPosition = saved.positions[episode.id] ?: 0L
    val duration = episode.durationMs
    return if (episode.id in saved.playedIds || (duration > 0L && savedPosition >= duration * 0.98)) {
        0L
    } else {
        savedPosition
    }
}
