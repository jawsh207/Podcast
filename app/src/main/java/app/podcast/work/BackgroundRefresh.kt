package app.podcast.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcast.data.BackgroundRefresh
import app.podcast.data.PodcastRepository
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Refreshes the top shows and subscribed feeds while the app is not open. */
class BackgroundRefreshWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repository = PodcastRepository.get(applicationContext)
        if (!repository.load()) return Result.retry()
        if (repository.state.value.settings.backgroundRefresh == BackgroundRefresh.Off) {
            return Result.success()
        }

        var refreshed = false
        try {
            repository.refreshDiscover(null)
            refreshed = true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Keep going: subscribed feeds can still update.
        }

        if (repository.state.value.subscriptions.isNotEmpty()) {
            if (repository.refreshSubscribedFeeds() > 0) refreshed = true
        }
        // Retry only when nothing updated, so one broken feed does not retry forever.
        return if (refreshed) Result.success() else Result.retry()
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
