package dev.micbypass.core

/** UsageEvents.Event 的最小投影，便于脱离 Android 单测。 */
data class FgEvent(val packageName: String, val type: Int, val timestamp: Long)

object ForegroundTracker {
    /** UsageEvents.Event.ACTIVITY_RESUMED（旧名 MOVE_TO_FOREGROUND） */
    const val ACTIVITY_RESUMED = 1

    fun reduce(current: String?, events: List<FgEvent>): String? =
        events
            .filter { it.type == ACTIVITY_RESUMED }
            .maxByOrNull { it.timestamp }
            ?.packageName
            ?: current
}
