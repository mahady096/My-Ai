package com.mahady.jarvis

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.ArrayDeque
import java.util.Locale

/**
 * Opt-in, on-device notification reader. Notification text is kept in memory only;
 * it is never written to disk or sent to the cloud.
 */
class JarvisNotificationListenerService : NotificationListenerService() {
    companion object {
        private data class Item(val app: String, val title: String, val body: String, val time: Long)
        private val lock = Any()
        private val items = ArrayDeque<Item>()
        @Volatile var connected: Boolean = false
            private set

        fun latestForSpeech(locked: Boolean): String {
            val snapshot = synchronized(lock) { items.toList().sortedByDescending { it.time }.take(8) }
            if (snapshot.isEmpty()) return "নতুন কোনো নোটিফিকেশন পাওয়া যায়নি।"
            return snapshot.joinToString("। ") { item ->
                if (locked) "${item.app} থেকে নোটিফিকেশন এসেছে" else {
                    val title = item.title.ifBlank { item.app }
                    val safeBody = if (isSensitive(item.title + " " + item.body)) {
                        "ব্যক্তিগত বা সংবেদনশীল নোটিফিকেশনের লেখা গোপন রাখা হয়েছে"
                    } else item.body.take(180).ifBlank { "বিস্তারিত লেখা নেই" }
                    "${item.app}: ${title}. ${safeBody}"
                }
            }.take(900)
        }

        private fun isSensitive(value: String): Boolean {
            val s = value.lowercase(Locale.ROOT)
            return listOf("otp", "one time password", "verification code", "password", "passcode",
                "pin code", "transaction", "বিকাশ", "নগদ", "ওটিপি", "পিন", "পাসওয়ার্ড",
                "যাচাইকরণ কোড", "লেনদেন").any { s.contains(it) }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        connected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val body = extras.getCharSequence("android.text")?.toString().orEmpty()
        if (title.isBlank() && body.isBlank()) return
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) { sbn.packageName }
        synchronized(lock) {
            items.addFirst(Item(app, title.take(120), body.take(300), sbn.postTime))
            while (items.size > 12) items.removeLast()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit
}
