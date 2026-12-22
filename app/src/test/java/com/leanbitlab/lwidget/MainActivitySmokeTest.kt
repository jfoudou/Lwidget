package com.leanbitlab.lwidget

import android.content.Context
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Safety net for MainActivity refactors: the settings screen must inflate and bind every
 * section without throwing, and the key controls must still exist afterwards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MainActivitySmokeTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
            .edit().clear().putBoolean("is_first_launch", false).commit()
    }

    @Test
    fun launchesAndBindsAllSections() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertTrue("activity should not have finished", !activity.isFinishing)
        activity.ensureAllTabsReady()
        listOf(
            R.id.row_update_interval,
            R.id.fab_update,
            R.id.nested_scroll_view,
            R.id.tv_changelog_version,
        ).forEach { id -> assertNotNull("missing view $id", activity.findViewById<View>(id)) }
    }

    @Test
    fun daysAheadControlsSaveIndependentValues() {
        val saved = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        saved.edit().putInt(AgendaOptions.LEGACY_DAYS, 2).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.ensureAllTabsReady()
        fun selector(id: Int) = activity.findViewById<View>(id)
            .findViewById<com.google.android.material.textfield.MaterialAutoCompleteTextView>(R.id.row_value)
        val events = selector(R.id.row_events_days_ahead)
        val tasks = selector(R.id.row_tasks_days_ahead)
        assertEquals(events.text.toString(), tasks.text.toString())

        events.onItemClickListener.onItemClick(null, null, 0, 0)
        assertEquals(0, saved.getInt(AgendaOptions.EVENT_DAYS, -1))
        assertEquals(2, AgendaOptions.daysIndex(saved, AgendaOptions.TASK_DAYS))
        assertEquals(activity.getString(R.string.agenda_days_plural, 14), tasks.text.toString())

        tasks.onItemClickListener.onItemClick(null, null, 5, 5)
        assertEquals(0, saved.getInt(AgendaOptions.EVENT_DAYS, -1))
        assertEquals(5, saved.getInt(AgendaOptions.TASK_DAYS, -1))
    }

    @Test
    fun dateControlRemainsLinkedToItsExistingPreference() {
        val saved = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        saved.edit().putBoolean("show_day_abbr_in_events", false).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.ensureAllTabsReady()
        val date = activity.findViewById<android.view.ViewGroup>(R.id.content_date)
        val dayRow = activity.findViewById<View>(R.id.row_events_day_abbr)
        assertEquals(date, dayRow.parent)
        val daySwitch = dayRow.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.row_switch)
        assertEquals(false, daySwitch.isChecked)
        daySwitch.isChecked = true
        assertEquals(true, saved.getBoolean("show_day_abbr_in_events", false))

    }

    @Test
    fun quickButtonsAndYesterdaySwitchesSavePreferences() {
        val saved = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.ensureAllTabsReady()
        fun enable(id: Int) {
            activity.findViewById<View>(id)
                .findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.row_switch).isChecked = true
        }
        enable(R.id.row_quick_buttons)
        enable(R.id.row_events_yesterday)
        enable(R.id.row_enlarge_today_agenda)
        assertTrue(saved.getBoolean("show_quick_buttons", false))
        assertTrue(saved.getBoolean("show_yesterday_events", false))
        assertTrue(saved.getBoolean("enlarge_today_agenda", false))
    }

    @Test
    fun quickAddIsReorderableAndTracksQuickButtonsToggle() {
        val saved = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        saved.edit().putString("widget_right_column_order", "show_battery,show_ram").commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.ensureAllTabsReady()
        val recycler = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.reorder_recycler)
        val adapter = recycler.adapter as ReorderAdapter
        val holder = adapter.onCreateViewHolder(recycler, 0)
        adapter.onBindViewHolder(holder, 0)
        assertEquals(activity.getString(R.string.quick_add_event), holder.name.text.toString())
        assertEquals(0.4f, holder.view.alpha)
        activity.findViewById<View>(R.id.row_quick_buttons)
            .findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.row_switch).isChecked = true
        adapter.onBindViewHolder(holder, 0)
        assertEquals(1f, holder.view.alpha)
        adapter.moveItem(0, 1)
        adapter.onBindViewHolder(holder, 1)
        assertEquals(activity.getString(R.string.quick_add_event), holder.name.text.toString())
    }

    @Test
    fun onlyTheSelectedTabIsInflatedBeforeTheMainThreadIsIdle() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()

        // Style is the default tab; the others are still ViewStubs until idle or needed.
        assertNotNull(activity.findViewById<View>(R.id.container_tab_style))
        assertTrue(activity.findViewById<View>(R.id.container_tab_system) == null)
        assertNotNull(activity.findViewById<View>(R.id.stub_tab_system))

        // Once the main thread goes idle the remaining tabs are inflated and bound.
        shadowOf(Looper.getMainLooper()).idle()
        listOf(
            R.id.container_tab_content,
            R.id.container_tab_layout,
            R.id.container_tab_system,
        ).forEach { id -> assertNotNull("tab $id should be ready once idle", activity.findViewById<View>(id)) }
    }

    @Test
    fun ensureAllTabsReadyInflatesAndBindsEveryTab() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        activity.ensureAllTabsReady()
        activity.ensureAllTabsReady() // idempotent

        listOf(
            R.id.container_tab_style,
            R.id.container_tab_content,
            R.id.container_tab_layout,
            R.id.container_tab_system,
        ).forEach { id -> assertNotNull("missing tab $id", activity.findViewById<View>(id)) }
        // Only the selected tab is visible.
        assertTrue(activity.findViewById<View>(R.id.container_tab_style).visibility == View.VISIBLE)
        assertTrue(activity.findViewById<View>(R.id.container_tab_content).visibility == View.GONE)
        assertTrue(activity.findViewById<View>(R.id.container_tab_system).visibility == View.GONE)
    }

    @Test
    fun launchesWithEachSavedTab() {
        for (tab in 0..3) {
            context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
                .edit().putInt("selected_settings_tab", tab).commit()
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            assertTrue("tab $tab should launch", !activity.isFinishing)
            activity.ensureAllTabsReady()
            val ids = intArrayOf(R.id.container_tab_style, R.id.container_tab_content, R.id.container_tab_layout, R.id.container_tab_system)
            ids.forEachIndexed { i, id ->
                val expected = if (i == tab) View.VISIBLE else View.GONE
                assertTrue("tab $tab: container $i visibility", activity.findViewById<View>(id).visibility == expected)
            }
        }
    }

    @Test
    fun firstLaunchRedirectsToSetup() {
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
            .edit().putBoolean("is_first_launch", true).commit()

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertTrue(activity.isFinishing)
    }

    @Test
    fun survivesRecreate() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.recreate()

        assertTrue(!controller.get().isFinishing)
    }

    @Test
    @Config(sdk = [33], qualifiers = "w900dp-h600dp")
    fun launchesOnWideScreen() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertTrue(!activity.isFinishing)
        assertNotNull(activity.findViewById<View>(R.id.nested_scroll_view))
    }
}
