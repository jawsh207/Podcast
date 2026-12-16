package app.listen.podcast.data

/**
 * A subject on the Explore tab. [categories] are Podcast Index's own category names for it: the
 * index splits joint names such as "Health & Fitness" into separate words.
 */
data class Topic(val name: String, val categories: List<String> = listOf(name)) {
    /** The words to search for. */
    val searchTerm: String get() = name.replace(" & ", " ")
}

/** Every subject on the Explore tab, in order. */
val TOPICS = listOf(
    Topic("News"),
    Topic("Comedy"),
    Topic("True Crime"),
    Topic("Technology"),
    Topic("Business"),
    Topic("Science"),
    Topic("History"),
    Topic("Health & Fitness", listOf("Health", "Fitness")),
    Topic("Society & Culture", listOf("Society", "Culture")),
    Topic("Sports"),
    Topic("Arts"),
    Topic("Kids & Family", listOf("Kids", "Family")),
    Topic("Education"),
    Topic("TV & Film", listOf("TV", "Film")),
    Topic("Music"),
    Topic("Leisure"),
)

fun topicNamed(name: String): Topic? = TOPICS.firstOrNull { it.name == name }

/**
 * Puts the shows filed under [topic] first. A plain word search also finds shows that only have
 * the word in their title, so those are dropped once enough properly filed shows are there.
 */
fun rankForTopic(topic: Topic, listings: List<DirectoryListing>): List<Podcast> {
    val (filed, others) = listings.partition { listing ->
        listing.genres.any { genre -> topic.categories.any { genre.contains(it, ignoreCase = true) } }
    }
    val shown = if (filed.size >= MIN_FILED) filed else filed + others
    return shown.map { it.podcast }
}

/** The well-known shows of a topic first, then the ones the search found that aren't among them. */
fun fillUp(wellKnown: List<Podcast>, found: List<Podcast>): List<Podcast> {
    val shown = Followed(wellKnown)
    return wellKnown + found.filterNot { it in shown }.distinctBy { it.id }
}

private const val MIN_FILED = 8
