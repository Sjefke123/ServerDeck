package nl.serverhub.app.notifications

import android.content.Context
import androidx.work.*
import nl.serverhub.app.hub
import nl.serverhub.app.monitoring.SnapshotFetcher
import java.util.concurrent.TimeUnit

/** Achtergrondcontrole via WorkManager (Android staat minimaal 15 min toe). */
class MonitorWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.hub
        val profile = app.store.activeProfile() ?: return Result.success()
        val snap = SnapshotFetcher(app.clients).fetch(profile, app.store.apps.get(), withSlow = true)
        app.notifier.process(snap)
        app.store.metrics.update { m -> m + (profile.id to ((m[profile.id].orEmpty() + nl.serverhub.app.monitoring.HistoryMath.sample(System.currentTimeMillis(), if (snap.serverReachable) snap.system else null)).filter { it.t >= System.currentTimeMillis() - 24 * 3600_000L }.takeLast(3000))) }
        return Result.success()
    }

    companion object {
        const val NAME = "serverhub_monitor"
        fun schedule(ctx: Context, minutes: Int) {
            val wm = WorkManager.getInstance(ctx)
            if (minutes <= 0) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<MonitorWorker>(minutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
