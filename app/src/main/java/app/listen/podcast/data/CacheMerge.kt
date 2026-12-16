package app.listen.podcast.data

internal const val TOPIC_TOP_KEY = "__top__"
internal const val MAX_CACHED_EPISODES = 200

/** Cache key for a discovery topic; null is the overall list of well-known shows. */
fun discoverKey(topic: String?): String = topic ?: TOPIC_TOP_KEY

/**
 * Adds new episodes and updates saved ones, but keeps older saved episodes a feed no longer lists.
 * The result is newest first and capped at [limit].
 */
fun mergeEpisodes(
    cached: List<Episode>,
    fresh: List<Episode>,
    limit: Int = MAX_CACHED_EPISODES,
): List<Episode> {
    val cachedById = cached.associateBy { it.id }
    val merged = LinkedHashMap<String, Episode>()
    fresh.forEach { episode ->
        merged[episode.id] = mergeEpisode(cachedById[episode.id], episode)
    }
    cached.forEach { episode ->
        if (episode.id !in merged) merged[episode.id] = episode
    }
    return merged.values.sortedByDescending { it.publishedAt }.take(limit)
}

private fun mergeEpisode(cached: Episode?, fresh: Episode): Episode {
    if (cached == null) return fresh
    return fresh.copy(
        podcastId = fresh.podcastId.ifBlank { cached.podcastId },
        podcastTitle = fresh.podcastTitle.ifBlank { cached.podcastTitle },
        podcastArtworkUrl = fresh.podcastArtworkUrl.ifBlank { cached.podcastArtworkUrl },
        title = fresh.title.ifBlank { cached.title },
        description = fresh.description.ifBlank { cached.description },
        publishedAt = if (fresh.publishedAt > 0L) fresh.publishedAt else cached.publishedAt,
        durationMs = if (fresh.durationMs > 0L) fresh.durationMs else cached.durationMs,
        audioUrl = fresh.audioUrl.ifBlank { cached.audioUrl },
        artworkUrl = fresh.artworkUrl.ifBlank { cached.artworkUrl },
    )
}

/** New show details win, while blank fields and the saved subscription time keep cached values. */
fun mergePodcast(cached: Podcast?, fresh: Podcast): Podcast {
    if (cached == null) return fresh
    return fresh.copy(
        title = fresh.title.ifBlank { cached.title },
        author = fresh.author.ifBlank { cached.author },
        description = fresh.description.ifBlank { cached.description },
        artworkUrl = fresh.artworkUrl.ifBlank { cached.artworkUrl },
        feedUrl = fresh.feedUrl.ifBlank { cached.feedUrl },
        category = fresh.category.ifBlank { cached.category },
        subscribedAt = cached.subscribedAt.takeIf { it != 0L } ?: fresh.subscribedAt,
    )
}
