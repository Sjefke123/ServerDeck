package nl.serverhub.app.notifications

import android.content.Context
import androidx.work.*
import nl.serverhub.app.hub
import nl.serverhub.app.model.NotifCategory
import nl.serverhub.app.monitoring.Alert
import java.util.concurrent.TimeUnit

/** Volgt een server-update op de achtergrond en meldt het resultaat, ook als de app dicht is. */
class UpgradeWatcher(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.hub
        val profile = app.store.activeProfile() ?: return Result.success()
        val backend = app.clients.backend(profile) ?: return Result.success()
        val st = runCatching { backend.upgradeStatus() }.getOrNull()
        when (st?.state) {
            "running" -> schedule(applicationContext, 45)
            "ok" -> app.notifier.post(Alert(NotifCategory.MAINTENANCE, "Server update finished", if (st.rebootRequired) "All packages are updated. A reboot is recommended." else "All packages are updated.", true))
            "failed" -> app.notifier.post(Alert(NotifCategory.MAINTENANCE, "Server update failed", "The update ended with code ${st.code}. Open ServerDeck → Server → Updates for the log.", true))
            else -> if (runAttemptCount < 6) return Result.retry()   // server tijdelijk onbereikbaar
        }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context, delaySec: Long = 30) {
            val req = OneTimeWorkRequestBuilder<UpgradeWatcher>().setInitialDelay(delaySec, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("serverdeck_upgrade_watch", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
