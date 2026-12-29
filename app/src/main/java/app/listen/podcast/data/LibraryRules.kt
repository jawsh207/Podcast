package app.listen.podcast.data

// How the library changes, as plain functions of the saved state so they can be unit tested.

/** How many unfollowed shows keep their episodes on the phone. */
internal const val MAX_UNFOLLOWED_SHOWS = 25
internal const val MAX_RECENT = 100
internal const val MAX_PROGRESS = 5_000
internal const val MAX_SEARCHES = 10

/** A show that publishes many episodes at once only has this many downloaded by itself. */
internal const val MAX_AUTO_DOWNLOADS = 3

/** Finds a saved copy of the show by id, or by its feed link when it came from another source. */
internal fun StoredState.findKnownShow(podcast: Podcast): Podcast? {
    subscriptions.firstOrNull { it.id == podcast.id }?.let { return it }
    podcastCache[podcast.id]?.let { return it }
    return subscriptions.firstOrNull { it.sameShow(podcast) }
        ?: podcastCache.values.firstOrNull { it.sameShow(podcast) }
}

/** Finds an episode anywhere in the library. */
fun StoredState.findEpisode(id: String): Episode? =
    recent.firstOrNull { it.id == id }
        ?: queue.firstOrNull { it.id == id }
        ?: downloads.firstOrNull { it.episode.id == id }?.episode
        ?: episodesByPodcast.values.firstNotNullOfOrNull { list -> list.firstOrNull { it.id == id } }

/** Saves [podcast]'s details as the most recently used, then drops the oldest unfollowed shows. */
internal fun StoredState.withShow(podcast: Podcast): StoredState =
    copy(podcastCache = podcastCache - podcast.id + (podcast.id to podcast)).withoutOldShows()

private fun StoredState.withoutOldShows(): StoredState {
    val followed = subscriptions.map { it.id }.toSet()
    val unfollowed = (podcastCache.keys + episodesByPodcast.keys).filter { it !in followed }
    val dropped = unfollowed.dropLast(MAX_UNFOLLOWED_SHOWS).toSet()
    val stamps = feedStamps.filterKeys { it in followed || (it in podcastCache && it !in dropped) }
    if (dropped.isEmpty() && stamps.size == feedStamps.size) return this
    return copy(
        podcastCache = podcastCache - dropped,
        episodesByPodcast = episodesByPodcast - dropped,
        feedStamps = stamps,
    )
}

/**
 * Merges freshly read episodes with saved ones. The show keeps the id it is already saved under,
 * even when the feed link came from somewhere else.
 */
internal fun StoredState.withFeed(
    podcast: Podcast,
    episodes: List<Episode>,
    stamp: FeedStamp,
): Pair<StoredState, FeedResult> {
    val known = findKnownShow(podcast)
    val showId = known?.id ?: podcast.id
    val subscription = subscriptions.firstOrNull { it.id == showId }
    val show = mergePodcast(known, podcast).copy(id = showId, subscribedAt = subscription?.subscribedAt ?: 0L)
    val merged = mergeEpisodes(
        episodesByPodcast[showId].orEmpty(),
        episodes.map { if (it.podcastId == showId) it else it.copy(podcastId = showId) },
    )
    val next = copy(
        subscriptions = subscriptions.map { if (it.id == showId) show else it },
        episodesByPodcast = episodesByPodcast + (showId to merged),
        feedStamps = if (stamp.isEmpty) feedStamps - showId else feedStamps + (showId to stamp),
    ).withShow(show)
    return next to FeedResult(show, merged)
}

/** Follows [podcast], under the id it is already known by. */
internal fun StoredState.subscribed(podcast: Podcast, at: Long): StoredState {
    if (subscriptions.any { it.sameShow(podcast) }) return this
    val known = findKnownShow(podcast)
    val show = mergePodcast(known, podcast).copy(id = known?.id ?: podcast.id, subscribedAt = at)
    return copy(subscriptions = subscriptions + show).withShow(show)
}

