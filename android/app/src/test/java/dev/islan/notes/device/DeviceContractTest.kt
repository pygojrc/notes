package dev.islan.notes.device

import dev.islan.notes.core.Note
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element

class DeviceContractTest {
    @get:Rule val temp = TemporaryFolder()

    private val first = Note(reminderAt = 100)
    private val second = Note(reminderAt = 200)

    @Test
    fun bootRebuildsNextAlarmAndCatchesUpOnce() {
        val all = listOf(second, first, Note(), Note(reminderAt = 50, deletedAt = 90))
        val plan = planReminders(all, 100, emptyMap())
        assertEquals(200L, plan.next)
        assertEquals(mapOf(first.id to 100L), plan.due)
        val repeat = planReminders(all, 150, plan.due)
        assertTrue(repeat.due.isEmpty())
        assertEquals(plan.due, repeat.retain)
        assertEquals(200L, repeat.next)
        assertEquals(null, planReminders(all, 200, plan.due).next)
    }

    @Test
    fun revokedPermissionNeverSilentlyMarksDelivered() {
        val plan = planReminders(listOf(first), 101, emptyMap())
        val blocked = planReminders(listOf(first), 201, plan.retain)
        assertEquals(mapOf(first.id to 100L), blocked.due)
        assertEquals(emptyMap<String, Long>(), blocked.retain)
    }

    @Test
    fun rescheduleAndDeletionInvalidateOldNotifications() {
        val wasDelivered = mapOf(first.id to 100L, second.id to 200L)
        val all = listOf(first.copy(reminderAt = 900), second.copy(deletedAt = 201))
        val plan = planReminders(all, 210, wasDelivered)
        assertEquals(900L, plan.next)
        assertEquals(wasDelivered.keys, plan.cancel)
        assertTrue(plan.due.isEmpty())
        assertEquals(null, planReminders(emptyList(), 211, wasDelivered).next)
    }

    @Test
    fun matchingDeliverySurvivesClockRollbackAndSameTimeIsNotAKey() {
        val notes = listOf(first, second.copy(reminderAt = 100, archived = true))
        val delivered = planReminders(notes, 100, emptyMap()).due
        assertEquals(2, delivered.size)
        val rewind = planReminders(notes, 5, delivered)
        assertEquals(delivered, rewind.retain)
        assertEquals(null, rewind.next)
    }

    @Test
    fun lockSurvivesReopeningAndWriteFailureIsNotSuccess() {
        val marker = File(temp.root, "lock")
        val first = ApplicationLock(marker)
        assertFalse(first.enabled)
        first.set(true)
        first.set(true)
        assertTrue(ApplicationLock(marker).enabled)
        first.set(false)
        assertFalse(ApplicationLock(marker).enabled)
        val inaccessible = File(temp.newFile(), "not-a-directory")
        assertTrue(runCatching { ApplicationLock(inaccessible).set(true) }.isFailure)
    }

    @Test
    fun olderBootReadAndItsRetryCannotReplaceFreshSchedule() {
        val version = ReminderGeneration()
        val oldRead = version.begin()
        var at: Long? = null
        version.publish { at = 200 }
        version.ifCurrent(oldRead) { at = 600000 }
        assertEquals(200L, at)
        val fresh = version.begin()
        version.ifCurrent(fresh) { at = 300 }
        assertEquals(300L, at)
    }

    @Test
    fun minimalPublicSurfaceAndSystemWakeups() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val receivers = manifest.getElementsByTagName("receiver")
        val active = (0 until receivers.length).map { receivers.item(it) as Element }
            .filterNot { it.getAttribute("tools:node") == "remove" }
        assertEquals(setOf(".device.NoteWidget", ".device.ReminderReceiver"),
            active.map { it.getAttribute("android:name") }.toSet())
        assertTrue(active.all { it.getAttribute("android:exported") == "false" })
        val actions = manifest.getElementsByTagName("action")
        val names = (0 until actions.length).map { (actions.item(it) as Element).getAttribute("android:name") }
        assertTrue("android.intent.action.BOOT_COMPLETED" in names)
        assertTrue("android.intent.action.MY_PACKAGE_REPLACED" in names)
        assertTrue("android.appwidget.action.APPWIDGET_UPDATE" in names)
        val microphone = manifest.getElementsByTagName("uses-feature").item(0) as Element
        assertEquals("android.hardware.microphone", microphone.getAttribute("android:name"))
        assertEquals("false", microphone.getAttribute("android:required"))
        val permissions = manifest.getElementsByTagName("uses-permission")
        assertEquals(setOf("android.permission.POST_NOTIFICATIONS", "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.RECORD_AUDIO"),
            (0 until permissions.length).map { (permissions.item(it) as Element).getAttribute("android:name") }.toSet())
    }

    @Test
    fun overlappingReadsPreferTheLastRequestedDatabaseSnapshot() {
        val generation = ReminderGeneration()
        val earlier = generation.begin()
        val latest = generation.begin()
        var chosen = 0
        generation.ifCurrent(earlier) { generation.publish { chosen = 1 } }
        generation.ifCurrent(latest) { generation.publish { chosen = 2 } }
        assertEquals(2, chosen)
    }
}
