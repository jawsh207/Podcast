package app.listen.podcast.data

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.os.Environment
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Episodes kept for offline listening. Android's DownloadManager does the transfers, so they
 * carry on when the app is closed. Once a file is complete its size is saved, and from then on
 * the file itself is what counts, not whether DownloadManager still remembers it.
 */
class Downloads internal constructor(context: Context, private val store: PodcastStore) {
    private val appContext = context.applicationContext
    private val manager: DownloadManager = appContext.getSystemService(DownloadManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())

    /** Every download's state, by episode id. */
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    /** Downloads being set up, before DownloadManager has them. */
    private val starting = ConcurrentHashMap<String, Job>()

    /**
     * Downloads [episode], or tries again after a failure. Does nothing when it's already on its way.
     * With [quietly] Android doesn't announce that it's done, for downloads nobody asked for just now.
     */
    fun start(episode: Episode, quietly: Boolean = false) {
        val id = episode.id
        val state = _progress.value[id]?.state
        if (state != null && state != DownloadState.Failed) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                store.load()
                forget(id)
                enqueue(episode, quietly)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                publish(id, failed(friendlyError(error)))
            } finally {
                starting.remove(id)
            }
        }
        if (starting.putIfAbsent(id, job) != null) {
            job.cancel()
            return
        }
        publish(id, WAITING)
        job.start()
    }

    /** Stops or deletes a download. */
    fun remove(episodeId: String) {
        scope.launch {
            starting[episodeId]?.cancelAndJoin()
            forget(episodeId)
            _progress.update { it - episodeId }
        }
    }

    /** The finished file for an episode, or null when it has to be streamed. */
    fun fileFor(episodeId: String): File? {
        val record = store.state.value.downloads.firstOrNull { it.episode.id == episodeId } ?: return null
        val done = record.sizeBytes > 0L || _progress.value[episodeId]?.state == DownloadState.Completed
        return File(record.localPath).takeIf { done && it.isFile && it.length() > 0L }
    }

    /**
     * Keeps [progress] up to date until cancelled. It only checks repeatedly while something is
     * actually downloading.
     */
    suspend fun watch() {
        store.load()
        store.state.map { it.downloads }.distinctUntilChanged().collectLatest { records ->
            val ids = records.map { it.episode.id }.toSet()
            _progress.update { map ->
                map.filter { (id, state) ->
                    id in ids || starting.containsKey(id) || state.state == DownloadState.Failed
                }
            }
            var unfinished = records
            while (unfinished.isNotEmpty()) {
                unfinished = withContext(Dispatchers.IO) { unfinished.filter { check(it) } }
                if (unfinished.isNotEmpty()) delay(1_000)
            }
        }
    }

    /** Updates one download's state; returns whether it is still going. */
    private suspend fun check(record: DownloadRecord): Boolean {
        val file = File(record.localPath)
        val progress = when {
            record.sizeBytes > 0L ->
                if (file.length() == record.sizeBytes) completed(file) else failed("The file is missing. Download it again.")
            else -> ask(record, file)
        }
        publish(record.episode.id, progress)
        if (progress.state == DownloadState.Completed && record.sizeBytes == 0L) {
            store.update { current ->
                current.copy(
                    downloads = current.downloads.map {
                        if (it.downloadId == record.downloadId) it.copy(sizeBytes = file.length()) else it
                    },
                )
            }
        }
        return progress.state == DownloadState.Queued || progress.state == DownloadState.Downloading
    }

    private fun ask(record: DownloadRecord, file: File): DownloadProgress {
        val answer = runCatching {
            manager.query(DownloadManager.Query().setFilterById(record.downloadId))?.use { row ->
                if (row.moveToFirst()) read(row, file) else null
            }
        }.getOrNull()
        // DownloadManager can forget finished downloads, so fall back on the file.
        return answer ?: if (file.isFile && file.length() > 0L) completed(file) else failed("The download was removed.")
    }

    private fun read(row: Cursor, file: File): DownloadProgress {
        fun number(column: String) = row.getLong(row.getColumnIndexOrThrow(column))
        val soFar = number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
        val total = number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
        return when (number(DownloadManager.COLUMN_STATUS).toInt()) {
            DownloadManager.STATUS_SUCCESSFUL ->
                if (file.isFile && file.length() > 0L) completed(file) else failed("The file could not be found.")
            DownloadManager.STATUS_FAILED -> failed(reason(number(DownloadManager.COLUMN_REASON).toInt()))
            DownloadManager.STATUS_RUNNING -> DownloadProgress(
                DownloadState.Downloading,
                if (total > 0L) (soFar.toFloat() / total).coerceIn(0f, 1f) else null,
                soFar,
            )
            else -> DownloadProgress(DownloadState.Queued, null, soFar)
        }
    }

    private fun reason(code: Int): String = when (code) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough free space."
        DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME -> "The connection was lost."
        in 400..599 -> "The server returned HTTP $code."
        else -> "Download failed."
    }

    private suspend fun enqueue(episode: Episode, quietly: Boolean) {
        val directory = appContext.getExternalFilesDir(Environment.DIRECTORY_PODCASTS)
            ?: throw IOException("Storage is not available.")
        runCatching { File(directory, ".nomedia").createNewFile() }
        val extension = fileExtension(episode.audioUrl)
        val name = sha256(episode.id).take(24) + "." + extension
        val request = DownloadManager.Request(downloadLink(episode.audioUrl).toUri())
            .addRequestHeader("User-Agent", HTTP_USER_AGENT)
            .setTitle(episode.title)
            .setDescription(episode.podcastTitle)
            .setMimeType(mimeTypeFor(extension))
            .setNotificationVisibility(
                if (quietly) {
                    DownloadManager.Request.VISIBILITY_VISIBLE
                } else {
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                },
            )
            .setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_PODCASTS, name)
            .setAllowedOverMetered(!store.state.value.settings.wifiOnlyDownloads)
            .setAllowedOverRoaming(false)
        // From here on the request and its record belong together, so cancelling can't split them.
        withContext(NonCancellable) {
            val downloadId = manager.enqueue(request)
            val record = DownloadRecord(
                episode = episode,
                downloadId = downloadId,
                localPath = File(directory, name).absolutePath,
                requestedAt = System.currentTimeMillis(),
            )
            if (!store.update { it.copy(downloads = it.downloads + record) }) {
                manager.remove(downloadId)
                throw IOException("Could not save the download.")
            }
        }
    }

    private suspend fun forget(episodeId: String) {
        val records = store.state.value.downloads.filter { it.episode.id == episodeId }
        if (records.isEmpty()) return
        records.forEach { record ->
            runCatching { manager.remove(record.downloadId) }
            runCatching { File(record.localPath).delete() }
        }
        store.update { current -> current.copy(downloads = current.downloads.filterNot { it.episode.id == episodeId }) }
    }

    private fun publish(id: String, progress: DownloadProgress) = _progress.update { it + (id to progress) }

    private fun completed(file: File) = DownloadProgress(DownloadState.Completed, 1f, file.length())

    private fun failed(message: String) = DownloadProgress(DownloadState.Failed, null, 0L, message)

    private companion object {
        val WAITING = DownloadProgress(DownloadState.Queued, null, 0L)
    }
}

/** DownloadManager gives up after this many redirects. */
private const val DOWNLOAD_MANAGER_REDIRECTS = 5

/**
 * The link to hand to DownloadManager. Podcast hosts often chain more tracking redirects than it
 * follows, so a long chain is followed here first. A short one keeps its original link: the final
 * address can expire while a download waits for Wi-Fi.
 */
private fun downloadLink(audioUrl: String): String {
    val original = cleanMediaUrl(audioUrl) ?: audioUrl
    return runCatching {
        var current = URL(original)
        repeat(HTTP_MAX_REDIRECTS) { hops ->
            val connection = current.openConnection() as HttpURLConnection
            connection.preparePodcastRequest(15_000, 15_000)
            connection.setRequestProperty("Range", "bytes=0-0")
            try {
                if (connection.responseCode !in 300..399) {
                    return if (hops < DOWNLOAD_MANAGER_REDIRECTS) original else current.toString()
                }
                current = redirectTarget(current, connection.getHeaderField("Location") ?: return original)
            } finally {
                connection.disconnect()
            }
        }
        original
    }.getOrDefault(original)
}
