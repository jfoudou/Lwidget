package com.leanbitlab.lwidget.tasks

import com.leanbitlab.lwidget.render.WidgetColor
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.widget.RemoteViews
import com.leanbitlab.lwidget.MainActivity
import com.leanbitlab.lwidget.R
import com.leanbitlab.lwidget.AgendaRowsStore
import com.leanbitlab.lwidget.AgendaOptions
import com.leanbitlab.lwidget.calendar.CalendarFetcher
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object TasksFetcher {

    const val PERMISSION_READ_TASKS_ORG = "org.tasks.permission.READ_TASKS"
    const val PERMISSION_READ_TASKS_ASTRID = "com.todoroo.astrid.READ"

    private val TASK_PROJECTION = arrayOf("title", "completed", "deleted", "dueDate", "_id")

    data class TaskData(val title: String, val dueMillis: Long, val completed: Boolean = false, val id: Long = -1L)

    private const val COMPLETED_VISIBLE_DAYS = 30L

    /** Stored inverse of the "Show completed tasks" switch; falls back to the former setting until first set. */
    internal fun hideCompleted(prefs: android.content.SharedPreferences): Boolean =
        prefs.getBoolean("hide_completed_tasks", !prefs.getBoolean("show_completed_tasks", false))

    internal fun styleTask(
        builder: android.text.SpannableStringBuilder,
        start: Int,
        end: Int,
        task: TaskData,
        color: Int,
        bold: Boolean
    ) {
        builder.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        val titleStart = end - task.title.length
        if (bold && titleStart < end) {
            builder.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                titleStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (task.completed && titleStart < end) {
            builder.setSpan(android.text.style.StrikethroughSpan(), titleStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    internal fun bindOverdueHeading(
        context: Context,
        views: RemoteViews,
        viewId: Int,
        collapsed: Boolean,
        textSizeSp: Float,
        color: WidgetColor
    ) {
        views.setTextViewText(viewId, context.getString(R.string.agenda_overdue_tasks))
        views.setTextViewCompoundDrawablesRelative(
            viewId, 0, 0, if (collapsed) R.drawable.ic_overdue_collapsed else R.drawable.ic_overdue_expanded, 0
        )
        views.setTextViewTextSize(viewId, android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        color.applyTextColor(views, viewId)
    }

    /** Open tasks, due ones first; null when Tasks.org could not be read (so "no tasks" is never claimed falsely). */
    fun fetchActiveTasks(
        context: Context,
        limit: Int,
        daysAhead: Int = 30,
        showOverdue: Boolean = true,
        showCompleted: Boolean = false,
        showUndated: Boolean = true
    ): List<TaskData>? {
        val tasks = mutableListOf<TaskData>()
        val taskUri = android.net.Uri.parse("content://org.tasks/tasks")
        val selection = if (showCompleted) "deleted=0" else "completed=0 AND deleted=0"
        val completedSince = LocalDate.now().minusDays(COMPLETED_VISIBLE_DAYS)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        try {
            context.contentResolver.query(taskUri, TASK_PROJECTION, selection, null, null)?.use { cursor ->
                val titleIdx = cursor.getColumnIndex("title")
                val compIdx = cursor.getColumnIndex("completed")
                val delIdx = cursor.getColumnIndex("deleted")
                val dueIdx = cursor.getColumnIndex("dueDate")
                val idIdx = cursor.getColumnIndex("_id")
                if (idIdx < 0) android.util.Log.w("TasksFetcher", "Tasks provider did not return task IDs")

                if (titleIdx == -1) return null

                while (cursor.moveToNext()) {
                    val completed = if (compIdx >= 0) cursor.getString(compIdx) else null
                    val deleted = if (delIdx >= 0) cursor.getString(delIdx) else null
                    val dueMillis = if (dueIdx >= 0) cursor.getLong(dueIdx) else 0L

                    val isCompleted = completed != null && completed != "0"
                    val isDeleted = deleted != null && deleted != "0"

                    if ((isCompleted && !showCompleted) || isDeleted) {
                        continue
                    }
                    // "completed" holds the completion time in epoch millis
                    if (isCompleted && cursor.getLong(compIdx) < completedSince) continue

                    val title = (cursor.getString(titleIdx) ?: context.getString(R.string.widget_no_title))
                        .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                    val id = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getLong(idIdx) else -1L
                    tasks.add(TaskData(title, dueMillis, isCompleted, id))
                }
            } ?: return null
        } catch (e: Exception) {
            android.util.Log.w("TasksFetcher", "Failed to read Tasks.org tasks", e)
            return null
        }
        // Sorted here, not by the provider: "dueDate ASC" puts undated tasks (dueDate 0) first,
        // so with many of them, overdue and due tasks fell off the list.
        val today = LocalDate.now()
        val rangeEnd = today.plusDays(daysAhead.toLong() + 1)
        return tasks.asSequence()
            .filter { task ->
                if (task.dueMillis <= 0) showUndated
                else {
                    val dueDate = Instant.ofEpochMilli(task.dueMillis).atZone(ZoneId.systemDefault()).toLocalDate()
                    (showOverdue && dueDate.isBefore(today)) || (!dueDate.isBefore(today) && dueDate.isBefore(rangeEnd))
                }
            }
            .sortedWith(compareBy({ it.dueMillis <= 0 }, { it.dueMillis }))
            .take(limit)
            .toList()
    }

    fun formatDueText(
        context: Context,
        dueMillis: Long,
        today: LocalDate = LocalDate.now(),
        showDayAbbr: Boolean = true,
        is24Hour: Boolean = false
    ): String {
        if (dueMillis <= 0L) return ""
        val dueDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(dueMillis), ZoneId.systemDefault())
        val isDateOnly = dueDateTime.toLocalTime() == java.time.LocalTime.MIDNIGHT
        val event = CalendarFetcher.EventInfo(
            id = 0L,
            title = "",
            begin = dueMillis,
            end = dueMillis,
            isLocal = true,
            isAllDay = isDateOnly,
            displayDate = dueDateTime.toLocalDate()
        )
        return CalendarFetcher.formatEventTimeText(context, event, today, showDayAbbr, is24Hour)
    }

    internal fun formatDueTime(dueMillis: Long, is24Hour: Boolean): String {
        if (dueMillis <= 0) return ""
        val due = LocalDateTime.ofInstant(Instant.ofEpochMilli(dueMillis), ZoneId.systemDefault())
        return if (due.toLocalTime() == java.time.LocalTime.MIDNIGHT) ""
        else due.format(CalendarFetcher.getFormatter(if (is24Hour) "H:mm" else "h:mm"))
    }

    fun formatDueSuffix(context: Context, dueMillis: Long): String {
        if (dueMillis <= 0) return ""
        val dueDate = LocalDateTime.ofInstant(Instant.ofEpochMilli(dueMillis), ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)

        return if (dueDate.isBefore(today)) {
            " (${context.getString(R.string.label_overdue)})"
        } else if (dueDate.isEqual(today)) {
            " (${context.getString(R.string.label_today)})"
        } else if (dueDate.isEqual(tomorrow)) {
            " (${context.getString(R.string.label_tomorrow)})"
        } else {
            val df = CalendarFetcher.getFormatter("MMM d")
            " (${dueDate.format(df)})"
        }
    }

    fun loadTasks(
        context: Context,
        views: RemoteViews,
        textSizeSp: Float,
        primaryColor: WidgetColor,
        secondaryColor: WidgetColor,
        prefs: android.content.SharedPreferences,
        appWidgetId: Int
    ) {
        val eventViews = listOf(
            R.id.text_task_1, R.id.text_task_2, R.id.text_task_3,
            R.id.text_task_4, R.id.text_task_5, R.id.text_task_6,
            R.id.text_task_7, R.id.text_task_8, R.id.text_task_9,
            R.id.text_task_10
        )

        val hasPerm = context.checkSelfPermission(PERMISSION_READ_TASKS_ORG) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(PERMISSION_READ_TASKS_ASTRID) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasPerm) {
            views.setViewVisibility(R.id.text_tasks_overdue_toggle, android.view.View.GONE)
            val permissionText = "• " + context.getString(R.string.widget_tap_grant_tasks)
            views.setTextViewText(eventViews[0], permissionText)
            val permissionRow = android.text.SpannableString(permissionText).apply {
                setSpan(com.leanbitlab.lwidget.AgendaTarget(AgendaRowsStore.SETTINGS), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.TASKS, permissionRow, secondaryColor.argb, textSizeSp)
            views.setViewVisibility(eventViews[0], android.view.View.VISIBLE)
            views.setTextViewTextSize(eventViews[0], android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)

            val settingsIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(context, 1002, settingsIntent, PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(eventViews[0], pendingIntent)

            for (j in 1 until eventViews.size) {
                views.setViewVisibility(eventViews[j], android.view.View.GONE)
            }
            return
        }

        val daysAhead = AgendaOptions.daysAhead(prefs, AgendaOptions.TASK_DAYS)
        val showOverdue = prefs.getBoolean("show_overdue_tasks", true)
        val tasks = fetchActiveTasks(
            context, Int.MAX_VALUE, daysAhead, showOverdue,
            !hideCompleted(prefs),
            prefs.getBoolean("show_undated_tasks", true)
        ) ?: run {
            views.setViewVisibility(R.id.text_tasks_overdue_toggle, android.view.View.GONE)
            for (viewId in eventViews) views.setViewVisibility(viewId, android.view.View.GONE)
            AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.TASKS, "", secondaryColor.argb, textSizeSp)
            return
        }

        val taskIntent = com.leanbitlab.lwidget.render.WidgetRenderer.getLaunchIntent(context, "org.tasks")
        val today = LocalDate.now()
        val overdueTasks = tasks.filter {
            it.dueMillis > 0 && Instant.ofEpochMilli(it.dueMillis).atZone(ZoneId.systemDefault()).toLocalDate().isBefore(today)
        }
        val hasOverdueSection = showOverdue && overdueTasks.isNotEmpty()
        val collapsed = prefs.getBoolean("overdue_tasks_collapsed", false)
        views.setViewVisibility(R.id.text_tasks_overdue_toggle, if (hasOverdueSection) android.view.View.VISIBLE else android.view.View.GONE)
        if (hasOverdueSection) {
            bindOverdueHeading(context, views, R.id.text_tasks_overdue_toggle, collapsed, textSizeSp, primaryColor)
            if (appWidgetId != android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
                val toggleIntent = Intent(context, com.leanbitlab.lwidget.AwidgetProvider::class.java).apply {
                    action = com.leanbitlab.lwidget.AwidgetProvider.ACTION_TOGGLE_OVERDUE_TASKS
                    data = android.net.Uri.parse("lwidget://widget/$appWidgetId/overdue_tasks")
                    putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    // A tap must not wait in the background broadcast queue
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                }
                views.setOnClickPendingIntent(
                    R.id.text_tasks_overdue_toggle,
                    PendingIntent.getBroadcast(context, appWidgetId + 13, toggleIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
            }
        }
        val tasksToShow = if (collapsed) tasks.filterNot { it in overdueTasks } else tasks
        if (tasks.isEmpty()) {
            // Same empty state as events, so the tasks page is never blank
            val emptyText = context.getString(R.string.widget_no_tasks)
            views.setTextViewText(eventViews[0], emptyText)
            AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.TASKS, emptyText, primaryColor.argb, textSizeSp)
            primaryColor.applyTextColor(views, eventViews[0])
            views.setTextViewTextSize(eventViews[0], android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            views.setViewVisibility(eventViews[0], android.view.View.VISIBLE)
            for (j in 1 until eventViews.size) views.setViewVisibility(eventViews[j], android.view.View.GONE)
            if (taskIntent != null) {
                views.setOnClickPendingIntent(eventViews[0], PendingIntent.getActivity(context, 1000, taskIntent, PendingIntent.FLAG_IMMUTABLE))
            }
            for (j in 1 until eventViews.size) {
                views.setViewVisibility(eventViews[j], android.view.View.GONE)
            }
            return
        }

        val accentColor = context.getColor(R.color.widget_outline)
        val showDayAbbr = prefs.getBoolean("show_day_abbr_in_events", true)
        val timeFormatIdx = prefs.getInt("time_format_idx", 0)
        val is24Hour = timeFormatIdx == 1 || (timeFormatIdx == 0 && android.text.format.DateFormat.is24HourFormat(context))
        val groupByDate = prefs.getBoolean("agenda_group_by_date", false)
        val noRepeatDate = prefs.getBoolean("agenda_no_repeat_date", false)
        var previousDate: LocalDate? = null
        val builder = android.text.SpannableStringBuilder()
        for (task in tasksToShow) {
            val dueText = formatDueText(context, task.dueMillis, LocalDate.now(), showDayAbbr, is24Hour)
            val dueDate = if (task.dueMillis > 0) {
                Instant.ofEpochMilli(task.dueMillis).atZone(ZoneId.systemDefault()).toLocalDate()
            } else null
            val dateChanged = dueDate != previousDate
            val dateLabel = dueDate?.let { date ->
                val labelEvent = CalendarFetcher.EventInfo(
                    0L,
                    "",
                    date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
                    date.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
                    true,
                    true,
                    date
                )
                CalendarFetcher.formatEventTimeText(context, labelEvent, LocalDate.now(), showDayAbbr, is24Hour)
            }.orEmpty()
            val dueTime = formatDueTime(task.dueMillis, is24Hour)
            val dateHeading = if (groupByDate && dueDate != null && dateChanged) "$dateLabel\n" else ""
            val line = when {
                groupByDate && dueDate != null && dueTime.isNotEmpty() -> "• $dueTime  ${task.title}"
                groupByDate || dueText.isEmpty() -> "• ${task.title}"
                noRepeatDate -> AgendaRowsStore.noRepeatLine(dateLabel, dueTime, task.title, dateChanged)
                else -> "• $dueText  ${task.title}"
            }
            val start = builder.length
            val fullText = dateHeading + line
            builder.append(fullText)
            val end = builder.length
            builder.setSpan(com.leanbitlab.lwidget.AgendaTarget(AgendaRowsStore.TASK, task.id),
                start + dateHeading.length, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            AgendaRowsStore.enlargeToday(builder, start + dateHeading.length, end,
                prefs.getBoolean("enlarge_today_agenda", false), dueDate == today)
            val bullet = builder.indexOf("•", start)
            if (bullet >= 0) builder.setSpan(ForegroundColorSpan(accentColor), bullet, bullet + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (dateHeading.isNotEmpty()) {
                builder.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + dateHeading.length - 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (dateHeading.isNotEmpty()) {
                builder.setSpan(ForegroundColorSpan(secondaryColor.argb), start, start + dateHeading.length - 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val red = dueDate != null && dueDate.isBefore(today) && prefs.getBoolean("overdue_tasks_red", false)
            val color = if (red) context.getColor(R.color.widget_overdue_task) else secondaryColor.argb
            styleTask(builder, start + dateHeading.length, end, task, color,
                !red && prefs.getBoolean("bold_tasks", false))
            builder.append('\n')
            if (dueDate != null) {
                previousDate = dueDate
            }
        }

        if (builder.isNotEmpty()) builder.delete(builder.length - 1, builder.length)
        AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.TASKS, builder, primaryColor.argb, textSizeSp)
        views.setTextViewText(eventViews[0], builder)
        primaryColor.applyTextColor(views, eventViews[0])
        views.setTextViewTextSize(eventViews[0], android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        views.setViewVisibility(eventViews[0], android.view.View.VISIBLE)
        for (j in 1 until eventViews.size) views.setViewVisibility(eventViews[j], android.view.View.GONE)
        if (taskIntent != null) {
            views.setOnClickPendingIntent(eventViews[0], PendingIntent.getActivity(context, 1000, taskIntent, PendingIntent.FLAG_IMMUTABLE))
        }
    }
}
