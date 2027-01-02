package com.mahady.jarvis

/**
 * Bounded execution state for Jarvis agent tasks.
 *
 * This class does not perform Android actions itself. It validates and tracks
 * the locally executable steps; JarvisService remains the only action dispatcher.
 */
class JarvisAgentRuntime private constructor(
    val goal: String,
    val createdAtMs: Long
) {
    data class Step(val index: Int, val command: String, val attempt: Int = 1)

    enum class State { READY, RUNNING, WAITING_FOR_USER, COMPLETED, STOPPED }

    private var current: Step? = null
    private var screenBeforeStep: String = ""
    private var nextIndex = 1
    var state: State = State.READY
        private set
    val completedSteps = mutableListOf<String>()
    val observations = mutableListOf<String>()

    fun beginStep(command: String, screenBefore: String = ""): Step? {
        if (state == State.STOPPED || state == State.COMPLETED || state == State.WAITING_FOR_USER || command.isBlank()) return null
        val step = Step(nextIndex++, command)
        current = step
        screenBeforeStep = normalizeScreen(screenBefore)
        state = State.RUNNING
        return step
    }

    /** Store a short, password-safe accessibility observation for diagnostics/context. */
    fun observe(screenText: String?) {
        val safe = screenText.orEmpty()
            .lineSequence()
            .filterNot { line ->
                val value = line.lowercase()
                listOf("password", "পাসওয়ার্ড", "পাসওয়ার্ড", "otp", "পিন", "pin").any(value::contains)
            }
            .take(12)
            .joinToString(" | ")
            .take(700)
        if (safe.isNotBlank()) {
            observations.add(safe)
            while (observations.size > 8) observations.removeAt(0)
        }
    }

    /**
     * Verify UI-changing actions by comparing the accessibility tree before and after.
     * null means this step is not a UI mutation and can use its local handler result.
     */
    fun verifyCurrent(screenAfter: String): Boolean? {
        val step = current ?: return false
        val command = step.command.lowercase()
        val uiMutation = listOf(
            "খোলো ", "খুলো ", "open ", "চালু কর ", "অ্যাপ ",
            "চাপ দাও", "ক্লিক কর", "টাচ কর", "click ", "tap ",
            "টাইপ কর", "লিখে দাও", "type ",
            "স্ক্রল", "scroll ", "পেছনে যাও", "পিছনে যাও", "ব্যাক যাও", "go back",
            "হোমে যাও", "হোম স্ক্রিন", "go home"
        ).any { command.contains(it) }
        if (!uiMutation) return null
        val after = normalizeScreen(screenAfter)
        if (screenBeforeStep.isBlank() || after.isBlank()) return false
        return after != screenBeforeStep
    }

    private fun normalizeScreen(value: String): String =
        value.lineSequence().map { it.trim() }.filter { it.isNotBlank() }
            .take(45).joinToString("|").take(4000)

    /** Mark the current step as completed only when the local handler reports success. */
    fun completeCurrent(success: Boolean, detail: String = "") {
        val step = current ?: return
        if (success) {
            completedSteps.add(step.command)
            if (detail.isNotBlank()) observe(detail)
            current = null
            screenBeforeStep = ""
            state = State.READY
        } else {
            // Never blindly retry UI actions: a click/type may have succeeded even if
            // the app did not expose a reliable acknowledgement.
            state = State.WAITING_FOR_USER
            if (detail.isNotBlank()) observe(detail)
        }
    }

    /** Discard an uncertain step only after the user explicitly says to continue. */
    fun skipCurrent() {
        current = null
        screenBeforeStep = ""
        if (state != State.STOPPED) state = State.READY
    }

    fun stop() {
        current = null
        screenBeforeStep = ""
        state = State.STOPPED
    }

    companion object {
        fun create(goal: String, steps: List<String>): JarvisAgentRuntime? {
            if (goal.isBlank() || steps.size !in 2..6) return null
            if (steps.any { JarvisAgentPlanner.containsSensitiveActionForRuntime(it) }) return null
            return JarvisAgentRuntime(goal.trim(), System.currentTimeMillis())
        }
    }
}
