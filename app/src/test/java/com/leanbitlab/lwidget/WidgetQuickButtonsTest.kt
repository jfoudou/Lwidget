package com.leanbitlab.lwidget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.leanbitlab.lwidget.render.WidgetRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WidgetQuickButtonsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val widgetId = 9

    @Before
    fun setUp() {
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$widgetId", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun quickButtonsFollowWidgetPreferenceForEveryFont() {
        val global = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        val widget = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$widgetId", Context.MODE_PRIVATE)
        for (font in 0..10) {
            global.edit().putInt("font_style", font).putBoolean("show_quick_buttons", false).commit()
            widget.edit().remove("show_quick_buttons").commit()
            var root = WidgetRenderer.buildRemoteViews(context, widgetId).apply(context, FrameLayout(context))
            assertEquals(View.GONE, root.findViewById<View>(R.id.button_quick_add).visibility)
            assertEquals(View.GONE, root.findViewById<View>(R.id.button_quick_menu).visibility)
            widget.edit().putBoolean("show_quick_buttons", true).commit()
            root = WidgetRenderer.buildRemoteViews(context, widgetId).apply(context, FrameLayout(context))
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.button_quick_add).visibility)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.button_quick_menu).visibility)
        }
    }

    @Test
    fun addEventUsesCalendarInsertIntent() {
        val activity = Robolectric.buildActivity(AgendaOpenActivity::class.java,
            Intent(context, AgendaOpenActivity::class.java)
                .putExtra(AgendaOpenActivity.EXTRA_TARGET, AgendaOpenActivity.TARGET_CREATE_EVENT)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)).get()
        val target = activity.targetIntent()!!
        assertEquals(Intent.ACTION_INSERT, target.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, target.data)
    }

    @Test
    fun quickButtonsLaunchCreateAndWidgetSettings() {
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE).edit()
            .putBoolean("show_quick_buttons", true).commit()
        val root = WidgetRenderer.buildRemoteViews(context, widgetId).apply(context, FrameLayout(context))
        val app = shadowOf(context as android.app.Application)
        root.findViewById<View>(R.id.button_quick_add).performClick()
        val create = app.nextStartedActivity
        assertEquals(AgendaOpenActivity::class.java.name, create.component!!.className)
        assertEquals(AgendaOpenActivity.TARGET_CREATE_EVENT, create.getStringExtra(AgendaOpenActivity.EXTRA_TARGET))
        root.findViewById<View>(R.id.button_quick_menu).performClick()
        val settings = app.nextStartedActivity
        assertEquals(MainActivity::class.java.name, settings.component!!.className)
        assertEquals(widgetId, settings.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test
    fun quickAddFollowsRightColumnOrderWithoutOverlappingOtherItems() {
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("show_quick_buttons", true).putBoolean("show_battery", true)
            .putBoolean("show_ram", true).putString("widget_right_column_order",
                "show_battery,show_quick_buttons,show_ram").commit()
        fun position(order: String): List<Int> {
            prefs.edit().putString("widget_right_column_order", order).commit()
            val root = WidgetRenderer.buildRemoteViews(context, widgetId).apply(context, FrameLayout(context))
            val spec = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
            root.measure(spec, spec)
            root.layout(0, 0, 800, 800)
            fun top(id: Int): Int {
                var view = root.findViewById<View>(id)
                var y = if (id == R.id.text_ram) view.paddingTop else 0
                while (view !== root) {
                    y += view.top
                    view = view.parent as View
                }
                return y
            }
            return listOf(top(R.id.text_battery), top(R.id.button_quick_add), top(R.id.text_ram))
        }
        val middle = position("show_battery,show_quick_buttons,show_ram")
        assertTrue("Unexpected order: $middle", middle[0] < middle[1] && middle[1] < middle[2])
        assertTrue("Button overlaps RAM: $middle", middle[1] + (40 * context.resources.displayMetrics.density).toInt() <= middle[2])
        val first = position("show_quick_buttons,show_battery,show_ram")
        assertTrue(first[0] > first[1])
        val migrated = position("show_battery,show_ram")
        assertTrue(migrated[1] < migrated[0])
    }

    @Test
    fun temperatureAlignsWithBattery() {
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE).edit()
            .putBoolean("show_battery", true).putBoolean("show_temp", true).commit()
        val root = WidgetRenderer.buildRemoteViews(context, widgetId).apply(context, FrameLayout(context))
        val spec = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        root.measure(spec, spec)
        root.layout(0, 0, 800, 800)
        fun baseline(id: Int): Int {
            val text = root.findViewById<TextView>(id)
            var y = text.baseline
            var view: View = text
            while (view !== root) {
                y += view.top
                view = view.parent as View
            }
            return y
        }
        assertEquals(baseline(R.id.text_battery), baseline(R.id.text_temp))
    }
}
