package app.listen.podcast.data

// How the library changes, as plain functions of the saved state so they can be unit tested.

/** How many unfollowed shows keep their episodes on the phone. */
internal const val MAX_UNFOLLOWED_SHOWS = 25
internal const val MAX_RECENT = 100
internal const val MAX_PROGRESS = 5_000
internal const val MAX_SEARCHES = 10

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

/** Where [episode] should start playing. */
fun StoredState.startPositionOf(episode: Episode): Long =
    startPosition(positions[episode.id] ?: 0L, episode.durationMs, episode.id in playedIds)

/** Started but unfinished episodes, latest first, from any show. */
fun StoredState.continueListening(limit: Int = 20): List<Episode> =
    recent.filter { startPositionOf(it) > 10_000L }.take(limit)

/** The newest episodes from followed shows. */
fun StoredState.newEpisodes(limit: Int): List<Episode> =
    subscriptions.flatMap { episodesByPodcast[it.id].orEmpty() }
        .distinctBy { it.id }
        .sortedByDescending { it.publishedAt }
        .take(limit)

/**
 * Fills the recently played list from saved progress, for libraries saved before that list
 * existed.
 */
internal fun StoredState.withRecentFromProgress(): StoredState {
    if (recent.isNotEmpty() || lastPlayed.isEmpty()) return this
    val known = (episodesByPodcast.values.flatten() + downloads.map { it.episode }).associateBy { it.id }
    return copy(
        recent = lastPlayed.entries.sortedByDescending { it.value }
            .mapNotNull { known[it.key] }
            .take(MAX_RECENT),
    )
}

/** Quick lookup of which shows are followed, for lists that show many of them. */
class Followed(subscriptions: List<Podcast>) {
    private val ids = subscriptions.map { it.id }.toSet()
    private val feeds = subscriptions.map { feedKey(it.feedUrl) }.toSet()

    operator fun contains(podcast: Podcast): Boolean = podcast.id in ids || feedKey(podcast.feedUrl) in feeds
}
