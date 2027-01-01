package com.mahady.jarvis

/** Safe on-device task planner. Cloud reasoning is deliberately separate from execution. */
object JarvisAgentPlanner {
    data class Plan(val steps: List<String>, val explanation: String)

    fun create(raw: String): Plan? {
        val input = raw.trim()
        val prefix = listOf("পরিকল্পনা করে করো", "একাধিক কাজ করো", "এজেন্ট মোডে করো", "নিজে পরিকল্পনা করে", "plan and do", "agent mode")
            .firstOrNull { input.lowercase().startsWith(it) } ?: return null
        val body = input.substring(prefix.length).trim().trimStart(':', ',', ' ')
        if (body.isBlank()) return Plan(emptyList(), "কাজগুলো বলুন।")
        val steps = body.split(Regex("(?i)\\s+(?:তারপর|এরপর|then)\\s+"))
            .map { it.trim().trimEnd('.', '।', ' ') }.filter { it.isNotBlank() }
        if (steps.size !in 2..6) return Plan(emptyList(), "একবারে ২ থেকে ৬টি ধাপ দিন। প্রতিটি ধাপের মাঝে তারপর বলুন।")
        val unsafe = steps.firstOrNull { containsSensitiveAction(it) }
        if (unsafe != null) return Plan(emptyList(), "পরিকল্পনায় সংবেদনশীল কাজ আছে। নিরাপত্তার জন্য এই ধাপগুলো স্বয়ংক্রিয়ভাবে করিনি; নিজে স্ক্রিনে যাচাই করুন।")
        val unsupported = steps.firstOrNull { !isSupported(it) }
        if (unsupported != null) return Plan(emptyList(), "এই পরিকল্পনার একটি ধাপ এখনো সমর্থিত নয়: $unsupported। কোনো কাজ শুরু করিনি।")
        return Plan(steps, "পরিকল্পনায় ${steps.size}টি ধাপ আছে।")
    }

    internal fun containsSensitiveActionForRuntime(raw: String): Boolean = containsSensitiveAction(raw)

    private fun containsSensitiveAction(raw: String): Boolean {
        val c = raw.lowercase().trim()
        return listOf(
            "send", "পাঠাও", "পাঠিয়ে দাও", "পাঠিয়ে দাও", "delete", "মুছে ফেল",
            "payment", "পেমেন্ট", "টাকা পাঠাও", "buy", "purchase", "কিনুন",
            "otp", "password", "পাসওয়ার্ড", "পাসওয়ার্ড", "pin", "পিন"
        ).any { c.contains(it) }
    }

    private fun isSupported(raw: String): Boolean {
        val c = raw.lowercase().trim()
        val taskAction = listOf("কাজ যোগ", "নতুন কাজ", "add task", "আমার কাজ", "কাজের তালিকা",
            "list tasks", "কাজ শেষ", "সম্পন্ন কাজ মুছে", "clear completed tasks").any { c.contains(it) }
        val appLaunch = c.startsWith("খোলো ") || c.startsWith("খুলো ") ||
            c.startsWith("open ") || c.startsWith("চালু কর ") ||
            c.startsWith("অ্যাপ খোলো ") || c.startsWith("অ্যাপ চালু ") ||
            (c.startsWith("অ্যাপ ") && (c.endsWith(" খোলো") || c.endsWith(" খুলে দাও")))
        val accessibilityAction = listOf(
            "স্ক্রিনে কী", "স্ক্রিনে কি", "স্ক্রিন পড়", "স্ক্রিন পড়", "read screen",
            "স্ক্রিনের বাটন", "স্ক্রিনের অপশন", "show screen buttons",
            "চাপ দাও", "ক্লিক কর", "টাচ কর", "click ", "tap ",
            "টাইপ কর", "লিখে দাও", "type ",
            "স্ক্রল নিচে", "নিচে স্ক্রল", "scroll down",
            "স্ক্রল উপরে", "উপরে স্ক্রল", "scroll up",
            "পেছনে যাও", "পিছনে যাও", "ব্যাক যাও", "go back",
            "হোমে যাও", "হোম স্ক্রিন", "go home"
        ).any { c.contains(it) }
        return taskAction || appLaunch || accessibilityAction || JarvisOfflinePowers.answer(raw) != null
    }
}
