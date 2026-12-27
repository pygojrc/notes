package dev.islan.notes.device

import dev.islan.notes.core.Reminder
import java.io.File

internal data class ReminderPlan(
    val next: Long?,
    val due: Map<String, Long>,
    val retain: Map<String, Long>,
    val cancel: Set<String>
)

internal fun planReminders(
    notes: List<Reminder>,
    now: Long,
    delivered: Map<String, Long>
): ReminderPlan {
    val due = mutableMapOf<String, Long>()
    val retain = mutableMapOf<String, Long>()
    var next: Long? = null
    for (note in notes) {
        if (note.deletedAt != null) continue
        val time = note.reminderAt ?: continue
        when {
            delivered[note.id] == time -> retain[note.id] = time
            time <= now -> due[note.id] = time
            next == null || time < next -> next = time
        }
    }
    return ReminderPlan(next, due, retain, delivered.keys - retain.keys)
}

internal class ApplicationLock(private val marker: File) {
    val enabled: Boolean get() = marker.exists()

    fun set(value: Boolean) {
        if (value) marker.createNewFile() else if (enabled) check(marker.delete())
        check(enabled == value)
    }
}

internal class ReminderGeneration {
    private var number = 0L

    @Synchronized
    fun begin(): Long = ++number

    @Synchronized
    fun publish(action: () -> Unit) {
        action()
        number++
    }

    @Synchronized
    fun ifCurrent(start: Long, action: () -> Unit) {
        if (number == start) action()
    }
}
