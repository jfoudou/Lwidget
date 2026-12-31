package com.leanbitlab.lwidget

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.switchmaterial.SwitchMaterial
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsExpansionTest {

    private val prefs get() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        prefs.edit().clear().putBoolean("is_first_launch", false).commit()
    }

    private var controller: ActivityController<MainActivity>? = null

    // Release the activity: the suite runs close to the default test heap
    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
    }

    private fun launch(): MainActivity {
        val built = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller = built
        return built.get().also { it.ensureAllTabsReady() }
    }

    private fun MainActivity.visibility(id: Int) = findViewById<View>(id).visibility

    private fun MainActivity.click(id: Int) = findViewById<View>(id).performClick()

    @Test
    fun onlyOneSectionPerTabStaysExpanded() {
        val activity = launch()
        activity.click(R.id.header_advanced)
        activity.click(R.id.header_events)
        activity.click(R.id.header_tasks)

        assertEquals(View.GONE, activity.visibility(R.id.content_events))
        assertEquals(View.VISIBLE, activity.visibility(R.id.content_tasks))
        // Another tab keeps its own expanded section
        assertEquals(View.VISIBLE, activity.visibility(R.id.content_advanced))

        // The changelog sits inside About, so opening it must leave About open
        activity.click(R.id.header_about)
        activity.click(R.id.header_changelog)
        assertEquals(View.VISIBLE, activity.visibility(R.id.content_about))
        assertEquals(View.VISIBLE, activity.visibility(R.id.content_changelog))
    }

    @Test
    fun severalSavedSectionsRestoreAsOneAndSubSettingsIgnoreTheParentSwitch() {
        prefs.edit().putBoolean("section_language_expanded", true)
            .putBoolean("section_advanced_expanded", true).commit()
        val activity = launch()

        assertEquals(View.VISIBLE, activity.visibility(R.id.content_language))
        assertEquals(View.GONE, activity.visibility(R.id.content_advanced))
        // Events, tasks, weather and steps are all off by default
        for (id in listOf(
            R.id.row_events_size, R.id.row_events_calendar_app, R.id.row_tasks_size,
            R.id.row_tasks_overdue_red, R.id.row_tasks_show_completed,
            R.id.row_weather_size, R.id.row_steps_bold
        )) {
            assertEquals(View.VISIBLE, activity.visibility(id))
        }

        // "Show completed tasks" stores the inverse, so the widget logic is unchanged
        val showCompleted = activity.findViewById<View>(R.id.row_tasks_show_completed)
            .findViewById<SwitchMaterial>(R.id.row_switch)
        assertFalse(showCompleted.isChecked)
        showCompleted.isChecked = true
        assertFalse(prefs.getBoolean("hide_completed_tasks", true))
        showCompleted.isChecked = false
        assertTrue(prefs.getBoolean("hide_completed_tasks", false))
    }
}
