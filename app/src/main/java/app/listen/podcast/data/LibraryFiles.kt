package app.listen.podcast.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

/**
 * The library on disk, split by how often each part changes: playback progress, which is saved
 * every few seconds, has its own small file, and each show's episodes have theirs. Every file is
 * written beside the old one and then swapped in, so a crash or a full disk can't leave half a
 * file. A file that can't be read is set aside as ".corrupt" instead of being overwritten.
 */
class LibraryFiles(private val directory: File) {
    private val episodes = File(directory, "episodes")

    /** True once a library has been saved here. */
    fun exists(): Boolean = File(directory, LIBRARY).exists()

    /** Reads everything except settings, which are kept elsewhere. */
    fun read(): StoredState {
        val library = readObject(LIBRARY)
        val progress = readObject(PROGRESS)
        val byShow = episodes.listFiles { file -> file.extension == "json" }.orEmpty()
            .flatMap { file -> read(file) { parseEpisodes(it) }.orEmpty() }
            .groupBy { it.podcastId }
        return StoredState(
            subscriptions = library.podcasts("subscriptions"),
            podcastCache = library.podcasts("shows").associateBy { it.id },
            searches = library?.optJSONArray("searches")?.let { decodeStringSet(it.toString()).toList() }.orEmpty(),
            autoDownload = decodeStringSet(library?.optJSONArray("autoDownload")?.toString()),
            showSettings = decodeShowSettings(library?.optJSONObject("showSettings")),
            // Without the stamps every feed is read once more, for what older versions didn't keep.
            feedStamps = if (library?.optInt("feedReader") == FEED_READER) {
                decodeStamps(library.optJSONObject("stamps"))
            } else {
                emptyMap()
            },
            episodesByPodcast = byShow,
            discoverByTopic = decodeDiscover(read(File(directory, DISCOVER)) { JSONObject(it).toString() }),
            playedIds = decodeStringSet(progress?.optJSONArray("played")?.toString()),
            positions = decodeLongMap(progress?.optJSONObject("positions")?.toString()),
            lastPlayed = decodeLongMap(progress?.optJSONObject("lastPlayed")?.toString()),
            downloads = read(File(directory, DOWNLOADS)) { JSONArray(it).objectList() }.orEmpty()
                .mapNotNull(::downloadFromJson),
            recent = read(File(directory, RECENT)) { parseEpisodes(it) }.orEmpty(),
            queue = read(File(directory, QUEUE)) { parseEpisodes(it) }.orEmpty(),
        )
    }

    /** Writes only the files whose contents differ between [before] and [after]. */
    fun write(before: StoredState, after: StoredState) {
        Files.createDirectories(episodes.toPath())
        after.episodesByPodcast.forEach { (id, list) ->
            if (before.episodesByPodcast[id] != list) replace(episodeFile(id), encodeEpisodes(list))
        }
        (before.episodesByPodcast.keys - after.episodesByPodcast.keys).forEach { episodeFile(it).delete() }

        if (after.positions != before.positions || after.lastPlayed != before.lastPlayed ||
            after.playedIds != before.playedIds
        ) {
            val progress = JSONObject()
                .put("played", JSONArray(encodeStringSet(after.playedIds)))
                .put("positions", JSONObject(encodeLongMap(after.positions)))
                .put("lastPlayed", JSONObject(encodeLongMap(after.lastPlayed)))
            replace(File(directory, PROGRESS), progress.toString())
        }
        if (after.recent != before.recent) replace(File(directory, RECENT), encodeEpisodes(after.recent))
        if (after.queue != before.queue) replace(File(directory, QUEUE), encodeEpisodes(after.queue))
        if (after.discoverByTopic != before.discoverByTopic) {
            replace(File(directory, DISCOVER), encodeDiscover(after.discoverByTopic))
        }
        if (after.downloads != before.downloads) {
            replace(File(directory, DOWNLOADS), encodeDownloads(after.downloads))
        }
        // Last, because this file marks the library as complete.
        if (!exists() || after.subscriptions != before.subscriptions || after.podcastCache != before.podcastCache ||
            after.searches != before.searches || after.feedStamps != before.feedStamps ||
            after.autoDownload != before.autoDownload || after.showSettings != before.showSettings
        ) {
            val library = JSONObject()
                .put("subscriptions", JSONArray(encodePodcasts(after.subscriptions)))
                .put("shows", JSONArray(encodePodcasts(after.podcastCache.values.toList())))
                .put("searches", JSONArray().apply { after.searches.forEach { put(it) } })
                .put("autoDownload", JSONArray(encodeStringSet(after.autoDownload)))
                .put("showSettings", encodeShowSettings(after.showSettings))
                .put("stamps", encodeStamps(after.feedStamps))
                .put("feedReader", FEED_READER)
            replace(File(directory, LIBRARY), library.toString())
        }
    }

    private fun episodeFile(podcastId: String) = File(episodes, sha256(podcastId).take(32) + ".json")

    private fun parseEpisodes(text: String): List<Episode> =
        JSONArray(text).objectList().mapNotNull(::episodeFromJson)

    private fun JSONObject?.podcasts(key: String): List<Podcast> =
        this?.optJSONArray(key)?.objectList()?.mapNotNull(::podcastFromJson).orEmpty()

    private fun readObject(name: String): JSONObject? = read(File(directory, name)) { JSONObject(it) }

    private fun <T> read(file: File, parse: (String) -> T): T? {
        if (!file.exists()) return null
        // A failure to read the disk is passed on; only unreadable contents are set aside.
        val text = file.readText()
        return try {
            parse(text)
        } catch (_: org.json.JSONException) {
            file.renameTo(File(file.path + ".corrupt"))
            null
        }
    }

    private fun replace(file: File, text: String) {
        val draft = File(file.path + ".new")
        FileOutputStream(draft).use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        Files.move(draft.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private companion object {
        const val LIBRARY = "library.json"
        const val PROGRESS = "progress.json"
        const val RECENT = "recent.json"
        const val QUEUE = "queue.json"
        const val DISCOVER = "explore.json"
        const val DOWNLOADS = "downloads.json"

        /** Raised when the app starts to keep more of what feeds say. */
        const val FEED_READER = 2
    }
}
