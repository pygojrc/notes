package dev.islan.notes.device

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.islan.notes.MainActivity
import dev.islan.notes.R

internal fun launchIntent(context: Context, noteId: String? = null, create: Boolean = false) =
    Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        identifier = noteId ?: if (create) "create" else "open"
        if (noteId != null) putExtra(Device.EXTRA_NOTE_ID, noteId)
        if (create) putExtra(Device.EXTRA_NEW_NOTE, true)
    }

internal fun launchAction(context: Context, noteId: String? = null, create: Boolean = false): PendingIntent =
    PendingIntent.getActivity(
        context, 0, launchIntent(context, noteId, create),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

internal fun widgetViews(context: Context) = RemoteViews(context.packageName, R.layout.device_widget).apply {
    setOnClickPendingIntent(R.id.device_open, launchAction(context))
    setOnClickPendingIntent(R.id.device_create, launchAction(context, create = true))
}

class NoteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        manager.updateAppWidget(appWidgetIds, widgetViews(context))
    }
}
