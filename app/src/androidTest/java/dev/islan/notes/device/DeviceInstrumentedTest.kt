package dev.islan.notes.device

import android.app.Notification
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.islan.notes.R
import dev.islan.notes.core.newId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Test
    fun standaloneLauncherUsesNewLabelAndRendersMaskedArtwork() {
        val manager = context.packageManager
        assertEquals("dev.xiaoyu.notes.debug", context.packageName)
        assertEquals("小鱼笔记", manager.getApplicationLabel(context.applicationInfo))
        val icon = manager.getApplicationIcon(context.packageName)
        assertTrue(icon is AdaptiveIconDrawable)
        val output = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 192, 192)
        icon.draw(Canvas(output))
        val pixels = (32..160 step 4).flatMap { x -> (32..160 step 4).map { y -> output.getPixel(x,y) } }
        assertTrue(pixels.distinct().size > 100)
        assertEquals(255, Color.alpha(output.getPixel(96,96)))
    }

    @Test
    fun systemFindsPrivateWidgetWithTwoStaticActions() {
        val widget = ComponentName(context, NoteWidget::class.java)
        val provider = context.packageManager.getReceiverInfo(widget, PackageManager.GET_META_DATA)
        assertFalse(provider.exported)
        assertEquals(context.packageName, provider.packageName)
        assertEquals("小鱼笔记 · 随手记", provider.loadLabel(context.packageManager))
        assertEquals(context.packageName, launchAction(context, create = true).creatorPackage)
        assertEquals(context.packageName, launchIntent(context, create = true).component?.packageName)
        assertEquals(context.packageName + ".NEW_NOTE", Device.EXTRA_NEW_NOTE)
        assertTrue(provider.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER) != 0)
        instrumentation.runOnMainSync {
            val result = widgetViews(context).apply(context, FrameLayout(context)) as ViewGroup
            val open = result.findViewById<TextView>(R.id.device_open)
            val create = result.findViewById<TextView>(R.id.device_create)
            assertEquals("小鱼笔记", open.text.toString())
            assertEquals("新建", create.text.toString())
            assertTrue(open.hasOnClickListeners())
            assertTrue(create.hasOnClickListeners())
            assertNotEquals(launchAction(context), launchAction(context, create = true))
        }
    }

    @Test
    fun privateNotificationUsesOpaqueRouteAndFixedText() {
        val id = newId()
        val notice = reminderNotification(context, id)
        assertEquals(Notification.VISIBILITY_SECRET, notice.visibility)
        assertEquals("小鱼笔记提醒", notice.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("打开应用查看笔记", notice.extras.getCharSequence(Notification.EXTRA_TEXT))
        val tap = requireNotNull(notice.contentIntent)
        if (Build.VERSION.SDK_INT >= 31) assertTrue(tap.isImmutable)
        val intent = launchIntent(context, noteId = id)
        assertEquals(context.packageName, tap.creatorPackage)
        assertEquals(context.packageName, intent.component?.packageName)
        assertEquals(context.packageName + ".NOTE_ID", Device.EXTRA_NOTE_ID)
        assertEquals(id, intent.getStringExtra(Device.EXTRA_NOTE_ID))
        assertNotEquals(tap, launchAction(context, noteId = newId()))
        assertNotEquals(tap, launchAction(context, create = true))
        assertFalse(intent.getBooleanExtra(Device.EXTRA_NEW_NOTE, false))
        assertTrue(launchIntent(context, create = true).getBooleanExtra(Device.EXTRA_NEW_NOTE, false))
    }

    @Test
    fun scheduledTokenIsImmutableAndCancellationRemovesIt() {
        val slot = AlarmSlot(context, 8174)
        try {
            slot.update(System.currentTimeMillis() + 3600000)
            val pending = slot.current()
            assertNotNull(pending)
            if (Build.VERSION.SDK_INT >= 31) assertTrue(requireNotNull(pending).isImmutable)
        } finally {
            slot.update(null)
        }
        assertNull(slot.current())
    }
}
