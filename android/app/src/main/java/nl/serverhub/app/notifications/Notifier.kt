package nl.serverhub.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import nl.serverhub.app.MainActivity
import nl.serverhub.app.R
import nl.serverhub.app.model.NotifRecord
import nl.serverhub.app.monitoring.Alert
import nl.serverhub.app.monitoring.AlertEvaluator
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.storage.HubStore

class Notifier(private val ctx: Context, private val store: HubStore) {
    fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        listOf(
            Triple("server", "Server status", NotificationManager.IMPORTANCE_HIGH),
            Triple("resources", "Resources (CPU/RAM/storage)", NotificationManager.IMPORTANCE_DEFAULT),
            Triple("apps", "Apps & services", NotificationManager.IMPORTANCE_DEFAULT),
            Triple("backup", "Backups", NotificationManager.IMPORTANCE_HIGH),
        ).forEach { (id, name, imp) -> nm.createNotificationChannel(NotificationChannel(id, name, imp)) }
    }

    /** Evalueert een snapshot, bewaart de nieuwe alert-status, schrijft geschiedenis en toont Android-notificaties. */
    suspend fun process(profile: nl.serverhub.app.model.ServerProfile, snap: Snapshot): List<Alert> {
        if (snap.fromCache) return emptyList()
        val tag = profile.id + "|"; val all = store.alertState.get(); val prev = all.filterKeys { it.startsWith(tag) }.mapKeys { it.key.removePrefix(tag) }
        val res = AlertEvaluator.evaluate(prev, snap, store.notifRules.get())
        if (res.newState != prev) store.alertState.update { m -> m.filterKeys { "|" in it && !it.startsWith(tag) } + res.newState.mapKeys { tag + it.key } }
        // de allereerste keer alleen onthouden hoe het erbij staat, niet alles als nieuws melden
        val news = if (prev.isEmpty()) emptyList() else res.alerts; val several = store.profiles.get().size > 1
        news.forEach { post(if (several) it.copy(title = "${profile.name}: ${it.title}") else it) }
        return news
    }

    suspend fun post(a: Alert) {
        val now = System.currentTimeMillis()
        store.notifHistory.update { (it + NotifRecord(time = now, category = a.category, title = a.title, text = a.text, high = a.high)).takeLast(200) }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val pi = PendingIntent.getActivity(ctx, a.category.ordinal, Intent(ctx, MainActivity::class.java).putExtra("route", "notifications").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, a.category.channel)
            .setSmallIcon(R.drawable.ic_stat_hub).setContentTitle(a.title).setContentText(a.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(a.text))
            .setPriority(if (a.high) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi).setAutoCancel(true).build()
        try { NotificationManagerCompat.from(ctx).notify((a.category.name + a.title).hashCode(), n) } catch (_: SecurityException) {}
    }
}
