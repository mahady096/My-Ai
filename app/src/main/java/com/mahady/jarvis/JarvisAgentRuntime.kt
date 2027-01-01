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
    private var nextIndex = 1
    var state: State = State.READY
        private set
    val completedSteps = mutableListOf<String>()
    val observations = mutableListOf<String>()

    fun beginStep(command: String): Step? {
        if (state == State.STOPPED || state == State.COMPLETED || state == State.WAITING_FOR_USER || command.isBlank()) return null
        val step = Step(nextIndex++, command)
        current = step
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

    /** Mark the current step as completed only when the local handler reports success. */
    fun completeCurrent(success: Boolean, detail: String = "") {
        val step = current ?: return
        if (success) {
            completedSteps.add(step.command)
            if (detail.isNotBlank()) observe(detail)
            current = null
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
        if (state != State.STOPPED) state = State.READY
    }

    fun stop() {
        current = null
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
