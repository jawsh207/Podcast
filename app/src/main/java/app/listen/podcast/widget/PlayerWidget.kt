package app.listen.podcast.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.listen.podcast.MainActivity
import app.listen.podcast.R
import app.listen.podcast.data.PodcastRepository
import app.listen.podcast.data.displayArtworkUrl
import app.listen.podcast.data.queueToRestore
import app.listen.podcast.playback.PlaybackService
import app.listen.podcast.playback.playOrPause
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The home-screen widget: the current episode with skip and play buttons. It also works when the app
 * isn't running, by starting [PlaybackService], which loads the queue as it was left.
 */
class PlayerWidget : AppWidgetProvider() {
    /** What the widget shows. */
    data class Content(val title: String, val show: String, val artworkUrl: String, val playing: Boolean)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = finishLater {
        PodcastRepository.get(context).load()
        draw(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PLAY, ACTION_BACK, ACTION_FORWARD -> finishLater { press(context.applicationContext, intent.action) }
            else -> super.onReceive(context, intent)
        }
    }

    /** Keeps the receiver alive while [work] runs, within the ten seconds Android allows. */
    private fun finishLater(work: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(9_000L) { work() }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun press(context: Context, action: String?) {
        // Loaded first, so the service has the queue from the moment it starts.
        PodcastRepository.get(context).load()
        val player = connect(context) ?: return
        try {
            if (player.mediaItemCount == 0) return
            when (action) {
                ACTION_PLAY -> player.playOrPause()
                ACTION_BACK -> player.seekBack()
                ACTION_FORWARD -> player.seekForward()
            }
            // Playback has to be under way before letting go, or the service would stop again.
            delay(2_000L)
        } finally {
            player.release()
        }
    }

    private suspend fun connect(context: Context): MediaController? {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val connecting = MediaController.Builder(context, token).buildAsync()
        return suspendCancellableCoroutine { waiting ->
            connecting.addListener(
                { waiting.resume(runCatching { connecting.get() }.getOrNull()) },
                ContextCompat.getMainExecutor(context),
            )
            waiting.invokeOnCancellation { MediaController.releaseFuture(connecting) }
        }
    }

    companion object {
        private const val ACTION_PLAY = "app.listen.podcast.widget.PLAY"
        private const val ACTION_BACK = "app.listen.podcast.widget.BACK"
        private const val ACTION_FORWARD = "app.listen.podcast.widget.FORWARD"

        /** How wide the widget must be, in dp, for its buttons to leave the title enough room. */
        private enum class Layout(val from: SizeF, val file: Int, val skipForward: Boolean = false) {
            Small(SizeF(110f, 40f), R.layout.widget_small),
            Medium(SizeF(200f, 40f), R.layout.widget_wide),
            Wide(SizeF(350f, 40f), R.layout.widget_wide, skipForward = true),
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        /** What the player last reported, or null when it hasn't run yet. */
        private var current: Content? = null
        private var drawing: Job? = null

        /** Whether the home screen can place a widget when an app asks. */
        fun canBeAdded(context: Context): Boolean = AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported

        /** Asks the home screen to place the widget. It shows its own question first. */
        fun askToAdd(context: Context) {
            val widget = ComponentName(context, PlayerWidget::class.java)
            AppWidgetManager.getInstance(context).requestPinAppWidget(widget, null, null)
        }

        /** Shows [content], or that nothing is loaded. Called on the main thread as playback changes. */
        fun show(context: Context, content: Content?) {
            if (content == current) return
            current = content
            val app = context.applicationContext
            drawing?.cancel()
            drawing = scope.launch { draw(app) }
        }

        private suspend fun draw(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PlayerWidget::class.java))
            if (ids.isEmpty()) return
            val content = current ?: lastPlayed(context)
            val artwork = content?.artworkUrl?.takeIf { it.isNotBlank() }?.let { artwork(context, it) }
            manager.updateAppWidget(ids, RemoteViews(Layout.entries.associate { it.from to views(context, it, content, artwork) }))
        }

        private fun lastPlayed(context: Context): Content? =
            PodcastRepository.get(context).state.value.queueToRestore().firstOrNull()?.let {
                Content(it.title, it.podcastTitle, it.displayArtworkUrl, playing = false)
            }

        private suspend fun artwork(context: Context, url: String): Bitmap? {
            val request = ImageRequest.Builder(context).data(url).size(256).allowHardware(false).build()
            return SingletonImageLoader.get(context).execute(request).image?.toBitmap()
        }

        private fun views(context: Context, layout: Layout, content: Content?, artwork: Bitmap?): RemoteViews {
            val views = RemoteViews(context.packageName, layout.file)
            views.setTextViewText(R.id.widget_title, content?.title ?: context.getString(R.string.widget_nothing))
            views.setTextViewText(R.id.widget_show, content?.show ?: context.getString(R.string.widget_nothing_body))
            if (artwork != null) {
                views.setImageViewBitmap(R.id.widget_artwork, artwork)
            } else {
                views.setImageViewResource(R.id.widget_artwork, R.drawable.widget_no_artwork)
            }
            val playing = content?.playing == true
            views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            views.setContentDescription(R.id.widget_play, context.getString(if (playing) R.string.pause else R.string.play))
            views.setOnClickPendingIntent(R.id.widget_play, button(context, ACTION_PLAY))
            views.setViewVisibility(R.id.widget_play, if (content == null) View.GONE else View.VISIBLE)
            if (layout.file == R.layout.widget_wide) {
                views.setViewVisibility(R.id.widget_back, if (content == null) View.GONE else View.VISIBLE)
                views.setViewVisibility(
                    R.id.widget_forward,
                    if (content == null || !layout.skipForward) View.GONE else View.VISIBLE,
                )
                views.setOnClickPendingIntent(R.id.widget_back, button(context, ACTION_BACK))
                views.setOnClickPendingIntent(R.id.widget_forward, button(context, ACTION_FORWARD))
            }
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (content != null) open.action = MainActivity.ACTION_OPEN_PLAYER
            views.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
            return views
        }

        private fun button(context: Context, action: String): PendingIntent {
            val intent = Intent(context, PlayerWidget::class.java)
            intent.action = action
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
