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
        val id = inputData.getString("server"); val all = app.store.profiles.get(); val profile = all.firstOrNull { it.id == id } ?: return Result.success()
        val backend = app.clients.backend(profile) ?: return Result.success()
        val name = if (all.size > 1) "${profile.name}: " else ""
        val st = runCatching { backend.upgradeStatus() }.getOrNull()
        when (st?.state) {
            "running" -> schedule(applicationContext, profile.id, 45)
            "ok" -> app.notifier.post(Alert(NotifCategory.MAINTENANCE, name + "Server update finished", if (st.rebootRequired) "All packages are updated. A reboot is recommended." else "All packages are updated.", true))
            "failed" -> app.notifier.post(Alert(NotifCategory.MAINTENANCE, name + "Server update failed", "The update ended with code ${st.code}. Open ServerDeck → Server → Updates for the log.", true))
            else -> if (runAttemptCount < 6) return Result.retry()   // server tijdelijk onbereikbaar
        }
        if (!app.foreground) app.clients.closeIdle(app.busy)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context, server: String, delaySec: Long = 30) {
            val req = OneTimeWorkRequestBuilder<UpgradeWatcher>().setInitialDelay(delaySec, TimeUnit.SECONDS).setInputData(androidx.work.workDataOf("server" to server))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("serverdeck_upgrade_watch_$server", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
