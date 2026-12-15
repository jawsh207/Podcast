# The app has no reflection-based models. Media3, Coil and WorkManager ship their own
# consumer rules; keep the worker constructor as an extra guard for WorkManager.
-keep class app.listen.podcast.work.BackgroundRefreshWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
