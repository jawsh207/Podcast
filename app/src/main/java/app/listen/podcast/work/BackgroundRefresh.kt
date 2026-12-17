package app.listen.podcast.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.listen.podcast.data.BackgroundRefresh
import app.listen.podcast.data.PodcastRepository
import app.listen.podcast.data.arrivedSince
import java.util.concurrent.TimeUnit

/** Looks for new episodes of followed shows while the app is not open. */
class BackgroundRefreshWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repository = PodcastRepository.get(applicationContext)
        if (!repository.load()) return Result.retry()
        if (repository.state.value.settings.backgroundRefresh == BackgroundRefresh.Off) return Result.success()
        val before = repository.state.value
        val result = repository.refreshSubscriptions()
        val after = repository.state.value
        if (after.settings.notifyNewEpisodes) NewEpisodeNotifier.show(applicationContext, after.arrivedSince(before))
        // Retry only when nothing could be reached, so one broken feed does not retry forever.
        return if (result.updated == 0 && result.failed > 0) Result.retry() else Result.success()
    }
}

/** Keeps the one background refresh job in line with the Settings choice. */
object BackgroundRefreshScheduler {
    private const val UNIQUE_WORK = "podcast_background_refresh"

    fun update(context: Context, mode: BackgroundRefresh) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val interval = mode.intervalMinutes
        if (interval == null) {
            workManager.cancelUniqueWork(UNIQUE_WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<BackgroundRefreshWorker>(
            interval,
            TimeUnit.MINUTES,
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }
}
