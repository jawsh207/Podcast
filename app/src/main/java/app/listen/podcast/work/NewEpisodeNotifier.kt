package app.listen.podcast.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.listen.podcast.MainActivity
import app.listen.podcast.R
import app.listen.podcast.data.Episode

/** Tells the listener about new episodes. Tapping one opens its page. */
object NewEpisodeNotifier {
    private const val CHANNEL = "new_episodes"
    private const val GROUP = "app.listen.podcast.NEW_EPISODES"
    private const val SUMMARY_ID = 1

    /** More than this at once are only counted. */
    private const val MOST_SHOWN = 5

    /** Shows [episodes], newest first. Does nothing when there are none or notifications aren't allowed. */
    fun show(context: Context, episodes: List<Episode>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (episodes.isEmpty() || !manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.new_episodes), NotificationManager.IMPORTANCE_DEFAULT),
        )
        episodes.take(MOST_SHOWN).reversed().forEach { episode ->
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_EPISODE, episode.id)
            open.action = MainActivity.ACTION_OPEN_EPISODE
            manager.notify(
                episode.id,
                0,
                builder(context)
                    .setContentTitle(episode.podcastTitle)
                    .setContentText(episode.title)
                    .setStyle(Notification.BigTextStyle().bigText(episode.title))
                    .setContentIntent(
                        PendingIntent.getActivity(
                            context,
                            episode.id.hashCode(),
                            open,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                    .build(),
            )
        }
        if (episodes.size == 1) return
        val count = context.resources.getQuantityString(R.plurals.new_episodes_count, episodes.size, episodes.size)
        manager.notify(
            SUMMARY_ID,
            builder(context)
                .setContentTitle(count)
                .setContentText(episodes.map { it.podcastTitle }.distinct().joinToString(", "))
                .setGroupSummary(true)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        2,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .build(),
        )
    }

    private fun builder(context: Context) = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setGroup(GROUP)
        .setAutoCancel(true)
}
