package com.mahady.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** App-private offline to-do list. No account, network, or third-party service is used. */
object JarvisTaskStore {
    private const val PREFS = "jarvis_local_data"
    private const val TASKS = "tasks"

    data class Task(val id: Long, val title: String, val done: Boolean)

    private fun read(context: Context): JSONArray = try {
        JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TASKS, "[]"))
    } catch (_: Exception) { JSONArray() }

    @Synchronized
    fun add(context: Context, title: String): Boolean {
        val clean = title.trim().take(180)
        if (clean.isBlank()) return false
        val data = read(context)
        data.put(JSONObject().put("id", System.currentTimeMillis()).put("title", clean).put("done", false))
        while (data.length() > 100) data.remove(0)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TASKS, data.toString()).commit()
    }

    fun list(context: Context, includeDone: Boolean = false): List<Task> {
        val data = read(context)
        return (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.let { obj ->
                val title = obj.optString("title").trim()
                val done = obj.optBoolean("done", false)
                if (title.isBlank() || (!includeDone && done)) null
                else Task(obj.optLong("id"), title, done)
            }
        }
    }

    @Synchronized
    fun completeNext(context: Context): String? {
        val data = read(context)
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (!item.optBoolean("done", false)) {
                item.put("done", true)
                val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TASKS, data.toString()).commit()
                return if (saved) item.optString("title") else null
            }
        }
        return null
    }

    @Synchronized
    fun clearCompleted(context: Context): Int {
        val data = read(context)
        val kept = JSONArray()
        var removed = 0
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (item.optBoolean("done", false)) removed++ else kept.put(item)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TASKS, kept.toString()).commit()
        return removed
    }
}