/** Follows every show in [shows] that isn't followed yet. Details already known are kept. */
internal fun StoredState.withImported(shows: List<Podcast>, at: Long): StoredState {
    val followed = Followed(subscriptions)
    val cached = podcastCache.values.associateBy { feedKey(it.feedUrl) }
    val added = shows.distinctBy { feedKey(it.feedUrl) }
        .filterNot { it in followed }
        .map { show ->
            val known = cached[feedKey(show.feedUrl)]
            (if (known == null) show else mergePodcast(show, known).copy(id = known.id)).copy(subscribedAt = at)
        }
        .distinctBy { it.id }
    if (added.isEmpty()) return this
    return copy(subscriptions = subscriptions + added, podcastCache = podcastCache + added.associateBy { it.id })
}

/** Unfollows [podcast]. Its episodes stay while it is among the most recently used shows. */
internal fun StoredState.unsubscribed(podcast: Podcast): StoredState {
    val gone = subscriptions.filter { it.sameShow(podcast) }
    if (gone.isEmpty()) return this
    return gone.fold(copy(subscriptions = subscriptions - gone.toSet())) { state, show ->
        state.withShow(show.copy(subscribedAt = 0L))
    }
}

/** Saves how far an episode has been played; [played] changes its mark when given. */
internal fun StoredState.withProgress(episodeId: String, positionMs: Long, at: Long, played: Boolean?): StoredState {
    val next = copy(
        positions = positions + (episodeId to positionMs.coerceAtLeast(0L)),
        lastPlayed = lastPlayed + (episodeId to at),
        playedIds = when (played) {
            null -> playedIds
            true -> playedIds + episodeId
            false -> playedIds - episodeId
        },
    )
    if (next.lastPlayed.size <= MAX_PROGRESS) return next
    // Forget the positions nobody has touched for longest, a batch at a time. Played marks stay.
    val stale = next.lastPlayed.entries.sortedBy { it.value }.take(MAX_PROGRESS / 10).map { it.key }.toSet()
    return next.copy(positions = next.positions - stale, lastPlayed = next.lastPlayed - stale)
}

/** Puts [episode] at the top of the recently played list. */
internal fun StoredState.withRecent(episode: Episode): StoredState =
    if (recent.firstOrNull() == episode) this
    else copy(recent = (listOf(episode) + recent.filterNot { it.id == episode.id }).take(MAX_RECENT))

internal fun StoredState.withSearch(term: String): StoredState {
    val clean = term.trim()
    if (clean.isEmpty()) return this
    return copy(
        searches = (listOf(clean) + searches.filterNot { it.equals(clean, ignoreCase = true) }).take(MAX_SEARCHES),
    )
}

/** Saves how [showId] is played, or forgets it when that's the usual way again. */
internal fun StoredState.withShowSettings(showId: String, show: ShowSettings): StoredState =
    copy(showSettings = if (show == ShowSettings()) showSettings - showId else showSettings + (showId to show))

/** The speed episodes of [showId] play at: the show's own, or the usual one. */
fun StoredState.speedOf(showId: String?): Float = showSettings[showId]?.speed ?: settings.speed

/** Skipping an intro and outro may take at most half of an episode, so a short one isn't mostly missed. */
private fun ShowSettings.fits(durationMs: Long): Boolean = (introSeconds + outroSeconds) * 1_000L * 2 <= durationMs

/** Where the skipped start of [episode] ends, or 0 when nothing is skipped. */
private fun StoredState.introEndOf(episode: Episode): Long {
    val show = showSettings[episode.podcastId] ?: return 0L
    return if (episode.durationMs <= 0L || show.fits(episode.durationMs)) show.introSeconds * 1_000L else 0L
}

/**
 * Where [episode] starts when it's played: where it was left, or else after its show's intro. When
 * the feed doesn't say how long it is, that waits until it has loaded ([lateIntroOf]).
 */
fun StoredState.playFrom(episode: Episode): Long =
    startPositionOf(episode).takeIf { it > 0L } ?: if (episode.durationMs > 0L) introEndOf(episode) else 0L

/**
 * How much of the start to skip in an episode whose feed didn't say how long it is, now that it has
 * loaded and is [durationMs] long. 0 for any other episode, and one too short for it.
 */
fun StoredState.lateIntroOf(episode: Episode, durationMs: Long): Long =
    if (episode.durationMs > 0L || durationMs <= 0L) 0L else introEndOf(episode.copy(durationMs = durationMs))

/** Where the skipped end of [episode], which is [durationMs] long, begins; null when nothing is skipped. */
fun StoredState.outroStartOf(episode: Episode, durationMs: Long): Long? {
    val show = showSettings[episode.podcastId]?.takeIf { it.outroSeconds > 0 } ?: return null
    return if (durationMs > 0L && show.fits(durationMs)) durationMs - show.outroSeconds * 1_000L else null
}

