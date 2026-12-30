package com.mahady.jarvis

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

/**
 * User-enabled Android accessibility bridge for Jarvis phone-control features.
 * The AI agent will call these bounded actions in a later integration step.
 * Sensitive actions must remain behind a separate user confirmation flow.
 */
class JarvisAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private data class VisibleItem(
        val nodeIndex: Int,
        val label: String,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean
    )

    private fun visibleItems(maxItems: Int = 80): List<VisibleItem> {
        val root = rootInActiveWindow ?: return emptyList()
        val output = mutableListOf<VisibleItem>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && output.size < maxItems && visited++ < 500) {
            val node = queue.removeFirst()
            // Never expose text entered into password fields to screen summaries or cloud prompts.
            val label = if (node.isPassword) "" else
                (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.trim().orEmpty()
            if (label.isNotEmpty()) {
                output.add(VisibleItem(output.size + 1, label.take(140), node.isClickable,
                    node.isEditable, node.isScrollable))
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return output
    }

    /** Numbered, bounded screen map for voice-guided control. */
    fun describeVisibleElements(maxItems: Int = 45): String {
        val items = visibleItems(maxItems)
        if (items.isEmpty()) return "স্ক্রিনের তথ্য পাওয়া যায়নি।"
        return items.joinToString("\\n") { item ->
            val type = when {
                item.editable -> "লেখার ঘর"
                item.clickable -> "চাপার উপাদান"
                item.scrollable -> "স্ক্রল"
                else -> "লেখা"
            }
            "${item.nodeIndex}. [$type] ${item.label}"
        }
    }

    /** Returns a compact text snapshot; password values are deliberately omitted. */
    fun readVisibleScreen(maxItems: Int = 80): String {
        val items = visibleItems(maxItems)
        return items.joinToString("\\n") { item ->
            (if (item.clickable) "[বোতাম] " else "") + item.label
        }.ifBlank { "এই স্ক্রিনে পড়ার মতো কিছু পাওয়া যায়নি।" }
    }

    private fun isSensitiveActionLabel(label: String): Boolean {
        val value = label.lowercase(Locale.ROOT)
        val blocked = listOf(
            "send", "পাঠান", "পাঠাও", "delete", "মুছে ফেল", "remove",
            "pay", "payment", "পেমেন্ট", "টাকা", "buy", "purchase", "কিনুন",
            "confirm", "নিশ্চিত", "otp", "password", "পাসওয়ার্ড", "pin", "পিন"
        )
        return blocked.any { value.contains(it) }
    }

    /** Click a numbered visible item only when it is a normal, non-sensitive control. */
    fun clickVisibleIndex(index: Int): Boolean {
        if (index !in 1..80) return false
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var current = 0
        while (queue.isNotEmpty() && visited++ < 500) {
            val node = queue.removeFirst()
            val label = if (node.isPassword) "" else
                (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.trim().orEmpty()
            if (label.isNotEmpty()) {
                current++
                if (current == index) {
                    if (isSensitiveActionLabel(label)) return false
                    var target: AccessibilityNodeInfo? = node
                    while (target != null) {
                        if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                        target = target.parent
                    }
                    return false
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return false
    }

    /** Clicks a visible element by its exact/containing text. No message is sent automatically. */
    fun clickVisibleText(query: String): Boolean {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 250) {
            val node = queue.removeFirst()
            val label = (node.text ?: node.contentDescription)?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (label == needle || label.contains(needle)) {
                if (isSensitiveActionLabel(label)) return false
                var target: AccessibilityNodeInfo? = node
                while (target != null) {
                    if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    target = target.parent
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return false
    }

    /** Finds a visible editable field by its label and enters text. */
    fun enterTextInVisibleField(labelQuery: String, value: String): Boolean {
        val needle = labelQuery.trim().lowercase(Locale.ROOT)
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 300) {
            val node = queue.removeFirst()
            val label = listOfNotNull(node.text, node.contentDescription, node.hintText)
                .joinToString(" ").lowercase(Locale.ROOT)
            if (node.isEditable && !node.isPassword && (needle.isEmpty() || label.contains(needle))) {
                val args = android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }
                return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return false
    }

    fun scrollForward(): Boolean =
        performScroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) || swipeVertically(up = true)

    fun scrollBackward(): Boolean =
        performScroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) || swipeVertically(up = false)

    /** Fallback for apps whose scroll container does not expose ACTION_SCROLL. */
    private fun swipeVertically(up: Boolean): Boolean {
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return false
        val path = android.graphics.Path().apply {
            val x = width / 2f
            val fromY = if (up) height * 0.78f else height * 0.28f
            val toY = if (up) height * 0.28f else height * 0.78f
            moveTo(x, fromY)
            lineTo(x, toY)
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 350))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun performScroll(action: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 250) {
            val node = queue.removeFirst()
            if (node.isScrollable && node.performAction(action)) return true
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return false
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
}
