package com.leanbitlab.lwidget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.util.Log
import android.widget.Toast
import com.leanbitlab.lwidget.render.WidgetRenderer

internal class AgendaOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = targetIntent()
        if (target != null) {
            try {
                startActivity(target)
            } catch (e: ActivityNotFoundException) {
                Log.w("AgendaOpenActivity", "No app can open the agenda item", e)
                Toast.makeText(this, failureMessage(), Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                Log.w("AgendaOpenActivity", "Cannot open the agenda item", e)
                Toast.makeText(this, failureMessage(), Toast.LENGTH_SHORT).show()
            }
        } else {
            Log.w("AgendaOpenActivity", "No app is available to open the agenda item")
            Toast.makeText(this, failureMessage(), Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    internal fun targetIntent(): Intent? {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        return when (intent.getStringExtra(EXTRA_TARGET)) {
            TARGET_CREATE_EVENT -> Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            AgendaRowsStore.EVENT -> if (id >= 0) Intent(Intent.ACTION_VIEW,
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                } else null
            AgendaRowsStore.TASK -> if (id > 0) Intent(Intent.ACTION_VIEW,
                ContentUris.withAppendedId(Uri.parse("content://org.tasks/tasks"), id)).apply {
                    setPackage("org.tasks")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                } else WidgetRenderer.getLaunchIntent(this, "org.tasks")
            AgendaRowsStore.SETTINGS -> Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            null -> {
                val tasks = if (intent.getBooleanExtra(EXTRA_FALLBACK_TASKS, false)) {
                    WidgetRenderer.getLaunchIntent(this, "org.tasks")
                } else null
                tasks ?: run {
                    val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                    val global = getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
                    val widget = getSharedPreferences("com.leanbitlab.lwidget.PREFS_$widgetId", Context.MODE_PRIVATE)
                    WidgetRenderer.calendarIntent(this, FallbackPreferences(widget, global))
                }
            }
            else -> null
        }
    }

    private fun failureMessage(): Int =
        if (intent.getStringExtra(EXTRA_TARGET) == TARGET_CREATE_EVENT) R.string.quick_add_event_failed
        else R.string.agenda_open_failed

    companion object {
        const val TARGET_CREATE_EVENT = "create_event"
        const val EXTRA_TARGET = "agenda_open_target"
        const val EXTRA_ID = "agenda_open_id"
        const val EXTRA_FALLBACK_TASKS = "agenda_open_fallback_tasks"
    }
}
