package com.leanbitlab.lwidget.render

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import com.leanbitlab.lwidget.AwidgetProvider
import com.leanbitlab.lwidget.AgendaRowsStore
import com.leanbitlab.lwidget.AgendaPreviewText
import com.leanbitlab.lwidget.AgendaTarget
import com.leanbitlab.lwidget.AgendaOpenActivity
import com.leanbitlab.lwidget.AgendaOptions
import com.leanbitlab.lwidget.AgendaWidgetService
import com.leanbitlab.lwidget.ColorResolver
import com.leanbitlab.lwidget.FallbackPreferences
import com.leanbitlab.lwidget.MainActivity
import com.leanbitlab.lwidget.R
import com.leanbitlab.lwidget.UpdateMode
import com.leanbitlab.lwidget.rightColumnOrder
import com.leanbitlab.lwidget.calendar.CalendarFetcher
import com.leanbitlab.lwidget.stats.SystemStatsFetcher
import com.leanbitlab.lwidget.tasks.TasksFetcher
import com.leanbitlab.lwidget.weather.BreezyWeatherFetcher
import java.util.concurrent.ConcurrentHashMap

object WidgetRenderer {

    private const val TAG = "WidgetRenderer"

    /** Bolt height relative to the battery text size (roughly the digit cap height). */
    private const val CHARGING_ICON_SCALE = 0.68f

    private data class CacheEntry(val intent: Intent?, val timestamp: Long)
    private val intentCache = ConcurrentHashMap<String, CacheEntry>()
    private const val CACHE_TTL_MS = 60000L // 60 seconds TTL

    fun getLaunchIntent(context: Context, packageName: String): Intent? {
        val cached = intentCache[packageName]
        val now = SystemClock.elapsedRealtime()
        if (cached != null && (now - cached.timestamp < CACHE_TTL_MS)) {
            return cached.intent?.let { Intent(it) }
        }

        val pm = context.packageManager
        val intent = pm.getLaunchIntentForPackage(packageName)
        intentCache[packageName] = CacheEntry(intent?.let { Intent(it) }, now)
        return intent
    }

    fun getBestIntent(context: Context, packages: List<String>, fallback: Intent): Intent {
        val cacheKey = packages.joinToString(",") + "|" + fallback.action
        val cached = intentCache[cacheKey]
        val now = SystemClock.elapsedRealtime()
        if (cached != null && (now - cached.timestamp < CACHE_TTL_MS)) {
            return cached.intent?.let { Intent(it) } ?: fallback
        }

        for (pkg in packages) {
            val intent = getLaunchIntent(context, pkg)
            if (intent != null) {
                intentCache[cacheKey] = CacheEntry(Intent(intent), now)
                return intent
            }
        }
        intentCache[cacheKey] = CacheEntry(Intent(fallback), now)
        return fallback
    }

    /** Fills the agenda block and wires its tap action. */
    private fun applyEventsBlock(
        context: Context, views: RemoteViews, appWidgetId: Int,
        showEvents: Boolean, showTasks: Boolean,
        sizeEvents: Float, sizeTasks: Float, preview: Boolean,
        primaryColor: WidgetColor, secondaryColor: WidgetColor, prefs: SharedPreferences
    ) {
        views.setViewVisibility(R.id.events_container, if (showEvents || showTasks) View.VISIBLE else View.GONE)
        if (showEvents) CalendarFetcher.loadCalendarEvents(
            context, views, sizeEvents, primaryColor, secondaryColor, prefs, appWidgetId, preview
        )
        if (showTasks) TasksFetcher.loadTasks(context, views, sizeTasks, primaryColor, secondaryColor, prefs, appWidgetId)
        // Tasks enabled means the shared agenda is used, including when Events are disabled.
        val unifiedAgenda = showTasks
        if (unifiedAgenda) bindCombinedAgenda(
            context, views, appWidgetId, if (showEvents) sizeEvents else sizeTasks,
            primaryColor, secondaryColor, prefs, showEvents, showTasks, preview
        )
        showEventsPage(views, showEvents, unifiedAgenda)
        views.setViewVisibility(R.id.button_events_switch, View.GONE)
        applyEventsTap(context, views, prefs, !showEvents && showTasks, appWidgetId)
    }

    /** Picks the visible page by visibility so unrelated partial updates cannot replay a page animation. */
    private fun showEventsPage(views: RemoteViews, eventsShowing: Boolean, combined: Boolean = false) {
        views.setViewVisibility(R.id.events_page, if (!combined && eventsShowing) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.tasks_page, if (!combined && !eventsShowing) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.events_combined_page, if (combined) View.VISIBLE else View.GONE)
    }

