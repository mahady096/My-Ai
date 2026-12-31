package com.mahady.jarvis

/** Deterministic on-device planner for safe, locally supported commands. */
object JarvisAgentPlanner {
    data class Plan(val steps: List<String>, val explanation: String)

    fun create(raw: String): Plan? {
        val input = raw.trim()
        val prefix = listOf("পরিকল্পনা করে করো", "একাধিক কাজ করো", "plan and do")
            .firstOrNull { input.lowercase().startsWith(it) } ?: return null
        val body = input.substring(prefix.length).trim().trimStart(':', ',', ' ')
        if (body.isBlank()) return Plan(emptyList(), "কাজগুলো বলুন।")
        val steps = body.split(Regex("(?i)\\s+(?:তারপর|এরপর|then)\\s+"))
            .map { it.trim().trimEnd('.', '।', ' ') }.filter { it.isNotBlank() }
        if (steps.size !in 2..4) return Plan(emptyList(), "একবারে ২ থেকে ৪টি ধাপ দিন। প্রতিটি ধাপের মাঝে তারপর বলুন।")
        val unsupported = steps.firstOrNull { !isSupported(it) }
        if (unsupported != null) return Plan(emptyList(), "এই পরিকল্পনার একটি ধাপ এখনো সমর্থিত নয়: $unsupported। কোনো কাজ শুরু করিনি।")
        return Plan(steps, "পরিকল্পনায় ${steps.size}টি ধাপ আছে।")
    }

    private fun isSupported(raw: String): Boolean {
        val c = raw.lowercase().trim()
        val taskAction = listOf("কাজ যোগ", "নতুন কাজ", "add task", "আমার কাজ", "কাজের তালিকা",
            "list tasks", "কাজ শেষ", "সম্পন্ন কাজ মুছে", "clear completed tasks").any { c.contains(it) }
        return taskAction || JarvisOfflinePowers.answer(raw) != null
    }
}
