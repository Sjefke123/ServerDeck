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
        if (app.foreground) return Result.success()   // de open app meet zelf al
        for (profile in app.store.profiles.get()) {
            if (app.clients.hub(profile) == null) continue   // geen login bewaard
            val fetcher = SnapshotFetcher(app.clients); val apps = app.store.apps.get()
            var snap = fetcher.fetch(profile, apps, withSlow = true)
            if (!snap.serverReachable) { kotlinx.coroutines.delay(15_000); snap = fetcher.fetch(profile, apps, withSlow = true) }
            app.notifier.process(profile, snap)
            val sample = nl.serverhub.app.monitoring.HistoryMath.sample(System.currentTimeMillis(), if (snap.serverReachable) snap.system else null)
            app.store.metrics.update { m -> m + (profile.id to (m[profile.id].orEmpty() + sample).filter { it.t >= sample.t - 24 * 3600_000L }.takeLast(3000)) }
        }
        runCatching { appUpdate(app) }
        if (!app.foreground) app.clients.closeIdle(app.busy)   // geen open verbinding die de radio wakker houdt
        return Result.success()
    }

    /** Eén keer per dag kijken of er een nieuwe ServerDeck is, en elke versie maar één keer melden. */
    private suspend fun appUpdate(app: nl.serverhub.app.HubApp) {
        val p = app.getSharedPreferences("updates", Context.MODE_PRIVATE); if (System.currentTimeMillis() - p.getLong("at", 0) < 24 * 3600_000L) return
        app.updater.check(quiet = true); if (app.updater.checkedAt > 0) p.edit().putLong("at", System.currentTimeMillis()).apply()
        val i = app.updater.available ?: return; if (p.getInt("told", 0) >= i.versionCode) return
        app.notifier.post(nl.serverhub.app.monitoring.Alert(nl.serverhub.app.model.NotifCategory.MAINTENANCE, "ServerDeck ${i.versionName} is ready", "Open the app to update.", false)); p.edit().putInt("told", i.versionCode).apply()
    }

    companion object {
        const val NAME = "serverhub_monitor"
        fun schedule(ctx: Context, minutes: Int) {
            val wm = WorkManager.getInstance(ctx)
            if (minutes <= 0) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<MonitorWorker>(minutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()).build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