    private fun bindCombinedAgenda(
        context: Context,
        views: RemoteViews,
        appWidgetId: Int,
        textSizeSp: Float,
        primaryColor: WidgetColor,
        secondaryColor: WidgetColor,
        prefs: SharedPreferences,
        showEvents: Boolean,
        showTasks: Boolean,
        preview: Boolean = false
    ) {
        val daysAhead = AgendaOptions.daysAhead(prefs, AgendaOptions.TASK_DAYS)
        val showOverdue = prefs.getBoolean("show_overdue_tasks", true)
        val events = if (showEvents) {
            try {
                CalendarFetcher.fetchCalendarEvents(context, prefs)
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Failed to fetch events for the combined agenda", e)
                emptyList()
            }
        } else emptyList()
        val tasks = if (showTasks) TasksFetcher.fetchActiveTasks(
            context, Int.MAX_VALUE, daysAhead, showOverdue,
            !TasksFetcher.hideCompleted(prefs),
            prefs.getBoolean("show_undated_tasks", true)
        ).orEmpty() else emptyList()
        val today = java.time.LocalDate.now()
        val enlargeToday = prefs.getBoolean("enlarge_today_agenda", false)
        val showDayAbbr = prefs.getBoolean("show_day_abbr_in_events", true)
        val timeFormatIdx = prefs.getInt("time_format_idx", 0)
        val is24Hour = timeFormatIdx == 1 || (timeFormatIdx == 0 && android.text.format.DateFormat.is24HourFormat(context))
        val overdueTasks = tasks.filter {
            it.dueMillis > 0 && java.time.Instant.ofEpochMilli(it.dueMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate().isBefore(today)
        }
        val hasOverdueSection = showOverdue && overdueTasks.isNotEmpty()
        val isCollapsed = prefs.getBoolean("overdue_tasks_collapsed", false)

        views.setTextViewTextSize(R.id.text_agenda_combined, android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        (if (preview) primaryColor else secondaryColor).applyTextColor(views, R.id.text_agenda_combined)
        views.setViewVisibility(R.id.text_agenda_overdue_toggle, if (hasOverdueSection) View.VISIBLE else View.GONE)
        if (hasOverdueSection) {
            TasksFetcher.bindOverdueHeading(
                context, views, R.id.text_agenda_overdue_toggle, isCollapsed, textSizeSp, primaryColor
            )
            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val toggleIntent = Intent(context, AwidgetProvider::class.java).apply {
                    action = AwidgetProvider.ACTION_TOGGLE_OVERDUE_TASKS
                    data = android.net.Uri.parse("lwidget://widget/$appWidgetId/overdue_tasks")
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    // A tap must not wait in the background broadcast queue
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                }
                views.setOnClickPendingIntent(
                    R.id.text_agenda_overdue_toggle,
                    PendingIntent.getBroadcast(context, appWidgetId + 13, toggleIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
            }
        }

        val builder = android.text.SpannableStringBuilder()
        val dateFormatterEvent: (CalendarFetcher.EventInfo) -> java.time.LocalDate = { event ->
            event.displayDate ?: if (event.isAllDay) {
                java.time.Instant.ofEpochMilli(event.begin).atZone(java.time.ZoneOffset.UTC).toLocalDate()
            } else {
                java.time.Instant.ofEpochMilli(event.begin).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            }
        }
        fun dateLabel(date: java.time.LocalDate): String {
            val allDay = CalendarFetcher.EventInfo(
                0L, "", date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
                date.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
                true, true, date
            )
            return CalendarFetcher.formatEventTimeText(context, allDay, today, showDayAbbr, is24Hour)
        }
        fun appendItem(text: String, task: TasksFetcher.TaskData? = null, isHeading: Boolean = false, overdue: Boolean = false, eventId: Long? = null, todayItem: Boolean = false, faded: Boolean = false) {
            val start = builder.length
            builder.append(text).append('\n')
            val end = builder.length - 1
            val target = when {
                task != null -> AgendaTarget(AgendaRowsStore.TASK, task.id)
                eventId != null -> AgendaTarget(AgendaRowsStore.EVENT, eventId)
                else -> null
            }
            if (target != null && end > start) {
                builder.setSpan(target, start, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (task != null && enlargeToday && end > start) {
                val scale = prefs.getFloat("size_tasks", 14f) / textSizeSp * if (todayItem) AgendaRowsStore.TODAY_SCALE else 1f
                builder.setSpan(android.text.style.RelativeSizeSpan(scale), start, end,
                    android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                AgendaRowsStore.enlargeToday(builder, start, end, enlargeToday, todayItem)
            }
            if (isHeading) {
                builder.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (faded && end > start) {
                builder.setSpan(android.text.style.ForegroundColorSpan(secondaryColor.argb), start, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (task != null && end > start) {
                val red = overdue && prefs.getBoolean("overdue_tasks_red", false)
                val color = when {
                    red -> context.getColor(R.color.widget_overdue_task)
                    preview -> primaryColor.argb
                    else -> secondaryColor.argb
                }
                TasksFetcher.styleTask(builder, start, end, task, color, !red && prefs.getBoolean("bold_tasks", false))
            }
        }

        val groupByDate = prefs.getBoolean("agenda_group_by_date", false)
        val noRepeatDate = prefs.getBoolean("agenda_no_repeat_date", false)
        if (hasOverdueSection && !isCollapsed) {
            var previousDate: java.time.LocalDate? = null
            overdueTasks.forEach { task ->
                val due = TasksFetcher.formatDueText(context, task.dueMillis, today, showDayAbbr, is24Hour)
                val date = java.time.Instant.ofEpochMilli(task.dueMillis)
                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                if (groupByDate && date != previousDate) appendItem(dateLabel(date), isHeading = true)
                val time = TasksFetcher.formatDueTime(task.dueMillis, is24Hour)
                val line = when {
                    groupByDate -> if (time.isEmpty()) "• ${task.title}" else "• $time  ${task.title}"
                    noRepeatDate -> AgendaRowsStore.noRepeatLine(dateLabel(date), time, task.title, date != previousDate)
                    else -> "• $due  ${task.title}"
                }
                appendItem(line, task, overdue = true)
                previousDate = date
            }
        }

        val agendaEvents = events.map { event ->
            Triple(dateFormatterEvent(event), false, event as Any)
        }
        val agendaTasks = tasks.filterNot { task ->
            task.dueMillis > 0 && java.time.Instant.ofEpochMilli(task.dueMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate().isBefore(today)
        }.filter { it.dueMillis > 0 }.map { task ->
            val date = java.time.Instant.ofEpochMilli(task.dueMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            Triple(date, true, task as Any)
        }
        val grouped = (agendaEvents + agendaTasks).groupBy { it.first }.toSortedMap()
        grouped.forEach { (date, items) ->
            val label = dateLabel(date)
            if (groupByDate) appendItem(label, isHeading = true)
            items.sortedWith(compareBy<Triple<java.time.LocalDate, Boolean, Any>>({ it.second }, {
                when (val item = it.third) {
                    is CalendarFetcher.EventInfo -> CalendarFetcher.sortTime(item)
                    is TasksFetcher.TaskData -> java.time.Instant.ofEpochMilli(item.dueMillis)
                        .atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                    else -> java.time.LocalTime.MIN
                }
            })).forEachIndexed { index, item ->
                val isTask = item.second
                val content = when (val value = item.third) {
                    is CalendarFetcher.EventInfo -> {
                        val formattedDate = CalendarFetcher.formatEventTimeText(context, value, today, showDayAbbr, is24Hour)
                        val displayTime = CalendarFetcher.displayTime(value, is24Hour)
                        val timeText = if (groupByDate) displayTime else formattedDate
                        if (noRepeatDate && !groupByDate) {
                            AgendaRowsStore.noRepeatLine(label, displayTime, value.title, index == 0)
                        } else if (timeText.isEmpty()) "• ${value.title}" else "• $timeText  ${value.title}"
                    }
                    is TasksFetcher.TaskData -> {
                        val dueTime = TasksFetcher.formatDueTime(value.dueMillis, is24Hour)
                        val due = if (groupByDate) dueTime else TasksFetcher.formatDueText(context, value.dueMillis, today, showDayAbbr, is24Hour)
                        if (noRepeatDate && !groupByDate) {
                            AgendaRowsStore.noRepeatLine(label, dueTime, value.title, index == 0)
                        } else if (due.isEmpty()) "• ${value.title}" else "• $due  ${value.title}"
                    }
                    else -> ""
                }
                val isOverdue = isTask && (item.third as TasksFetcher.TaskData).dueMillis > 0 &&
                    java.time.Instant.ofEpochMilli((item.third as TasksFetcher.TaskData).dueMillis)
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDate().isBefore(today)
                if (!isOverdue) {
                    val task = item.third as? TasksFetcher.TaskData
                    val event = item.third as? CalendarFetcher.EventInfo
                    appendItem(content, task, eventId = event?.id,
                        todayItem = if (event != null) CalendarFetcher.isDisplayedToday(event, today) else date == today,
                        faded = event != null && CalendarFetcher.isPastEvent(event, today))
                }
            }
        }

        val noDateTasks = tasks.filter { it.dueMillis <= 0 }
        noDateTasks.forEach { appendItem("• ${it.title}", it) }
        if (builder.length == 0) {
            val empty = if (showEvents && showTasks) {
                context.getString(R.string.widget_no_events_today)
            } else if (showTasks) context.getString(R.string.widget_no_tasks)
            else context.getString(R.string.widget_no_events_today)
            builder.append(empty)
        }
        views.setTextViewText(R.id.text_agenda_combined, if (preview) AgendaPreviewText.limit(builder) else builder)
        AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.COMBINED, builder, primaryColor.argb, textSizeSp)
        views.setViewVisibility(R.id.text_agenda_combined, View.VISIBLE)
    }

    private fun hideLegacyAgendaText(views: RemoteViews, hideCombinedText: Boolean = true) {
        val eventTextIds = intArrayOf(
            R.id.text_event_1, R.id.text_event_2, R.id.text_event_3, R.id.text_event_4, R.id.text_event_5,
            R.id.text_event_6, R.id.text_event_7, R.id.text_event_8, R.id.text_event_9, R.id.text_event_10
        )
        val taskTextIds = intArrayOf(
            R.id.text_task_1, R.id.text_task_2, R.id.text_task_3, R.id.text_task_4, R.id.text_task_5,
            R.id.text_task_6, R.id.text_task_7, R.id.text_task_8, R.id.text_task_9, R.id.text_task_10
        )
        eventTextIds.forEach { views.setViewVisibility(it, View.GONE) }
        taskTextIds.forEach { views.setViewVisibility(it, View.GONE) }
        if (hideCombinedText) views.setViewVisibility(R.id.text_agenda_combined, View.GONE)
    }

    private fun configureAgendaLists(
        context: Context,
        views: RemoteViews,
        appWidgetId: Int,
        combined: Boolean,
        preview: Boolean = false
    ) {
        views.setViewVisibility(R.id.list_agenda_events, View.GONE)
        views.setViewVisibility(R.id.list_agenda_tasks, View.GONE)
        val showPreviewText = combined && preview
        views.setViewVisibility(R.id.list_agenda_combined, if (combined && !preview) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.text_agenda_combined, if (showPreviewText) View.VISIBLE else View.GONE)

        // RemoteViews list adapters render the unified agenda, interleaving task and event rows.
        if (!combined) return

        hideLegacyAgendaText(views, hideCombinedText = !showPreviewText)

        // A locally applied RemoteViews preview has no AppWidgetManager to populate a list adapter.
        if (preview) return

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        fun adapterIntent(kind: String) = Intent(context, AgendaWidgetService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            putExtra(AgendaWidgetService.EXTRA_KIND, kind)
            data = android.net.Uri.parse("lwidget://widget/$appWidgetId/agenda/$kind")
        }
        views.setRemoteAdapter(R.id.list_agenda_combined, adapterIntent(AgendaRowsStore.COMBINED))
    }

    /** Tapping the block opens Tasks.org while the tasks page is showing, otherwise it fully redraws this widget. */
    /** A tap opens Tasks for a Tasks-only agenda, otherwise the selected calendar app. */
    private fun applyEventsTap(context: Context, views: RemoteViews, prefs: SharedPreferences, tasksPageShowing: Boolean, appWidgetId: Int) {
        val tasksIntent = if (tasksPageShowing) getLaunchIntent(context, "org.tasks") else null
        val tapIntent = if (tasksIntent != null) {
            PendingIntent.getActivity(context, 11, tasksIntent, PendingIntent.FLAG_IMMUTABLE)
        } else {
            calendarPendingIntent(context, prefs)
        }
        views.setOnClickPendingIntent(R.id.events_container, tapIntent)
        val rowIntent = Intent(context, AgendaOpenActivity::class.java).apply {
            data = android.net.Uri.parse("lwidget://widget/$appWidgetId/agenda_tap")
            putExtra(AgendaOpenActivity.EXTRA_FALLBACK_TASKS, tasksIntent != null)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val rowTemplate = PendingIntent.getActivity(context, 0, rowIntent, flags)
        intArrayOf(R.id.list_agenda_events, R.id.list_agenda_tasks, R.id.list_agenda_combined)
            .forEach { views.setPendingIntentTemplate(it, rowTemplate) }
    }

    // Calendar Click Action (Issue #55)
    internal fun calendarIntent(context: Context, prefs: SharedPreferences): Intent {
        val selectedCalPkg = prefs.getString("calendar_app_package", "default") ?: "default"
        val calendarPackages = listOf("org.fossify.calendar", "com.simplemobiletools.calendar", "com.google.android.calendar", "com.android.calendar")
        val baseCalIntent = Intent(Intent.ACTION_VIEW).apply {
            data = android.net.Uri.parse("content://com.android.calendar/time")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val calendarIntent = if (selectedCalPkg != "default") {
            getLaunchIntent(context, selectedCalPkg)
                ?: getBestIntent(context, calendarPackages, baseCalIntent)
        } else {
            getBestIntent(context, calendarPackages, baseCalIntent)
        }
        return calendarIntent
    }

    private fun calendarPendingIntent(context: Context, prefs: SharedPreferences): PendingIntent =
        PendingIntent.getActivity(context, 1, calendarIntent(context, prefs), PendingIntent.FLAG_IMMUTABLE)

    private fun getLayout(fontIdx: Int): Int {
        return when (fontIdx) {
            1 -> R.layout.widget_layout_serif
            2 -> R.layout.widget_layout_mono
            3 -> R.layout.widget_layout_cursive
            4 -> R.layout.widget_layout_condensed
            5 -> R.layout.widget_layout_condensed_light
            6 -> R.layout.widget_layout_light
            7 -> R.layout.widget_layout_medium
            8 -> R.layout.widget_layout_black
            9 -> R.layout.widget_layout_thin
            10 -> R.layout.widget_layout_smallcaps
            else -> R.layout.widget_layout
        }
    }

    fun buildRemoteViews(
        context: Context,
        appWidgetId: Int,
        mode: UpdateMode = UpdateMode.FULL,
        preview: Boolean = false
    ): RemoteViews {
        val globalPrefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        val prefs = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val wPrefs = context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$appWidgetId", Context.MODE_PRIVATE)
            FallbackPreferences(wPrefs, globalPrefs)
        } else {
            globalPrefs
        }

        val showTime = prefs.getBoolean("show_time", true)
        val sizeTime = prefs.getFloat("size_time", 56f)

        val showDate = prefs.getBoolean("show_date", true)
        val sizeDate = prefs.getFloat("size_date", 16f)

        val showBattery = prefs.getBoolean("show_battery", true)
        val sizeBattery = prefs.getFloat("size_battery", 32f)

        val showTemp = prefs.getBoolean("show_temp", false)
        val sizeTemp = prefs.getFloat("size_temp", 18f)

        val showWeatherCondition = prefs.getBoolean("show_weather_condition", false)
        val sizeWeather = prefs.getFloat("size_weather", 18f)
        val boldWeather = prefs.getBoolean("bold_weather", false)

        var showEvents = prefs.getBoolean("show_events", false)
        if (showEvents && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            showEvents = false
        }
        val sizeEvents = prefs.getFloat("size_events", 14f)

        val showWeatherIconOnly = prefs.getBoolean("show_weather_icon_only", false)

        val useDynamicColors = prefs.getBoolean("use_dynamic_colors", true)

        val isSystemInNightMode = (android.content.res.Resources.getSystem().configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val themeMode = prefs.getInt("theme_mode", if (prefs.getBoolean("use_system_theme", true)) 0 else 2)

        val useLightTheme = when (themeMode) {
            0 -> !isSystemInNightMode
            1 -> true
            2 -> false
            else -> !isSystemInNightMode
        }
        // Follow-system colors use night-qualified resources the launcher resolves at draw time
        val followSystem = themeMode != 1 && themeMode != 2

        val timeFormatIdx = prefs.getInt("time_format_idx", 0)
        val dateFormatIdx = prefs.getInt("date_format_idx", 0)

        val showData = false
        val sizeData = prefs.getFloat("size_data", 14f)

        val showWorldClock = prefs.getBoolean("show_world_clock", false)
        val sizeWorldClock = prefs.getFloat("size_world_clock", 18f)
        val worldClockZoneStr = prefs.getString("world_clock_zone_str", "UTC") ?: "UTC"

        val showQuickButtons = prefs.getBoolean("show_quick_buttons", false)

        val showStorage = prefs.getBoolean("show_storage", false)
        val sizeStorage = prefs.getFloat("size_storage", 14f)

        val showRam = prefs.getBoolean("show_ram", false)
        val sizeRam = prefs.getFloat("size_ram", 14f)

        val showScreenTime = false
        val sizeScreenTime = prefs.getFloat("size_screen_time", 14f)

        var showSteps = prefs.getBoolean("show_steps", false)
        if (showSteps && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val actPerm = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACTIVITY_RECOGNITION)
            if (actPerm != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                showSteps = false
            }
        }
        val sizeSteps = prefs.getFloat("size_steps", 14f)

        var showTasks = prefs.getBoolean("show_tasks", false)
        if (showTasks) {
            val hasPerm = context.checkSelfPermission(TasksFetcher.PERMISSION_READ_TASKS_ORG) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                    context.checkSelfPermission(TasksFetcher.PERMISSION_READ_TASKS_ASTRID) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasPerm) {
                showTasks = false
            }
        }
        val sizeTasks = prefs.getFloat("size_tasks", 14f)

        // Events and Tasks always share one agenda when Tasks are enabled.

        val fontStyle = prefs.getInt("font_style", 0)
        val bgColorIdx = prefs.getInt("bg_color_idx", 0)
        val bgOpacity = prefs.getFloat("bg_opacity", 85f)
        val textColorPrimaryIdx = prefs.getInt("text_color_primary_idx", 0)
        val textColorSecondaryIdx = prefs.getInt("text_color_secondary_idx", 0)

        val layoutId = getLayout(fontStyle)

        val isS = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val dynamic = useDynamicColors && isS

        /** A light/dark color role; "follow system" hands the launcher the night-qualified resource. */
        fun role(light: Int, dark: Int, auto: Int) = WidgetColor(
            context.getColor(if (useLightTheme) light else dark),
            ColorResolver.themed(light, dark, auto, useLightTheme, followSystem)
        )
        fun systemColor(res: Int) = WidgetColor(context.getColor(res), res)
        fun prefRgb(prefix: String) = WidgetColor(
            Color.rgb(prefs.getInt("${prefix}_r", 255), prefs.getInt("${prefix}_g", 255), prefs.getInt("${prefix}_b", 255))
        )

        val dateColorIdx = prefs.getInt("date_color_idx", 0)
        val dateColor = when {
            dynamic -> role(R.color.widget_dyn_date_light, R.color.widget_dyn_date_dark, R.color.widget_dyn_date_auto)
            dateColorIdx == 2 -> prefRgb("date_color")
            dateColorIdx == 1 -> if (isS) systemColor(android.R.color.system_accent2_500) else WidgetColor(context.getColor(R.color.widget_fallback_yellow))
            else -> role(R.color.widget_date_light, R.color.widget_date_dark, R.color.widget_date_auto)
        }

        // Branching for partial TICK/event updates
        if (mode == UpdateMode.STEPS_ONLY) {
            val stepViews = RemoteViews(context.packageName, layoutId)
            if (showSteps) SystemStatsFetcher.loadStepCount(context, stepViews, prefs)
            return stepViews
        } else if (mode == UpdateMode.TICK) {
            val tickViews = RemoteViews(context.packageName, layoutId)
            SystemStatsFetcher.updateBatteryAndTemp(context, tickViews, prefs, showBattery, showTemp)
            if (showSteps) SystemStatsFetcher.loadStepCount(context, tickViews, prefs)
            if (showScreenTime) SystemStatsFetcher.updateScreenTime(context, tickViews, prefs)
            if (showData) SystemStatsFetcher.updateDataUsage(context, tickViews, prefs)
            if (showStorage) SystemStatsFetcher.updateStorageStats(context, tickViews, prefs)
            if (showRam) SystemStatsFetcher.updateRamStats(context, tickViews, prefs)
            return tickViews
        } else if (mode == UpdateMode.CALENDAR_ONLY) {
            val calViews = RemoteViews(context.packageName, layoutId)
            val primaryColor = ColorResolver.resolveWidgetColor(context, prefs, useDynamicColors, textColorPrimaryIdx, isPrimary = true, isLight = useLightTheme, followSystem = followSystem)
            val secondaryColor = ColorResolver.resolveWidgetColor(context, prefs, useDynamicColors, textColorSecondaryIdx, isPrimary = false, isLight = useLightTheme, followSystem = followSystem)
            if (showEvents) CalendarFetcher.loadCalendarEvents(context, calViews, sizeEvents, primaryColor, secondaryColor, prefs, appWidgetId)
            if (showTasks) {
                bindCombinedAgenda(
                    context,
                    calViews,
                    appWidgetId,
                    sizeEvents,
                    primaryColor,
                    secondaryColor,
                    prefs,
                    showEvents,
                    showTasks
                )
            }
            if (showTasks) {
                hideLegacyAgendaText(calViews)
            }
            return calViews
        } else if (mode == UpdateMode.TASKS_ONLY) {
            val taskViews = RemoteViews(context.packageName, layoutId)
            val primaryColor = ColorResolver.resolveWidgetColor(context, prefs, useDynamicColors, textColorPrimaryIdx, isPrimary = true, isLight = useLightTheme, followSystem = followSystem)
            val secondaryColor = ColorResolver.resolveWidgetColor(context, prefs, useDynamicColors, textColorSecondaryIdx, isPrimary = false, isLight = useLightTheme, followSystem = followSystem)
            if (showTasks) TasksFetcher.loadTasks(context, taskViews, sizeTasks, primaryColor, secondaryColor, prefs, appWidgetId)
            if (showTasks) {
                bindCombinedAgenda(
                    context,
                    taskViews,
                    appWidgetId,
                    sizeEvents,
                    primaryColor,
                    secondaryColor,
                    prefs,
                    showEvents,
                    showTasks
                )
            }
            if (showTasks) {
                hideLegacyAgendaText(taskViews)
            }
            return taskViews
        }

        // Full render only: partial updates above never touch weather, so skip the JSON parse
        val bweather = if (showWeatherCondition) {
            com.leanbitlab.lwidget.weather.BreezyWeatherFetcher.fetchLocalWeather(context)
        } else null

        val views = RemoteViews(context.packageName, layoutId)

        // Background & Outline
        views.setImageViewResource(R.id.widget_background, R.drawable.widget_bg_fill)

        val bgColor = when {
            dynamic -> role(R.color.widget_dyn_bg_light, R.color.widget_dyn_bg_dark, R.color.widget_dyn_bg_auto)
            bgColorIdx == 1 -> if (isS) systemColor(android.R.color.system_accent1_500) else WidgetColor(context.getColor(R.color.widget_fallback_cyan))
            bgColorIdx == 2 -> prefRgb("bg_color")
            else -> role(R.color.widget_bg_light, R.color.widget_bg_dark, R.color.widget_bg_auto)
        }
        bgColor.applyImageTint(views, R.id.widget_background)

        val alpha255 = (bgOpacity * 255 / 100).toInt().coerceIn(0, 255)
        views.setInt(R.id.widget_background, "setImageAlpha", alpha255)

        val outlineColorIdx = prefs.getInt("outline_color_idx", 0)
        val showOutline = prefs.getBoolean("show_outline", false)
        val outlineColor = when {
            dynamic -> role(R.color.widget_dyn_outline_light, R.color.widget_dyn_outline_dark, R.color.widget_dyn_outline_auto)
            outlineColorIdx == 1 -> if (isS) systemColor(android.R.color.system_accent1_500) else WidgetColor(context.getColor(R.color.widget_fallback_cyan))
            outlineColorIdx == 2 -> prefRgb("outline_color")
            else -> systemColor(R.color.widget_outline)
        }
        views.setImageViewResource(R.id.widget_outline, R.drawable.widget_bg_outline)
        views.setViewVisibility(R.id.widget_outline, if (showOutline) View.VISIBLE else View.GONE)
        outlineColor.applyImageTint(views, R.id.widget_outline)
        views.setInt(R.id.widget_outline, "setImageAlpha", 255)

        val primaryColor = ColorResolver.resolveWidgetColor(context, prefs, useDynamicColors, textColorPrimaryIdx, true, useLightTheme, followSystem)
        val secondaryColor = ColorResolver.resolveWidgetColor(context, prefs, useDynamicColors, textColorSecondaryIdx, false, useLightTheme, followSystem)



        // Apply Time
        val timeVisible = showTime || showWorldClock
        views.setViewVisibility(R.id.time_container, if (timeVisible) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.clock_time, if (showTime) View.VISIBLE else View.GONE)
        views.setTextViewTextSize(R.id.clock_time, android.util.TypedValue.COMPLEX_UNIT_SP, sizeTime)
        primaryColor.applyTextColor(views, R.id.clock_time)

        val (timeFormat12, timeFormat24) = when (timeFormatIdx) {
            0 -> "h:mm" to "H:mm"
            1 -> "H:mm" to "H:mm"
            else -> "h:mm" to "H:mm"
        }
        views.setCharSequence(R.id.clock_time, "setFormat12Hour", timeFormat12)
        views.setCharSequence(R.id.clock_time, "setFormat24Hour", timeFormat24)

        val is24Hour = timeFormatIdx == 1 || (timeFormatIdx == 0 && android.text.format.DateFormat.is24HourFormat(context))
        if (showWorldClock) {
            SystemStatsFetcher.loadWorldClock(views, sizeWorldClock, secondaryColor, worldClockZoneStr, !is24Hour)
            val globe = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_world)
            if (globe != null) {
                val iconSize = android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_DIP, 14f, context.resources.displayMetrics
                ).toInt().coerceAtLeast(1)
                views.setImageViewBitmap(R.id.icon_world_clock, globe.toBitmap(iconSize, iconSize))
                secondaryColor.applyColorFilter(views, R.id.icon_world_clock)
            }
        } else {
            views.setViewVisibility(R.id.layout_world_clock, View.GONE)
        }

        // Apply Date
        val dateVisible = showDate || showWorldClock
        views.setViewVisibility(R.id.date_container, if (dateVisible) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.clock_date, if (showDate) View.VISIBLE else View.GONE)
        views.setTextViewTextSize(R.id.clock_date, android.util.TypedValue.COMPLEX_UNIT_SP, sizeDate)
        dateColor.applyTextColor(views, R.id.clock_date)

        val (dateFormat12, dateFormat24) = when (dateFormatIdx) {
            0 -> "EEEE, MMMM dd" to "EEEE, MMMM dd"
            1 -> "EEE, MMM dd" to "EEE, MMM dd"
            2 -> "dd/MM/yyyy" to "dd/MM/yyyy"
            else -> "EEEE, MMMM dd" to "EEEE, MMMM dd"
        }
        views.setCharSequence(R.id.clock_date, "setFormat12Hour", dateFormat12)
        views.setCharSequence(R.id.clock_date, "setFormat24Hour", dateFormat24)

        // Apply Battery & Temp
        views.setViewVisibility(R.id.layout_battery, if (showBattery || showTemp) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.text_battery, if (showBattery) View.VISIBLE else View.GONE)
        if (!showBattery) views.setViewVisibility(R.id.icon_charging, View.GONE)
        views.setTextViewTextSize(R.id.text_battery, android.util.TypedValue.COMPLEX_UNIT_SP, sizeBattery)
        if (showBattery) {
            // Bitmap sized to the digits so the bolt scales with the battery text size on all API levels
            val boltHeightPx = (android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, sizeBattery, context.resources.displayMetrics
            ) * CHARGING_ICON_SCALE).toInt().coerceAtLeast(1)
            val bolt = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_charging)
            if (bolt != null) {
                val boltWidthPx = (boltHeightPx * bolt.intrinsicWidth / bolt.intrinsicHeight.toFloat()).toInt().coerceAtLeast(1)
                views.setImageViewBitmap(R.id.icon_charging, bolt.toBitmap(boltWidthPx, boltHeightPx))
                secondaryColor.applyColorFilter(views, R.id.icon_charging)
            }
        }
        views.setViewVisibility(R.id.text_temp, if (showTemp) View.VISIBLE else View.GONE)
        views.setTextViewTextSize(R.id.text_temp, android.util.TypedValue.COMPLEX_UNIT_SP, sizeTemp)
        secondaryColor.applyTextColor(views, R.id.text_battery)
        secondaryColor.applyTextColor(views, R.id.text_temp)

        SystemStatsFetcher.updateBatteryAndTemp(context, views, prefs, showBattery, showTemp)

        // Weather Condition
        val showWeather = showWeatherCondition && bweather != null
        views.setViewVisibility(R.id.layout_weather_condition, if (showWeather) View.VISIBLE else View.GONE)
        if (showWeather && bweather != null) {
            var weatherCode = bweather.currentConditionCode
            var weatherText = bweather.currentCondition
            var hasWarning = false

            BreezyWeatherFetcher.firstWarning(bweather)?.let { (forecast, dayOffset) ->
                val fCode = forecast.conditionCode ?: return@let
                hasWarning = true
                weatherCode = fCode
                val dayName = java.time.LocalDate.now().plusDays(dayOffset.toLong())
                    .dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
                fun dayRes(todayRes: Int, tomorrowRes: Int, onRes: Int) = when (dayOffset) {
                    0 -> context.getString(todayRes)
                    1 -> context.getString(tomorrowRes)
                    else -> context.getString(onRes, dayName)
                }
                val precipString = if (forecast.precipProbability != null && forecast.precipProbability > 0) "${forecast.precipProbability}% " else ""
                val conditionWarning = when (fCode) {
                    in BreezyWeatherFetcher.RAIN_CODES -> dayRes(R.string.weather_rain_today, R.string.weather_rain_tomorrow, R.string.weather_rain_on)
                    in BreezyWeatherFetcher.SNOW_CODES -> dayRes(R.string.weather_snow_today, R.string.weather_snow_tomorrow, R.string.weather_snow_on)
                    else -> dayRes(R.string.weather_storm_today, R.string.weather_storm_tomorrow, R.string.weather_storm_on)
                }
                weatherText = "$precipString$conditionWarning"
            }

            var conditionText = weatherText
            if (conditionText.isNullOrEmpty()) {
                conditionText = context.getString(R.string.weather_unknown)
            }

            val weatherDrawableRes = when (weatherCode) {
                800 -> R.drawable.ic_weather_sunny
                801, 802 -> R.drawable.ic_weather_partly_cloudy
                803, 804 -> R.drawable.ic_weather_cloudy
                in BreezyWeatherFetcher.RAIN_CODES -> R.drawable.ic_weather_rainy
                in BreezyWeatherFetcher.SNOW_CODES -> R.drawable.ic_weather_snowy
                771 -> R.drawable.ic_weather_windy
                741 -> R.drawable.ic_weather_foggy
                751 -> R.drawable.ic_weather_mist
                in BreezyWeatherFetcher.STORM_CODES -> R.drawable.ic_weather_thunderstorm
                else -> R.drawable.ic_weather_cloudy
            }

            views.setImageViewResource(R.id.icon_weather, weatherDrawableRes)
            secondaryColor.applyColorFilter(views, R.id.icon_weather)
            views.setViewVisibility(R.id.icon_weather, View.VISIBLE)

            if (showWeatherIconOnly && !hasWarning) {
                views.setViewVisibility(R.id.text_weather_condition, View.GONE)
            } else {
                views.setViewVisibility(R.id.text_weather_condition, View.VISIBLE)
                val weatherSpan = android.text.SpannableString(conditionText)
                if (hasWarning) {
                    val lastSpaceIdx = conditionText.lastIndexOf(' ')
                    val onSpaceIdx = conditionText.lastIndexOf(" on ")
                    val shrinkStartIndex = if (onSpaceIdx != -1) onSpaceIdx else lastSpaceIdx
                    if (shrinkStartIndex != -1 && shrinkStartIndex < weatherSpan.length) {
                        weatherSpan.setSpan(android.text.style.RelativeSizeSpan(0.75f), shrinkStartIndex, weatherSpan.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                if (boldWeather) weatherSpan.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, weatherSpan.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                views.setTextViewText(R.id.text_weather_condition, weatherSpan)
                views.setTextViewTextSize(R.id.text_weather_condition, android.util.TypedValue.COMPLEX_UNIT_SP, sizeWeather)
                secondaryColor.applyTextColor(views, R.id.text_weather_condition)
            }

            val launchIntent = getLaunchIntent(context, "org.breezyweather")
            if (launchIntent != null) {
                val pendingIntent = PendingIntent.getActivity(context, 0, launchIntent, PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.layout_weather_condition, pendingIntent)
                views.setOnClickPendingIntent(R.id.text_weather_condition, pendingIntent)
            }
        }

        // Data Usage
        views.setViewVisibility(R.id.text_data_usage, if (showData) View.VISIBLE else View.GONE)
        if (showData) {
            views.setTextViewTextSize(R.id.text_data_usage, android.util.TypedValue.COMPLEX_UNIT_SP, sizeData)
            secondaryColor.applyTextColor(views, R.id.text_data_usage)
            SystemStatsFetcher.updateDataUsage(context, views, prefs)
        }

        // Storage
        views.setViewVisibility(R.id.text_storage, if (showStorage) View.VISIBLE else View.GONE)
        if (showStorage) {
            views.setTextViewTextSize(R.id.text_storage, android.util.TypedValue.COMPLEX_UNIT_SP, sizeStorage)
            secondaryColor.applyTextColor(views, R.id.text_storage)
            SystemStatsFetcher.updateStorageStats(context, views, prefs)
        }

        // RAM
        views.setViewVisibility(R.id.text_ram, if (showRam) View.VISIBLE else View.GONE)
        if (showRam) {
            views.setTextViewTextSize(R.id.text_ram, android.util.TypedValue.COMPLEX_UNIT_SP, sizeRam)
            secondaryColor.applyTextColor(views, R.id.text_ram)
            SystemStatsFetcher.updateRamStats(context, views, prefs)
        }

        // Step Counter
        views.setViewVisibility(R.id.layout_steps, if (showSteps) View.VISIBLE else View.GONE)
        if (showSteps) {
            views.setTextViewTextSize(R.id.text_steps, android.util.TypedValue.COMPLEX_UNIT_SP, sizeSteps)
            secondaryColor.applyTextColor(views, R.id.text_steps)
            secondaryColor.applyColorFilter(views, R.id.icon_steps)
            SystemStatsFetcher.loadStepCount(context, views, prefs)
        }

        // Screen Time
        views.setViewVisibility(R.id.layout_screen_time, if (showScreenTime) View.VISIBLE else View.GONE)
        if (showScreenTime) {
            views.setTextViewTextSize(R.id.text_screen_time, android.util.TypedValue.COMPLEX_UNIT_SP, sizeScreenTime)
            secondaryColor.applyTextColor(views, R.id.text_screen_time)
            secondaryColor.applyColorFilter(views, R.id.icon_screen_time)
            SystemStatsFetcher.updateScreenTime(context, views, prefs)
        }

        // Dynamic Spacing Logic for Both Sides
        fun dpToPx(dp: Float): Int = (dp * context.resources.displayMetrics.density).toInt()

        val paddingVal = prefs.getFloat("widget_padding", 24f)
        val basePadding = dpToPx(paddingVal)
        views.setViewPadding(R.id.inner_container, basePadding, 0, basePadding, basePadding)

        // Left Side Padding
        if (showTime || showWorldClock) {
            val size = if (showTime) sizeTime else sizeWorldClock
            val intrinsicGap = size * 0.18f
            views.setViewPadding(R.id.time_container, 0, maxOf(0, dpToPx(paddingVal - intrinsicGap)), 0, 0)
            views.setViewPadding(R.id.date_container, 0, 0, 0, 0)
        } else if (showDate) {
            views.setViewPadding(R.id.time_container, 0, 0, 0, 0)
            val intrinsicGap = sizeDate * 0.18f
            views.setViewPadding(R.id.date_container, 0, maxOf(0, dpToPx(paddingVal - intrinsicGap)), 0, 0)
        } else {
            views.setViewPadding(R.id.time_container, 0, 0, 0, 0)
            views.setViewPadding(R.id.date_container, 0, 0, 0, 0)
        }

        val eventsVisible = showEvents || showTasks
        val leftHasContent = (showTime || showWorldClock || showDate)
        if (eventsVisible) {
            val topMargin = if (leftHasContent) dpToPx(4f) else {
                val size = if (showEvents) sizeEvents else sizeTasks
                val intrinsicGap = size * 0.18f
                maxOf(0, dpToPx(paddingVal - intrinsicGap))
            }
            views.setViewPadding(R.id.events_container, 0, topMargin, 0, 0)
        }

        // Right Side Stack
        data class StackEntry(val viewId: Int, val isVisible: Boolean, val size: Float, val key: String)

        val allRightItems = listOf(
            StackEntry(R.id.layout_quick_add, showQuickButtons, 40f, "show_quick_buttons"),
            StackEntry(R.id.layout_weather_condition, showWeather, sizeWeather, "show_weather_condition"),
            StackEntry(R.id.layout_battery, showBattery || showTemp,
                maxOf(if (showBattery) sizeBattery else 0f, if (showTemp) sizeTemp else 0f),
                "show_battery"),
            StackEntry(R.id.text_storage, showStorage, sizeStorage, "show_storage"),
            StackEntry(R.id.text_ram, showRam, sizeRam, "show_ram"),
            StackEntry(R.id.layout_steps, showSteps, sizeSteps, "show_steps")
        )

        val savedOrder = prefs.getString("widget_right_column_order", "")
        val rightStack = if (savedOrder.isNullOrEmpty()) {
            allRightItems
        } else {
            val orderKeys = rightColumnOrder(savedOrder)
            val ordered = orderKeys.mapNotNull { k -> allRightItems.find { it.key == k } }
            val remaining = allRightItems.filter { item -> item.key !in orderKeys }
            ordered + remaining
        }

        val rightDp = context.resources.displayMetrics.density
        var currentTextY = paddingVal
        var isFirstVisible = true
        for (entry in rightStack) {
            if (entry.isVisible) {
                val itemHeight = when {
                    entry.viewId == R.id.layout_quick_add -> 40f
                    entry.viewId == R.id.layout_battery -> {
                        val paint = android.graphics.Paint().apply {
                            textSize = android.util.TypedValue.applyDimension(
                                android.util.TypedValue.COMPLEX_UNIT_SP, entry.size, context.resources.displayMetrics
                            )
                        }
                        (paint.fontMetrics.descent - paint.fontMetrics.ascent) / rightDp
                    }
                    entry.size >= 40f -> entry.size * 1.15f
                    entry.size >= 18f -> entry.size * 1.25f
                    else -> entry.size * 1.32f
                }
                val intrinsicTopTrim = if (isFirstVisible && entry.viewId != R.id.layout_quick_add) entry.size * 0.15f else 0f
                val topPaddingDp = maxOf(0f, currentTextY - intrinsicTopTrim)
                if (isFirstVisible) {
                    isFirstVisible = false
                }
                val topPaddingPx = (topPaddingDp * rightDp).toInt()
                views.setViewPadding(entry.viewId, 0, topPaddingPx, 0, 0)
                currentTextY = if (entry.viewId == R.id.layout_battery) {
                    topPaddingDp + itemHeight + 1.5f
                } else {
                    currentTextY + itemHeight + 3f
                }
            }
        }

        // Clock Click Action
        val selectedClockPkg = prefs.getString("clock_app_package", "default") ?: "default"
        val alarmIntent = if (selectedClockPkg != "default") {
            getLaunchIntent(context, selectedClockPkg)
                ?: getBestIntent(context, listOf("com.android.deskclock", "com.google.android.deskclock", "com.simplemobiletools.clock", "org.fossify.clock"), Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
        } else {
            val clockPackages = listOf("com.android.deskclock", "com.google.android.deskclock", "com.simplemobiletools.clock", "org.fossify.clock")
            getBestIntent(context, clockPackages, Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
        }
        val alarmPendingIntent = PendingIntent.getActivity(context, 0, alarmIntent, PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.clock_time, alarmPendingIntent)

        views.setOnClickPendingIntent(R.id.clock_date, calendarPendingIntent(context, prefs))

        val batteryIntent = Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
        val batteryPendingIntent = PendingIntent.getActivity(context, 2, batteryIntent, PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.layout_battery, batteryPendingIntent)
        views.setOnClickPendingIntent(R.id.text_temp, batteryPendingIntent)

        val storageIntent = Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
        val storagePendingIntent = PendingIntent.getActivity(context, 3, storageIntent, PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.text_storage, storagePendingIntent)

        val ramPendingIntent = PendingIntent.getActivity(context, 10, Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS), PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.text_ram, ramPendingIntent)

        val dataIntent = Intent(android.provider.Settings.ACTION_DATA_USAGE_SETTINGS)
        val dataPendingIntent = PendingIntent.getActivity(context, 4, dataIntent, PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.text_data_usage, dataPendingIntent)

        // Tasks use the shared agenda regardless of whether Events are enabled.
        val unifiedAgenda = showTasks
        applyEventsBlock(
            context, views, appWidgetId, showEvents, showTasks,
            sizeEvents, sizeTasks, preview, primaryColor, secondaryColor, prefs
        )
        configureAgendaLists(context, views, appWidgetId, unifiedAgenda, preview)

        val settingsIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            data = android.net.Uri.parse("lwidget://widget/$appWidgetId")
        }
        val settingsPendingIntent = PendingIntent.getActivity(context, appWidgetId, settingsIntent, PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.widget_root, settingsPendingIntent)
        views.setViewVisibility(R.id.button_quick_add, if (showQuickButtons) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.layout_quick_add, if (showQuickButtons) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.button_quick_menu, if (showQuickButtons) View.VISIBLE else View.GONE)
        if (showQuickButtons) {
            primaryColor.applyColorFilter(views, R.id.button_quick_add)
            primaryColor.applyColorFilter(views, R.id.button_quick_menu)
            val createIntent = Intent(context, AgendaOpenActivity::class.java).apply {
                data = android.net.Uri.parse("lwidget://widget/$appWidgetId/create_event")
                putExtra(AgendaOpenActivity.EXTRA_TARGET, AgendaOpenActivity.TARGET_CREATE_EVENT)
            }
            views.setOnClickPendingIntent(R.id.button_quick_add,
                PendingIntent.getActivity(context, appWidgetId, createIntent, PendingIntent.FLAG_IMMUTABLE))
            views.setOnClickPendingIntent(R.id.button_quick_menu, settingsPendingIntent)
        }

        return views
    }

    private val agendaPushLock = Any()
    private val renderSequence = java.util.concurrent.atomic.AtomicLong()
    private val latestRenderSequences = HashMap<Int, Long>() // guarded by agendaPushLock
    private val agendaBuildLocks = HashMap<Int, Any>() // guarded by agendaPushLock

    private data class AgendaTapState(
        val overdueCollapsed: Boolean,
        val showEvents: Boolean,
        val showTasks: Boolean
    )

    /** Only swaps the overdue triangle, so a tap is answered before the slower agenda redraw. */
    fun updateOverdueToggleIcon(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, prefs: SharedPreferences, collapsed: Boolean) {
        val views = RemoteViews(context.packageName, getLayout(prefs.getInt("font_style", 0)))
        val icon = if (collapsed) R.drawable.ic_overdue_collapsed else R.drawable.ic_overdue_expanded
        views.setTextViewCompoundDrawablesRelative(R.id.text_tasks_overdue_toggle, 0, 0, icon, 0)
        views.setTextViewCompoundDrawablesRelative(R.id.text_agenda_overdue_toggle, 0, 0, icon, 0)
        appWidgetManager.partiallyUpdateAppWidget(appWidgetId, views)
    }

    internal fun buildPreviewRemoteViews(context: Context, appWidgetId: Int): RemoteViews {
        val buildLock = synchronized(agendaPushLock) { agendaBuildLocks.getOrPut(appWidgetId) { Any() } }
        return synchronized(buildLock) { buildRemoteViews(context, appWidgetId, UpdateMode.FULL, preview = true) }
    }

    fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, mode: UpdateMode = UpdateMode.FULL) {
        val build = { buildRemoteViews(context, appWidgetId, mode) }
        val push = { views: RemoteViews -> pushAppWidget(appWidgetManager, appWidgetId, mode, views) }
        when (mode) {
            UpdateMode.FULL, UpdateMode.TASKS_ONLY, UpdateMode.CALENDAR_ONLY ->
                pushLatest(appWidgetId, { tappedState(context, appWidgetId) }, build, push)
            else -> push(build())
        }
    }

    /** What taps on the widget change: a render that started before a tap must not be shown after it. */
    private fun tappedState(context: Context, appWidgetId: Int): AgendaTapState {
        val prefs = FallbackPreferences(
            context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$appWidgetId", Context.MODE_PRIVATE),
            context.getSharedPreferences("com.leanbitlab.lwidget.PREFS", Context.MODE_PRIVATE)
        )
        return AgendaTapState(
            prefs.getBoolean("overdue_tasks_collapsed", false),
            prefs.getBoolean("show_events", false),
            prefs.getBoolean("show_tasks", false)
        )
    }

    /** Agenda row snapshots are written while building, so builds for one widget must not overlap. */
    internal fun <T> pushLatest(widgetId: Int, state: () -> Any, build: () -> T, push: (T) -> Unit) {
        while (true) {
            val sequence = renderSequence.incrementAndGet()
            val buildLock = synchronized(agendaPushLock) {
                latestRenderSequences[widgetId] = sequence
                agendaBuildLocks.getOrPut(widgetId) { Any() }
            }
            synchronized(buildLock) {
                if (synchronized(agendaPushLock) { latestRenderSequences[widgetId] != sequence }) return
                val stateBefore = state()
                val result = build()
                synchronized(agendaPushLock) {
                    if (latestRenderSequences[widgetId] != sequence) return
                    if (state() == stateBefore) {
                        push(result)
                        return
                    }
                }
            }
        }
    }

    private fun pushAppWidget(appWidgetManager: AppWidgetManager, appWidgetId: Int, mode: UpdateMode, views: RemoteViews) {
        if (mode == UpdateMode.FULL) {
            appWidgetManager.updateAppWidget(appWidgetId, views)
            intArrayOf(R.id.list_agenda_events, R.id.list_agenda_tasks, R.id.list_agenda_combined)
                .forEach { appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, it) }
        } else {
            appWidgetManager.partiallyUpdateAppWidget(appWidgetId, views)
            when (mode) {
                UpdateMode.CALENDAR_ONLY, UpdateMode.TASKS_ONLY -> intArrayOf(R.id.list_agenda_combined)
                else -> intArrayOf()
            }.forEach { appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, it) }
        }
    }
}
