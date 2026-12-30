package com.mahady.jarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/** Small opt-in local notes store. Content stays in app-private SharedPreferences. */
object JarvisLocalStore {
    private const val PREFS = "jarvis_local_data"
    private const val NOTES = "notes"

    fun addNote(context: Context, note: String): Boolean {
        val clean = note.trim().take(500)
        if (clean.isBlank()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val data = try { JSONArray(prefs.getString(NOTES, "[]")) } catch (_: Exception) { JSONArray() }
        data.put(JSONObject().put("text", clean).put("created", System.currentTimeMillis()))
        while (data.length() > 100) data.remove(0)
        return prefs.edit().putString(NOTES, data.toString()).commit()
    }

    fun listNotes(context: Context): List<String> {
        val data = try {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(NOTES, "[]"))
        } catch (_: Exception) { JSONArray() }
        return (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() }
        }
    }

    fun clearNotes(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(NOTES).commit()

    fun scheduleReminder(context: Context, delayMs: Long, message: String): Boolean {
        if (delayMs !in 1_000L..(30L * 24 * 60 * 60 * 1000)) return false
        val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        val intent = Intent(context, JarvisReminderReceiver::class.java)
            .putExtra("message", message.take(300))
            .putExtra("id", id)
        val pending = PendingIntent.getBroadcast(
            context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMs, pending)
            } else {
                alarm.set(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMs, pending)
            }
            true
        } catch (_: Exception) { false }
    }
}

class JarvisReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val channelId = "jarvis_reminders"
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Jarvis reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val message = intent.getStringExtra("message").orEmpty().ifBlank { "আপনার একটি রিমাইন্ডার আছে।" }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.app.Notification.Builder(context, channelId)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Jarvis রিমাইন্ডার")
            .setContentText(message)
            .setAutoCancel(true)
            .build()
        manager.notify(intent.getIntExtra("id", 9901), notification)
    }
}