/** Where [episode] was left, or 0 when it hasn't been started or has been finished. */
fun StoredState.startPositionOf(episode: Episode): Long =
    startPosition(positions[episode.id] ?: 0L, episode.durationMs, episode.id in playedIds)

/** Started but unfinished episodes, latest first, from any show. */
fun StoredState.continueListening(limit: Int = 20): List<Episode> =
    recent.filter { startPositionOf(it) > introEndOf(it) + 10_000L }.take(limit)

/** The newest episodes from followed shows. */
fun StoredState.newEpisodes(limit: Int): List<Episode> =
    subscriptions.flatMap { episodesByPodcast[it.id].orEmpty() }
        .distinctBy { it.id }
        .sortedByDescending { it.publishedAt }
        .take(limit)

/**
 * What to load when the player starts empty: the queue as it was left, without the first episode
 * when that one had been played to its end.
 */
fun StoredState.queueToRestore(): List<Episode> =
    if (queue.firstOrNull()?.id in playedIds) queue.drop(1) else queue

/**
 * Episodes of followed shows that came out after everything in [before], newest first. A show whose
 * episodes weren't known yet has nothing to compare with, so it adds none.
 */
internal fun StoredState.arrivedSince(before: StoredState): List<Episode> =
    subscriptions.flatMap { show ->
        val newest = before.episodesByPodcast[show.id].orEmpty().maxOfOrNull { it.publishedAt } ?: return@flatMap emptyList()
        episodesByPodcast[show.id].orEmpty().filter { it.publishedAt > newest && it.id !in playedIds }
    }.sortedByDescending { it.publishedAt }

/** The episodes that came out since [before] and should be downloaded without being asked. */
internal fun StoredState.toDownloadSince(before: StoredState): List<Episode> {
    if (!settings.autoDownloadAll && autoDownload.isEmpty()) return emptyList()
    val known = downloads.map { it.episode.id }.toSet()
    return arrivedSince(before)
        .filter { settings.autoDownloadAll || it.podcastId in autoDownload }
        .groupBy { it.podcastId }
        .flatMap { (_, episodes) -> episodes.take(MAX_AUTO_DOWNLOADS) }
        .filter { it.id !in known }
}

/**
 * Downloads to delete because they were played to the end after being downloaded. The ones in
 * [loaded] are left alone, since the player may still have their files open.
 */
internal fun StoredState.finishedDownloads(loaded: List<Episode> = queue): List<String> {
    if (!settings.deleteFinished || downloads.isEmpty()) return emptyList()
    val inUse = loaded.map { it.id }.toSet()
    return downloads.filter {
        val id = it.episode.id
        id in playedIds && id !in inUse && (lastPlayed[id] ?: 0L) >= it.requestedAt
    }.map { it.episode.id }
}

/** The library as it was in a backup. Downloads stay, and so do episodes of shows that are in both. */
internal fun StoredState.restored(backup: StoredState): StoredState {
    val followed = Followed(backup.subscriptions)
    val ids = backup.subscriptions.map { it.id }.toSet()
    // A show can be known here under another id than in the backup. The backup's progress needs its own.
    val renamed = (podcastCache.values + subscriptions).filter { it in followed && it.id !in ids }.map { it.id }.toSet()
    return copy(
        subscriptions = backup.subscriptions,
        podcastCache = podcastCache - renamed + backup.subscriptions.associateBy { it.id },
        episodesByPodcast = episodesByPodcast - renamed,
        feedStamps = feedStamps - renamed,
        autoDownload = backup.autoDownload,
        showSettings = backup.showSettings,
        playedIds = backup.playedIds,
        positions = backup.positions,
        lastPlayed = backup.lastPlayed,
        recent = backup.recent,
        queue = backup.queue,
        searches = backup.searches,
        settings = backup.settings,
    ).withoutOldShows()
}

/** Quick lookup of whether a show is in a list, by id or feed; mostly the followed ones. */
class Followed(shows: List<Podcast>) {
    private val ids = shows.map { it.id }.toSet()
    private val feeds = shows.map { feedKey(it.feedUrl) }.toSet()

    operator fun contains(podcast: Podcast): Boolean = podcast.id in ids || feedKey(podcast.feedUrl) in feeds
}
