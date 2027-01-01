package com.mahady.jarvis

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Persistent, user-confirmed SMS queue. WhatsApp is deliberately not handled here. */
object JarvisSmsQueue {
    private const val PREFS = "jarvis_sms_queue"
    private const val ITEMS = "items"
    private val lock = Any()

    data class Item(
        val id: String, val name: String, val number: String, val body: String,
        val status: String, val createdAt: Long, val detail: String
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun read(context: Context): JSONArray = try { JSONArray(prefs(context).getString(ITEMS, "[]")) } catch (_: Exception) { JSONArray() }
    private fun save(context: Context, data: JSONArray): Boolean = prefs(context).edit().putString(ITEMS, data.toString()).commit()

    fun enqueue(context: Context, name: String, number: String, body: String): Boolean = synchronized(lock) {
        val cleanNumber = number.trim()
        val cleanBody = body.trim().take(1200)
        if (cleanNumber.isBlank() || cleanBody.isBlank()) return false
        val data = read(context)
        data.put(JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("name", name.take(100))
            .put("number", cleanNumber)
            .put("body", cleanBody)
            .put("status", "PENDING")
            .put("createdAt", System.currentTimeMillis())
            .put("detail", "ব্যবহারকারীর অনুমতিতে Queue-তে রাখা হয়েছে"))
        while (data.length() > 100) data.remove(0)
        save(context, data)
    }

    fun schedule(context: Context) {
        // A previously permission-blocked item becomes eligible only after the user grants SMS access.
        synchronized(lock) {
            val data = read(context)
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                if (item.optString("status") == "NEEDS_PERMISSION") {
                    item.put("status", "PENDING").put("detail", "SMS অনুমতি পাওয়া গেছে; পাঠানোর অপেক্ষায়")
                }
            }
            save(context, data)
        }
        val request = OneTimeWorkRequestBuilder<JarvisSmsWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("jarvis-confirmed-sms-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun summary(context: Context): String = synchronized(lock) {
        val data = read(context)
        if (data.length() == 0) return "Queue খালি।"
        val lines = mutableListOf<String>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val status = when (item.optString("status")) {
                "PENDING" -> "অপেক্ষমাণ"
                "SENDING" -> "পাঠানোর সময় অ্যাপ বন্ধ হয়েছিল—অবস্থা নিশ্চিত নয়; ডুপ্লিকেট এড়াতে স্বয়ংক্রিয়ভাবে আবার পাঠানো হবে না"
                "SENT" -> "ফোনের SMS সার্ভিসে জমা হয়েছে (ডেলিভারি নিশ্চিত নয়)"
                "FAILED" -> "ব্যর্থ: " + item.optString("detail")
                "NEEDS_PERMISSION" -> "SMS অনুমতি প্রয়োজন"
                else -> item.optString("status")
            }
            lines.add("• ${item.optString("name")} — $status")
        }
        lines.takeLast(12).joinToString("\n")
    }

    internal fun nextPending(context: Context): JSONObject? = synchronized(lock) {
        val data = read(context)
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (item.optString("status") == "PENDING") {
                item.put("status", "SENDING")
                item.put("detail", "SMS সার্ভিসে জমা দেওয়ার চেষ্টা চলছে")
                save(context, data)
                return item
            }
        }
        null
    }

    internal fun update(context: Context, id: String, status: String, detail: String) = synchronized(lock) {
        val data = read(context)
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (item.optString("id") == id) {
                item.put("status", status).put("detail", detail)
                save(context, data)
                return
            }
        }
    }

    internal fun restorePermissionBlocked(context: Context) = synchronized(lock) {
        val data = read(context)
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (item.optString("status") == "SENDING") {
                item.put("status", "FAILED").put("detail", "অ্যাপ বন্ধ হওয়ার সময় ফল নিশ্চিত করা যায়নি; ডুপ্লিকেট SMS ঠেকাতে আবার পাঠানো হয়নি")
            }
        }
        save(context, data)
    }
}

class JarvisSmsWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (applicationContext.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            // Keep items visible and never send until the user grants the runtime permission.
            val item = JarvisSmsQueue.nextPending(applicationContext)
            if (item != null) JarvisSmsQueue.update(applicationContext, item.optString("id"), "NEEDS_PERMISSION", "SMS পাঠানোর অনুমতি দেওয়া হয়নি")
            return Result.success()
        }
        while (true) {
            val item = JarvisSmsQueue.nextPending(applicationContext) ?: break
            val id = item.optString("id")
            try {
                @Suppress("DEPRECATION")
                val manager = SmsManager.getDefault()
                val parts = manager.divideMessage(item.optString("body"))
                if (parts.size > 1) manager.sendMultipartTextMessage(item.optString("number"), null, parts, null, null)
                else manager.sendTextMessage(item.optString("number"), null, item.optString("body"), null, null)
                JarvisSmsQueue.update(applicationContext, id, "SENT", "Android SMS সার্ভিসে জমা হয়েছে; প্রাপকের ফোনে পৌঁছেছে কি না নিশ্চিত নয়")
            } catch (e: Exception) {
                JarvisSmsQueue.update(applicationContext, id, "FAILED", e.message ?: "SMS পাঠানো যায়নি")
            }
        }
        return Result.success()
    }
}
