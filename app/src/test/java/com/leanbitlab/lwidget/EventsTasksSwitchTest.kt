package com.leanbitlab.lwidget

import android.Manifest
import android.content.Context
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.ViewFlipper
import androidx.test.core.app.ApplicationProvider
import com.leanbitlab.lwidget.render.WidgetRenderer
import com.leanbitlab.lwidget.tasks.TasksFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class EventsTasksSwitchTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val widgetId = 7

    private class AgendaProvider(private val calendar: Boolean) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ): Cursor {
            val due = LocalDate.now().plusDays(5).atTime(12, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            return MatrixCursor(projection!!).apply {
                if (!calendar) addRow(arrayOf("Future task", 0, 0, due, 21L))
                else if (uri.pathSegments.firstOrNull() == "calendars") {
                    addRow(arrayOf(1L, "local", "account", "Calendar", 1))
                } else {
                    addRow(arrayOf(1L, "Future event", due, due + 3600000, 1L, 0))
                }
            }
        }
    }

    private class StyledTaskProvider : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            fun due(days: Long) = LocalDate.now().plusDays(days).atTime(12, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            return MatrixCursor(projection!!).apply {
                addRow(arrayOf("Overdue", 1, 0, due(-1), 31L))
                addRow(arrayOf("Overdue again", 0, 0, due(-1), 32L))
                addRow(arrayOf("Upcoming", 0, 0, due(1), 33L))
                addRow(arrayOf("Undated", 0, 0, 0L, 34L))
            }
        }
    }

    private class MultiDayProvider(private val first: LocalDate) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(projection!!).apply {
                if (uri.pathSegments.firstOrNull() == "calendars") {
                    addRow(arrayOf(1L, "local", "account", "Calendar", 1))
                } else {
                    fun millis(day: Int, hour: Int) = first.plusDays(day.toLong()).atTime(hour, 0)
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    addRow(arrayOf(1L, "Trip A", millis(0, 12), millis(3, 19), 1L, 0))
                    addRow(arrayOf(2L, "Trip B", millis(0, 13), millis(3, 16), 1L, 0))
                    for (day in 0..3) {
                        for (hour in listOf(10, 14, 18, 20)) {
                            addRow(arrayOf((100 + day * 24 + hour).toLong(), "D$day-$hour",
                                millis(day, hour), millis(day, hour) + 3600000, 1L, 0))
                        }
                    }
                }
            }
    }

    private class YesterdayProvider : ContentProvider() {
        var queryStart: Long = -1
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(projection!!).apply {
                if (uri.pathSegments.firstOrNull() == "calendars") {
                    addRow(arrayOf(1L, "local", "account", "Calendar", 1))
                } else {
                    queryStart = uri.pathSegments[2].toLong()
                    val yesterday = LocalDate.now().minusDays(1)
                    val timedStart = yesterday.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val allDayStart = yesterday.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                    addRow(arrayOf(1L, "Timed", timedStart, timedStart + 3600000, 1L, 0))
                    addRow(arrayOf(2L, "All day", allDayStart, allDayStart + 86400000, 1L, 1))
                }
            }
    }

    private class TodayProvider(private val calendar: Boolean) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(projection!!).apply {
                if (calendar && uri.pathSegments.firstOrNull() == "calendars") {
                    addRow(arrayOf(1L, "local", "account", "Calendar", 1))
                } else {
                    for (offset in 0L..1L) {
                        val date = LocalDate.now().plusDays(offset)
                        if (calendar) {
                            val start = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                            addRow(arrayOf(10L + offset, "Event $offset", start, start + 86400000, 1L, 1))
                        } else {
                            val due = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            addRow(arrayOf("Task $offset", 0, 0, due, 20L + offset))
                        }
                    }
                }
            }
    }

    @Test
    fun todaySizePersistsForSeparateAndCombinedAgendasInEveryGroupingMode() {
        ShadowContentResolver.registerProviderInternal("com.android.calendar", TodayProvider(true))
        ShadowContentResolver.registerProviderInternal("org.tasks", TodayProvider(false))
        setPrefs(showEvents = true, showTasks = true)
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        prefs.edit().putFloat("size_events", 10f).putFloat("size_tasks", 15f).commit()
        val service = org.robolectric.Robolectric.buildService(AgendaWidgetService::class.java).create().get()
        for (combined in listOf(false, true)) {
            for ((group, noRepeat) in listOf(false to false, true to false, false to true)) {
                for (enlarge in listOf(false, true)) {
                    prefs.edit().putBoolean("combine_events_tasks", combined)
                        .putBoolean("agenda_group_by_date", group)
                        .putBoolean("agenda_no_repeat_date", noRepeat)
                        .putBoolean("enlarge_today_agenda", enlarge).commit()
                    render()
                    fun check(kind: String, title: String, expectedSp: Float) {
                        val rows = AgendaRowsStore.load(context, widgetId, kind)
                        val index = rows.indexOfFirst { it.text.contains(title) }
                        assertTrue(index >= 0)
                        val factory = service.onGetViewFactory(android.content.Intent().apply {
                            putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                            putExtra(AgendaWidgetService.EXTRA_KIND, kind)
                        })
                        factory.onDataSetChanged()
                        val row = factory.getViewAt(index)!!.apply(context, FrameLayout(context))
                        val text = row.findViewById<android.widget.TextView>(R.id.text_agenda_row)
                        assertEquals(expectedSp * context.resources.displayMetrics.scaledDensity, text.textSize, 0.02f)
                        if (noRepeat) {
                            assertEquals(text.textSize,
                                row.findViewById<android.widget.TextView>(R.id.text_agenda_prefix_second).textSize, 0.02f)
                        }
                    }
                    val events = if (combined) AgendaRowsStore.COMBINED else AgendaRowsStore.EVENTS
                    val tasks = if (combined) AgendaRowsStore.COMBINED else AgendaRowsStore.TASKS
                    check(events, "Event 0", if (enlarge) 12f else 10f)
                    check(events, "Event 1", 10f)
                    check(tasks, "Task 0", if (enlarge) 18f else if (combined) 10f else 15f)
                    check(tasks, "Task 1", if (combined && !enlarge) 10f else 15f)
                    if (group) {
                        val heading = AgendaRowsStore.load(context, widgetId, events).first { it.targetType == null }
                        assertEquals(1f, heading.sizeScale, 0.001f)
                    }
                }
            }
        }
    }

    @Test
    fun yesterdayEventsExpandQueryAndAppearInMultidayMode() {
        val provider = YesterdayProvider()
        ShadowContentResolver.registerProviderInternal("com.android.calendar", provider)
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        assertTrue(com.leanbitlab.lwidget.calendar.CalendarFetcher.fetchCalendarEvents(context, prefs).isEmpty())
        prefs.edit().putBoolean("show_yesterday_events", true).putBoolean("show_multiday_events", true).commit()
        val events = com.leanbitlab.lwidget.calendar.CalendarFetcher.fetchCalendarEvents(context, prefs)
        assertEquals(setOf("Timed", "All day"), events.map { it.title }.toSet())
        assertTrue(events.all { it.displayDate == LocalDate.now().minusDays(1) })
        val yesterday = LocalDate.now().minusDays(1)
        assertEquals(minOf(yesterday.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            yesterday.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()), provider.queryStart)
    }

    @Before
    fun setUp() {
        shadowOf(context as android.app.Application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            TasksFetcher.PERMISSION_READ_TASKS_ORG
        )
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$widgetId", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun setPrefs(showEvents: Boolean, showTasks: Boolean, page: Int = 0) {
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE).edit()
            .putBoolean("show_events", showEvents)
            .putBoolean("show_tasks", showTasks)
            .putInt("events_page", page)
            .commit()
    }

    private fun render(mode: UpdateMode = UpdateMode.FULL): View {
        val views = WidgetRenderer.buildRemoteViews(context, widgetId, mode)
        return views.apply(context, FrameLayout(context))
    }

    @Test
    fun selectionShowsOnePageAtATime() {
        assertEquals(true to false, WidgetRenderer.eventsTasksSelection(true, true, 0))
        assertEquals(false to true, WidgetRenderer.eventsTasksSelection(true, true, 1))
        assertEquals(true to false, WidgetRenderer.eventsTasksSelection(true, false, 1))
        assertEquals(false to true, WidgetRenderer.eventsTasksSelection(false, true, 0))
        assertEquals(false to false, WidgetRenderer.eventsTasksSelection(false, false, 0))
    }

    @Test
    fun quickButtonsDoNotReduceAgendaWidth() {
        ShadowContentResolver.registerProviderInternal("com.android.calendar", AgendaProvider(true))
        ShadowContentResolver.registerProviderInternal("org.tasks", AgendaProvider(false))
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        for ((page, combined, listId) in listOf(
            Triple(0, false, R.id.list_agenda_events),
            Triple(1, false, R.id.list_agenda_tasks),
            Triple(0, true, R.id.list_agenda_combined)
        )) {
            setPrefs(showEvents = true, showTasks = true, page = page)
            prefs.edit().putBoolean("combine_events_tasks", combined).commit()
            fun agendaWidth(quickButtons: Boolean): Int {
                prefs.edit().putBoolean("show_quick_buttons", quickButtons).commit()
                val root = render()
                val spec = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
                root.measure(spec, spec)
                root.layout(0, 0, 800, 800)
                assertEquals(0, root.findViewById<View>(R.id.events_container).paddingRight)
                return root.findViewById<View>(listId).width
            }
            val withoutButtons = agendaWidth(false)
            assertTrue(withoutButtons > 0)
            assertEquals(withoutButtons, agendaWidth(true))
        }
    }

    @Test
    fun itemTargetsSurviveSeparateAndCombinedGroupingAndRefresh() {
        ShadowContentResolver.registerProviderInternal("com.android.calendar", AgendaProvider(true))
        ShadowContentResolver.registerProviderInternal("org.tasks", AgendaProvider(false))
        setPrefs(showEvents = true, showTasks = true)
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        for (combined in listOf(false, true)) {
            prefs.edit().putBoolean("combine_events_tasks", combined)
                .putBoolean("agenda_group_by_date", true).commit()
            repeat(2) {
                render()
                val events = AgendaRowsStore.load(context, widgetId,
                    if (combined) AgendaRowsStore.COMBINED else AgendaRowsStore.EVENTS)
                val tasks = AgendaRowsStore.load(context, widgetId,
                    if (combined) AgendaRowsStore.COMBINED else AgendaRowsStore.TASKS)
                assertEquals(1L, events.single { it.text.contains("Future event") }.targetId)
                assertEquals(AgendaRowsStore.EVENT, events.single { it.text.contains("Future event") }.targetType)
                assertEquals(21L, tasks.single { it.text.contains("Future task") }.targetId)
                assertEquals(AgendaRowsStore.TASK, tasks.single { it.text.contains("Future task") }.targetType)
                assertTrue(events.any { it.bold && it.targetType == null })
            }
        }
    }

    private fun flipper(root: View) = root.findViewById<ViewFlipper>(R.id.events_flipper)

    /** 0 = events page showing, 1 = tasks page showing (full renders pick the page by visibility). */
    private fun shownPage(root: View): Int {
        val events = root.findViewById<View>(R.id.events_page).visibility == View.VISIBLE
        val tasks = root.findViewById<View>(R.id.tasks_page).visibility == View.VISIBLE
        assertTrue("exactly one page must show", events != tasks)
        return if (events) 0 else 1
    }

    @Test
    fun switchShowsWhenBothAreOnAndFlipperFollowsTheSavedPage() {
        setPrefs(showEvents = true, showTasks = true, page = 0)
        val onEvents = render()
        assertEquals(View.VISIBLE, onEvents.findViewById<View>(R.id.button_events_switch).visibility)
        assertTrue(onEvents.findViewById<View>(R.id.button_events_switch).hasOnClickListeners())
        assertEquals(0, shownPage(onEvents))

        setPrefs(showEvents = true, showTasks = true, page = 1)
        val onTasks = render()
        assertEquals(View.VISIBLE, onTasks.findViewById<View>(R.id.button_events_switch).visibility)
        assertEquals(1, shownPage(onTasks))
    }

    @Test
    fun switchIsHiddenAndTheRightPageShowsWhenOnlyOneIsOn() {
        setPrefs(showEvents = true, showTasks = false, page = 1)
        val eventsOnly = render()
        assertEquals(View.GONE, eventsOnly.findViewById<View>(R.id.button_events_switch).visibility)
        assertEquals(0, shownPage(eventsOnly))

        setPrefs(showEvents = false, showTasks = true, page = 0)
        val tasksOnly = render()
        assertEquals(View.GONE, tasksOnly.findViewById<View>(R.id.button_events_switch).visibility)
        assertEquals(1, shownPage(tasksOnly))
    }

    @Test
    fun eachPageHasItsOwnLines() {
        val root = render()
        val events = root.findViewById<View>(R.id.events_page)
        val tasks = root.findViewById<View>(R.id.tasks_page)
        assertTrue(events.findViewById<View>(R.id.text_event_1) != null)
        assertTrue(events.findViewById<View>(R.id.text_task_1) == null)
        assertTrue(tasks.findViewById<View>(R.id.text_task_1) != null)
        assertTrue(tasks.findViewById<View>(R.id.text_event_1) == null)
        // The switch is pinned to the widget bottom, outside both pages.
        assertTrue(events.findViewById<View>(R.id.button_events_switch) == null)
        assertTrue(tasks.findViewById<View>(R.id.button_events_switch) == null)
        assertTrue(root.findViewById<View>(R.id.button_events_switch) != null)
    }

    @Test
    fun eventsPageUpdateOnlyFlipsThePage() {
        setPrefs(showEvents = true, showTasks = true, page = 1)
        val block = render(UpdateMode.EVENTS_PAGE)
        assertEquals(1, flipper(block).displayedChild)
        assertTrue(block.findViewById<View>(R.id.events_container).hasOnClickListeners())
    }

    @Test
    fun fullRenderNeverUsesSetDisplayedChild() {
        // The launcher re-applies all cached actions on every partial update, and ViewFlipper replays its
        // page animation on each setDisplayedChild, even for the same page (seen on a device every tick).
        // A fresh flipper starts at child 0, so if setDisplayedChild were used for the tasks page it would read 1.
        setPrefs(showEvents = true, showTasks = true, page = 1)
        val root = render()
        assertEquals(1, shownPage(root))
        assertEquals(0, flipper(root).displayedChild)
    }

    @Test
    fun combinedAgendaUsesIndependentEventAndTaskRanges() {
        ShadowContentResolver.registerProviderInternal("com.android.calendar", AgendaProvider(true))
        ShadowContentResolver.registerProviderInternal("org.tasks", AgendaProvider(false))
        setPrefs(showEvents = true, showTasks = true)
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("combine_events_tasks", true)
            .putInt(AgendaOptions.EVENT_DAYS, 1).putInt(AgendaOptions.TASK_DAYS, 0).commit()

        WidgetRenderer.buildRemoteViews(context, widgetId)
        var rows = AgendaRowsStore.load(context, widgetId, AgendaRowsStore.COMBINED)
        assertTrue(rows.any { it.text.contains("Future event") })
        assertTrue(rows.none { it.text.contains("Future task") })

        prefs.edit().putInt(AgendaOptions.EVENT_DAYS, 0).putInt(AgendaOptions.TASK_DAYS, 1).commit()
        WidgetRenderer.buildRemoteViews(context, widgetId)
        rows = AgendaRowsStore.load(context, widgetId, AgendaRowsStore.COMBINED)
        assertTrue(rows.none { it.text.contains("Future event") })
        assertTrue(rows.any { it.text.contains("Future task") })

        prefs.edit().putInt(AgendaOptions.EVENT_DAYS, 1)
            .putBoolean("agenda_no_repeat_date", true).commit()
        WidgetRenderer.buildRemoteViews(context, widgetId)
        rows = AgendaRowsStore.load(context, widgetId, AgendaRowsStore.COMBINED)
        val event = rows.first { it.text.contains("Future event") }
        val task = rows.first { it.text.contains("Future task") }
        val eventParts = event.text.split('\t', limit = 3)
        val taskParts = task.text.split('\t', limit = 3)
        assertEquals("•", eventParts[0])
        assertEquals(eventParts[1], taskParts[0])
        assertEquals("•", taskParts[1])
        assertTrue(eventParts[2].startsWith("12:00"))
        assertTrue(taskParts[2].startsWith("12:00"))
    }

    @Test
    fun agendaPartialUpdatesKeepFallbackTextHiddenAndRefreshLists() {
        ShadowContentResolver.registerProviderInternal("com.android.calendar", AgendaProvider(true))
        ShadowContentResolver.registerProviderInternal("org.tasks", AgendaProvider(false))
        val manager = mock<android.appwidget.AppWidgetManager>()
        for (combined in listOf(false, true)) {
            setPrefs(showEvents = true, showTasks = true)
            context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
                .edit().putBoolean("combine_events_tasks", combined)
                .putInt(AgendaOptions.EVENT_DAYS, 1).putInt(AgendaOptions.TASK_DAYS, 1).commit()
            val root = render()
            for (mode in listOf(UpdateMode.CALENDAR_ONLY, UpdateMode.TASKS_ONLY, UpdateMode.TICK)) {
                WidgetRenderer.buildRemoteViews(context, widgetId, mode).reapply(context, root)
                for (id in listOf(R.id.text_event_1, R.id.text_task_1, R.id.text_agenda_combined)) {
                    assertEquals("$mode combined=$combined", View.GONE, root.findViewById<View>(id).visibility)
                }
            }
        }
        WidgetRenderer.updateAppWidget(context, manager, widgetId, UpdateMode.CALENDAR_ONLY)
        WidgetRenderer.updateAppWidget(context, manager, widgetId, UpdateMode.TASKS_ONLY)
        verify(manager).notifyAppWidgetViewDataChanged(widgetId, R.id.list_agenda_events)
        verify(manager).notifyAppWidgetViewDataChanged(widgetId, R.id.list_agenda_tasks)
        verify(manager, org.mockito.kotlin.times(2)).notifyAppWidgetViewDataChanged(widgetId, R.id.list_agenda_combined)
    }

    @Test
    fun boldAndOverdueRedApplyToTasksInBothAgendaModes() {
        ShadowContentResolver.registerProviderInternal("com.android.calendar", AgendaProvider(true))
        ShadowContentResolver.registerProviderInternal("org.tasks", StyledTaskProvider())
        setPrefs(showEvents = true, showTasks = true)
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("bold_tasks", true).putBoolean("overdue_tasks_red", true)
            .putBoolean("show_completed_tasks", true).putBoolean("agenda_no_repeat_date", true).commit()
        val red = context.getColor(R.color.widget_overdue_task)
        for (combined in listOf(false, true)) {
            prefs.edit().putBoolean("combine_events_tasks", combined).commit()
            WidgetRenderer.buildRemoteViews(context, widgetId)
            val rows = AgendaRowsStore.load(context, widgetId, if (combined) AgendaRowsStore.COMBINED else AgendaRowsStore.TASKS)
            val overdue = rows.first { it.text.contains("Overdue") }
            val overdueAgain = rows.first { it.text.contains("Overdue again") }
            val upcoming = rows.first { it.text.contains("Upcoming") }
            val undated = rows.first { it.text.contains("Undated") }
            assertEquals(red, overdue.color)
            assertEquals(red, overdueAgain.color)
            assertTrue(upcoming.color != red)
            assertTrue(undated.color != red)
            for (row in listOf(overdue, overdueAgain, upcoming, undated)) {
                assertTrue(row.boldStart >= 0)
                assertEquals(row.text.length, row.boldEnd)
                assertTrue(row.text.substring(row.boldStart) in listOf("Overdue", "Overdue again", "Upcoming", "Undated"))
            }
            assertEquals(overdue.text.indexOf("Overdue"), overdue.strikeStart)
            if (combined) {
                val event = rows.first { it.text.contains("Future event") }
                assertEquals(-1, event.boldStart)
                assertTrue(!event.bold)
            }
        }
        prefs.edit().putBoolean("bold_tasks", false).putBoolean("overdue_tasks_red", false).commit()
        WidgetRenderer.buildRemoteViews(context, widgetId)
        val rows = AgendaRowsStore.load(context, widgetId, AgendaRowsStore.COMBINED)
        val overdue = rows.first { it.text.contains("Overdue") }
        assertTrue(overdue.color != red)
        assertEquals(-1, overdue.boldStart)
    }

    @Test
    fun overlappingMultidayEventsUseEachDaysApplicableTimeInBothModes() {
        val first = LocalDate.now().plusDays(1)
        ShadowContentResolver.registerProviderInternal("com.android.calendar", MultiDayProvider(first))
        ShadowContentResolver.registerProviderInternal("org.tasks", AgendaProvider(false))
        setPrefs(showEvents = true, showTasks = true)
        val prefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("show_multiday_events", true)
            .putInt(AgendaOptions.EVENT_DAYS, 1).putInt(AgendaOptions.TASK_DAYS, 0).commit()
        val expected = listOf(
            listOf("D0-10", "Trip A", "Trip B", "D0-14", "D0-18", "D0-20"),
            listOf("Trip A", "Trip B", "D1-10", "D1-14", "D1-18", "D1-20"),
            listOf("Trip A", "Trip B", "D2-10", "D2-14", "D2-18", "D2-20"),
            listOf("D3-10", "D3-14", "Trip B", "D3-18", "Trip A", "D3-20")
        )
        val events = com.leanbitlab.lwidget.calendar.CalendarFetcher.fetchCalendarEvents(context, prefs)
        for (day in 0..3) {
            assertEquals(expected[day], events.filter { it.displayDate == first.plusDays(day.toLong()) }.map { it.title })
        }
        val eventTitles = expected.flatten()
        for (combined in listOf(false, true)) {
            prefs.edit().putBoolean("combine_events_tasks", combined).commit()
            WidgetRenderer.buildRemoteViews(context, widgetId)
            val rows = AgendaRowsStore.load(context, widgetId, if (combined) AgendaRowsStore.COMBINED else AgendaRowsStore.EVENTS)
            val actual = rows.mapNotNull { row -> eventTitles.firstOrNull { row.text.endsWith(it) } }
            assertEquals(eventTitles, actual)
        }
    }
}
