package com.ratchef.cook

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.mutableStateListOf
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ratchef.MainActivity
import com.ratchef.R
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A cooking timer. Running: [endsAt] (wall clock ms). Paused: [pausedLeftMs]. */
data class CookTimer(
    val id: String,
    val label: String,       // "Step 2 · 6–7 min"
    val recipeTitle: String,
    val totalMs: Long,
    val endsAt: Long,
    val pausedLeftMs: Long? = null,
) {
    val paused get() = pausedLeftMs != null
    fun leftMs(now: Long = System.currentTimeMillis()) = pausedLeftMs ?: (endsAt - now).coerceAtLeast(0)
    fun done(now: Long = System.currentTimeMillis()) = !paused && endsAt <= now
}

/**
 * All cooking timers. They survive leaving cook mode and closing the app (kept in preferences),
 * and ring through an exact alarm + notification even when the phone is locked.
 */
object CookTimers {

    val timers = mutableStateListOf<CookTimer>()
    private var loaded = false

    private const val CHANNEL_DONE = "timer_done"
    private const val CHANNEL_RUNNING = "timer_running"
    private const val NOTIF_RUNNING = 4100

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences("timers", Context.MODE_PRIVATE).getString("list", null) ?: return
        runCatching {
            val a = JSONArray(raw)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                timers.add(
                    CookTimer(
                        o.getString("id"), o.getString("label"), o.optString("recipe"), o.getLong("total"),
                        o.getLong("ends"), if (o.has("paused")) o.getLong("paused") else null,
                    )
                )
            }
        }
        // Drop timers that ended long ago.
        val now = System.currentTimeMillis()
        timers.removeAll { it.done(now) && now - it.endsAt > 30 * 60_000 }
    }

    private fun save(context: Context) {
        val a = JSONArray()
        timers.forEach { t ->
            a.put(JSONObject().apply {
                put("id", t.id); put("label", t.label); put("recipe", t.recipeTitle)
                put("total", t.totalMs); put("ends", t.endsAt)
                t.pausedLeftMs?.let { put("paused", it) }
            })
        }
        context.getSharedPreferences("timers", Context.MODE_PRIVATE).edit().putString("list", a.toString()).apply()
        updateRunningNotification(context)
    }

    fun start(context: Context, label: String, recipeTitle: String, seconds: Int) {
        load(context)
        val t = CookTimer(UUID.randomUUID().toString(), label, recipeTitle, seconds * 1000L, System.currentTimeMillis() + seconds * 1000L)
        timers.add(t)
        schedule(context, t)
        save(context)
    }

    fun togglePause(context: Context, id: String) {
        val i = timers.indexOfFirst { it.id == id }
        if (i < 0) return
        val t = timers[i]
        val now = System.currentTimeMillis()
        val next = if (t.paused) t.copy(endsAt = now + (t.pausedLeftMs ?: 0), pausedLeftMs = null)
        else t.copy(pausedLeftMs = t.leftMs(now))
        timers[i] = next
        if (next.paused) cancelAlarm(context, next) else schedule(context, next)
        save(context)
    }

    fun addMinute(context: Context, id: String) {
        val i = timers.indexOfFirst { it.id == id }
        if (i < 0) return
        val t = timers[i]
        val now = System.currentTimeMillis()
        val next = when {
            t.paused -> t.copy(pausedLeftMs = (t.pausedLeftMs ?: 0) + 60_000, totalMs = t.totalMs + 60_000)
            t.done(now) -> t.copy(endsAt = now + 60_000, totalMs = t.totalMs + 60_000)
            else -> t.copy(endsAt = t.endsAt + 60_000, totalMs = t.totalMs + 60_000)
        }
        timers[i] = next
        if (!next.paused) schedule(context, next)
        NotificationManagerCompat.from(context).cancel(id.hashCode())
        save(context)
    }

    fun remove(context: Context, id: String) {
        val t = timers.firstOrNull { it.id == id } ?: return
        timers.remove(t)
        cancelAlarm(context, t)
        NotificationManagerCompat.from(context).cancel(id.hashCode())
        save(context)
    }

    // ------------------------------------------------------------------ alarms & notifications

    private fun alarmIntent(context: Context, t: CookTimer): PendingIntent {
        val i = Intent(context, TimerDoneReceiver::class.java)
            .putExtra("id", t.id).putExtra("label", t.label).putExtra("recipe", t.recipeTitle)
        return PendingIntent.getBroadcast(
            context, t.id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun schedule(context: Context, t: CookTimer) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(context, t)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endsAt, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endsAt, pi)
    }

    private fun cancelAlarm(context: Context, t: CookTimer) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context, t))
    }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_DONE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "Cooking timers – done", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Rings when a cooking timer is up"
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_RUNNING) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RUNNING, "Cooking timers – running", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows running cooking timers"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** One quiet notification with a countdown to the next timer, while any run. */
    private fun updateRunningNotification(context: Context) {
        if (!canNotify(context)) return
        val now = System.currentTimeMillis()
        val running = timers.filter { !it.paused && !it.done(now) }.sortedBy { it.endsAt }
        val nm = NotificationManagerCompat.from(context)
        if (running.isEmpty()) {
            nm.cancel(NOTIF_RUNNING)
            return
        }
        ensureChannels(context)
        val next = running.first()
        val n = NotificationCompat.Builder(context, CHANNEL_RUNNING)
            .setSmallIcon(R.drawable.ic_rat_mark)
            .setContentTitle(if (running.size == 1) next.label else "${running.size} timers running")
            .setContentText(next.recipeTitle)
            .setWhen(next.endsAt)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .build()
        @Suppress("MissingPermission")
        nm.notify(NOTIF_RUNNING, n)
    }

    internal fun ring(context: Context, id: String, label: String, recipe: String) {
        updateRunningNotification(context)
        if (!canNotify(context)) return
        ensureChannels(context)
        val n = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_rat_mark)
            .setContentTitle("⏰ $label – done")
            .setContentText(recipe)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        n.flags = n.flags or android.app.Notification.FLAG_INSISTENT // keeps ringing until opened or dismissed
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(id.hashCode(), n)
    }

    fun elapsedNow() = SystemClock.elapsedRealtime()
}

/** Fires when a timer is up (also with the phone locked). */
class TimerDoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CookTimers.ring(
            context,
            intent.getStringExtra("id") ?: return,
            intent.getStringExtra("label") ?: "Timer",
            intent.getStringExtra("recipe") ?: "",
        )
    }
}
