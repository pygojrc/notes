package dev.islan.notes

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PickerTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun launchLocalOnlyPickersAndHandleCancellation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val requests = LinkedBlockingQueue<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_OPEN_DOCUMENT && intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
                requests.add(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            fun verify(action: String, mime: String) {
                val intent = requireNotNull(requests.poll(4, TimeUnit.SECONDS))
                assertEquals(action, intent.action)
                assertEquals(mime, intent.type)
                if (action == Intent.ACTION_CREATE_DOCUMENT) {
                    assertTrue(requireNotNull(intent.getStringExtra(Intent.EXTRA_TITLE)).startsWith("小鱼笔记"))
                }
                assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
                rule.waitForIdle()
            }
            for (label in listOf("完整备份", "导出 Markdown", "恢复备份")) {
                rule.onNodeWithContentDescription("设置").performClick()
                rule.onNodeWithText(label).performScrollTo().performClick()
                verify(if (label == "恢复备份") Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT, "application/zip")
            }
            rule.onNodeWithContentDescription("新建笔记").performClick()
            rule.onNodeWithContentDescription("图片").performClick()
            verify(Intent.ACTION_OPEN_DOCUMENT, "image/*")
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }
}
