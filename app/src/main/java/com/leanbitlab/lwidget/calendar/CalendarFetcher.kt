package com.leanbitlab.lwidget.calendar

import com.leanbitlab.lwidget.render.WidgetColor
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.widget.RemoteViews
import com.leanbitlab.lwidget.MainActivity
import com.leanbitlab.lwidget.R
import com.leanbitlab.lwidget.AgendaRowsStore
import com.leanbitlab.lwidget.AgendaPreviewText
import com.leanbitlab.lwidget.AgendaOptions
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object CalendarFetcher {

    data class EventInfo(
        val id: Long,
        val title: String,
        val begin: Long,
        val end: Long,
        val isLocal: Boolean,
        val isAllDay: Boolean = false,
        val displayDate: LocalDate? = null
    )

    private var cachedLocale: Locale? = null
    private val formatters = ConcurrentHashMap<String, java.time.format.DateTimeFormatter>()

    internal fun getFormatter(pattern: String): java.time.format.DateTimeFormatter {
        val currentLocale = Locale.getDefault()
        if (cachedLocale != currentLocale) {
            cachedLocale = currentLocale
            formatters.clear()
        }
        return formatters.getOrPut(pattern) {
            java.time.format.DateTimeFormatter.ofPattern(pattern, currentLocale)
        }
    }

    internal fun isEventRelevant(event: EventInfo, now: Long, today: LocalDate, showYesterday: Boolean = false): Boolean {
        if (showYesterday) {
            val yesterday = today.minusDays(1)
            val zone = if (event.isAllDay) ZoneOffset.UTC else ZoneId.systemDefault()
            val yesterdayStart = yesterday.atStartOfDay(zone).toInstant().toEpochMilli()
            val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
            if (event.begin < todayStart && event.end > yesterdayStart) return true
        }
        return if (event.isAllDay) {
            val eventDate = event.displayDate ?: Instant.ofEpochMilli(event.begin).atZone(ZoneOffset.UTC).toLocalDate()
            val eventEndDate = Instant.ofEpochMilli(event.end).atZone(ZoneOffset.UTC).toLocalDate()
            !eventDate.isBefore(today) || eventEndDate.isAfter(today)
        } else {
            event.end >= now
        }
    }

    internal fun isDisplayedToday(event: EventInfo, today: LocalDate): Boolean {
        event.displayDate?.let { return it == today }
        val zone = if (event.isAllDay) ZoneOffset.UTC else ZoneId.systemDefault()
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return event.begin < end && event.end > start
    }

    internal fun isPastEvent(event: EventInfo, today: LocalDate): Boolean {
        if (isDisplayedToday(event, today)) return false
        val zone = if (event.isAllDay) ZoneOffset.UTC else ZoneId.systemDefault()
        val date = event.displayDate ?: Instant.ofEpochMilli(event.begin).atZone(zone).toLocalDate()
        return date.isBefore(today)
    }

    internal fun displayTime(event: EventInfo, is24Hour: Boolean): String {
        if (event.isAllDay) return ""
        val zone = ZoneId.systemDefault()
        val begin = Instant.ofEpochMilli(event.begin).atZone(zone)
        val end = Instant.ofEpochMilli(event.end).atZone(zone)
        val lastDate = Instant.ofEpochMilli(maxOf(event.begin, event.end - 1)).atZone(zone).toLocalDate()
        val displayDate = event.displayDate ?: begin.toLocalDate()
        val time = when {
            displayDate == begin.toLocalDate() -> begin
            displayDate == lastDate && end.toLocalDate() == lastDate -> end
            else -> return ""
        }
        return time.format(getFormatter(if (is24Hour) "H:mm" else "h:mm"))
    }

    internal fun sortTime(event: EventInfo): java.time.LocalTime {
        if (event.isAllDay) return java.time.LocalTime.MIN
        val zone = ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(event.begin).atZone(zone)
        val end = Instant.ofEpochMilli(event.end).atZone(zone)
        val date = event.displayDate ?: start.toLocalDate()
        val lastDate = Instant.ofEpochMilli(maxOf(event.begin, event.end - 1)).atZone(zone).toLocalDate()
        return when {
            date == start.toLocalDate() -> start.toLocalTime()
            date == lastDate -> if (end.toLocalDate() == date) end.toLocalTime() else java.time.LocalTime.MAX
            else -> java.time.LocalTime.MIN
        }
    }

    internal fun formatEventTimeText(
        context: Context,
        event: EventInfo,
        today: LocalDate = LocalDate.now(),
        showDayAbbr: Boolean = true,
        is24Hour: Boolean = false
    ): String {
        val tomorrow = today.plusDays(1)
        val oneWeekLater = today.plusWeeks(1)

        val longDateFormatter = getFormatter("d MMM")
        val allDayNearFormatter = getFormatter("d/EEE")

        return if (event.isAllDay) {
            val eventDate = event.displayDate ?: Instant.ofEpochMilli(event.begin).atZone(ZoneOffset.UTC).toLocalDate()
            val eventEndDate = Instant.ofEpochMilli(event.end).atZone(ZoneOffset.UTC).toLocalDate()
            val isOngoingToday = eventDate.isEqual(today) ||
                (event.displayDate == null && eventDate.isBefore(today) && eventEndDate.isAfter(today))

            if (!showDayAbbr) {
                (if (event.displayDate == null && isOngoingToday) today else eventDate).format(longDateFormatter)
            } else if (isOngoingToday) {
                context.getString(R.string.label_today)
            } else if (eventDate.isEqual(today.minusDays(1))) {
                context.getString(R.string.label_yesterday)
            } else if (eventDate.isEqual(tomorrow)) {
                context.getString(R.string.label_tomorrow)
            } else if (eventDate.isAfter(today) && eventDate.isBefore(oneWeekLater)) {
                eventDate.format(allDayNearFormatter)
            } else {
                eventDate.format(longDateFormatter)
            }
        } else {
            val eventTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(event.begin), ZoneId.systemDefault())
            val eventDate = event.displayDate ?: eventTime.toLocalDate()
            val time = displayTime(event, is24Hour)
            if (time.isEmpty()) {
                val labelEvent = event.copy(
                    begin = eventDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                    end = eventDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                    isAllDay = true
                )
                return formatEventTimeText(context, labelEvent, today, showDayAbbr, is24Hour)
            }
            if (!showDayAbbr) {
                "${eventDate.format(longDateFormatter)} $time"
            } else if (eventDate.isEqual(today)) {
                context.getString(R.string.label_today_time, time)
            } else if (eventDate.isEqual(today.minusDays(1))) {
                "${context.getString(R.string.label_yesterday)} $time"
            } else if (eventDate.isEqual(tomorrow)) {
                context.getString(R.string.label_tomorrow_time, time)
            } else if (eventDate.isBefore(oneWeekLater)) {
                "${eventDate.format(getFormatter("EEE"))} $time"
            } else {
                "${eventDate.format(longDateFormatter)} $time"
            }
        }
    }

    fun fetchCalendarEvents(context: Context, prefs: SharedPreferences): List<EventInfo> {
        val syncedCalendarIds = mutableSetOf<Long>()
        val visibleCalendarIds = mutableSetOf<Long>()
        val allCalendarIds = mutableSetOf<Long>()

        context.contentResolver.query(
            android.provider.CalendarContract.Calendars.CONTENT_URI,
            arrayOf(
                android.provider.CalendarContract.Calendars._ID,
                android.provider.CalendarContract.Calendars.ACCOUNT_TYPE,
                android.provider.CalendarContract.Calendars.ACCOUNT_NAME,
                android.provider.CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                android.provider.CalendarContract.Calendars.VISIBLE
            ),
            null, null, null
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(android.provider.CalendarContract.Calendars._ID)
            val nameIdx = cursor.getColumnIndex(android.provider.CalendarContract.Calendars.ACCOUNT_NAME)
            val displayIdx = cursor.getColumnIndex(android.provider.CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val visibleIdx = cursor.getColumnIndex(android.provider.CalendarContract.Calendars.VISIBLE)
            while (cursor.moveToNext()) {
                val calId = cursor.getLong(idIdx)
                val accountName = cursor.getString(nameIdx) ?: ""
                val displayName = cursor.getString(displayIdx) ?: ""

                allCalendarIds.add(calId)
                if (visibleIdx < 0 || cursor.getInt(visibleIdx) == 1) visibleCalendarIds.add(calId)

                if (displayName.contains("holiday", ignoreCase = true) ||
                    accountName.contains("holiday", ignoreCase = true)) {
                    syncedCalendarIds.add(calId)
                }
            }
        }

        val selectedCalendarIds = if (prefs.getBoolean("visible_calendars_only", true)) visibleCalendarIds else allCalendarIds
        if (selectedCalendarIds.isEmpty()) return emptyList()

        val projection = arrayOf(
            android.provider.CalendarContract.Instances.EVENT_ID,
            android.provider.CalendarContract.Events.TITLE,
            android.provider.CalendarContract.Instances.BEGIN,
            android.provider.CalendarContract.Instances.END,
            android.provider.CalendarContract.Instances.CALENDAR_ID,
            android.provider.CalendarContract.Instances.ALL_DAY
        )

        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val showYesterday = prefs.getBoolean("show_yesterday_events", false)
        val firstDate = if (showYesterday) today.minusDays(1) else today
        val queryStart = minOf(
            firstDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            firstDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        )
        val daysAhead = AgendaOptions.daysAhead(prefs, AgendaOptions.EVENT_DAYS)
        val rangeEnd = today.plusDays(daysAhead.toLong() + 1)
        val endQuery = maxOf(
            rangeEnd.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            rangeEnd.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )

        val uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(queryStart.toString())
            .appendPath(endQuery.toString())
            .build()

        val idList = selectedCalendarIds.joinToString(",")
        val selection = "${android.provider.CalendarContract.Instances.END} >= ? AND ${android.provider.CalendarContract.Instances.CALENDAR_ID} IN ($idList)"
        val selectionArgs = arrayOf(queryStart.toString())
        val sortOrder = "${android.provider.CalendarContract.Instances.BEGIN} ASC"

        val events = mutableListOf<EventInfo>()

        context.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
            val eventIdIdx = cursor.getColumnIndex(android.provider.CalendarContract.Instances.EVENT_ID)
            val titleIdx = cursor.getColumnIndex(android.provider.CalendarContract.Events.TITLE)
            val beginIdx = cursor.getColumnIndex(android.provider.CalendarContract.Instances.BEGIN)
            val endIdx = cursor.getColumnIndex(android.provider.CalendarContract.Instances.END)
            val calIdIdx = cursor.getColumnIndex(android.provider.CalendarContract.Instances.CALENDAR_ID)
            val allDayIdx = cursor.getColumnIndex(android.provider.CalendarContract.Instances.ALL_DAY)

            while (cursor.moveToNext()) {
                val eventId = cursor.getLong(eventIdIdx)
                val title = (cursor.getString(titleIdx) ?: context.getString(R.string.widget_no_title))
                    .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                val begin = cursor.getLong(beginIdx)
                val end = cursor.getLong(endIdx)
                val calId = cursor.getLong(calIdIdx)
                val isLocal = !syncedCalendarIds.contains(calId)
                val isAllDay = allDayIdx >= 0 && cursor.getInt(allDayIdx) == 1
                val eventInfo = EventInfo(eventId, title, begin, end, isLocal, isAllDay)

                val startDate: LocalDate
                val endDateExclusive: LocalDate
                if (isAllDay) {
                    startDate = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                    endDateExclusive = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate()
                } else {
                    val zone = ZoneId.systemDefault()
                    startDate = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
                    endDateExclusive = Instant.ofEpochMilli(maxOf(begin, end - 1)).atZone(zone).toLocalDate().plusDays(1)
                }
                val showMultiday = prefs.getBoolean("show_multiday_events", false)
                val lastDate = endDateExclusive.minusDays(1)
                if (!showMultiday && lastDate.isAfter(startDate)) {
                    // Multiday event: only its first and last day, each shown all day.
                    listOf(startDate, lastDate).forEach { date ->
                        if (!date.isBefore(firstDate) && date.isBefore(rangeEnd)) {
                            events.add(eventInfo.copy(displayDate = date))
                        }
                    }
                    continue
                }
                if (!isEventRelevant(eventInfo, now, today, showYesterday)) {
                    continue
                }
                if (!startDate.isBefore(rangeEnd)) continue
                if (showMultiday) {
                    var date = if (startDate.isBefore(firstDate)) firstDate else startDate
                    while (date.isBefore(endDateExclusive) && date.isBefore(rangeEnd)) {
                        if (!date.isEqual(today) || isEventRelevant(eventInfo, now, today)) {
                            events.add(eventInfo.copy(displayDate = date))
                        }
                        date = date.plusDays(1)
                    }
                } else {
                    events.add(eventInfo)
                }
            }
        }
        return events.sortedWith(compareBy({ it.displayDate ?: Instant.ofEpochMilli(it.begin)
            .atZone(if (it.isAllDay) ZoneOffset.UTC else ZoneId.systemDefault()).toLocalDate() }, { sortTime(it) }, { it.begin }))
    }

    fun bindCalendarEvents(
        context: Context,
        views: RemoteViews,
        events: List<EventInfo>,
        textSizeSp: Float,
        primaryColor: WidgetColor,
        secondaryColor: WidgetColor,
        eventViews: List<Int>,
        prefs: SharedPreferences,
        appWidgetId: Int,
        preview: Boolean = false
    ) {
        val showDayAbbr = prefs.getBoolean("show_day_abbr_in_events", true)
        val timeFormatIdx = prefs.getInt("time_format_idx", 0)
        val is24Hour = timeFormatIdx == 1 || (timeFormatIdx == 0 && android.text.format.DateFormat.is24HourFormat(context))

        if (events.isEmpty()) {
            val emptyText = context.getString(R.string.widget_no_events_today)
            views.setTextViewText(eventViews[0], emptyText)
            AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.EVENTS, emptyText, secondaryColor.argb, textSizeSp)
            secondaryColor.applyTextColor(views, eventViews[0])
            views.setTextViewTextSize(eventViews[0], android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            views.setViewVisibility(eventViews[0], android.view.View.VISIBLE)

            val emptyIntent = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, com.leanbitlab.lwidget.AwidgetProvider::class.java).apply {
                    action = com.leanbitlab.lwidget.AwidgetProvider.ACTION_NOOP
                },
                PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(eventViews[0], emptyIntent)

            for (i in 1 until eventViews.size) {
                views.setViewVisibility(eventViews[i], android.view.View.GONE)
            }
            return
        }

        val today = LocalDate.now()
        val groupByDate = prefs.getBoolean("agenda_group_by_date", false)
        val noRepeatDate = prefs.getBoolean("agenda_no_repeat_date", false)
        var previousDate: LocalDate? = null
        val builder = android.text.SpannableStringBuilder()
        val accentColor = context.getColor(R.color.widget_outline)
        events.forEach { event ->
            val timeText = formatEventTimeText(context, event, today, showDayAbbr, is24Hour)
            val eventDate = event.displayDate ?: if (event.isAllDay) {
                Instant.ofEpochMilli(event.begin).atZone(ZoneOffset.UTC).toLocalDate()
            } else {
                Instant.ofEpochMilli(event.begin).atZone(ZoneId.systemDefault()).toLocalDate()
            }
            val dateLabelEvent = EventInfo(
                event.id,
                event.title,
                eventDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                eventDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                event.isLocal,
                true,
                eventDate
            )
            val dateLabel = formatEventTimeText(context, dateLabelEvent, today, showDayAbbr, is24Hour)
            val dateChanged = eventDate != previousDate
            val eventTimeText = displayTime(event, is24Hour)
            val dateText = if (groupByDate && dateChanged) "$dateLabel\n" else ""
            val line = when {
                groupByDate -> if (eventTimeText.isEmpty()) "• ${event.title}" else "• $eventTimeText  ${event.title}"
                noRepeatDate -> AgendaRowsStore.noRepeatLine(dateLabel, eventTimeText, event.title, dateChanged)
                else -> "• $timeText  ${event.title}"
            }
            val start = builder.length
            builder.append(dateText).append(line)
            val lineEnd = builder.length
            builder.setSpan(com.leanbitlab.lwidget.AgendaTarget(AgendaRowsStore.EVENT, event.id),
                start + dateText.length, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            AgendaRowsStore.enlargeToday(builder, start + dateText.length, lineEnd,
                prefs.getBoolean("enlarge_today_agenda", false), isDisplayedToday(event, today))
            val bullet = builder.indexOf("•", start)
            if (bullet >= 0) builder.setSpan(ForegroundColorSpan(accentColor), bullet, bullet + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (dateText.isNotEmpty()) {
                builder.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + dateText.length - 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            builder.setSpan(
                ForegroundColorSpan(if (event.isLocal && !isPastEvent(event, today)) primaryColor.argb else secondaryColor.argb),
                start,
                lineEnd,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            builder.append('\n')
            previousDate = eventDate
        }
        if (builder.isNotEmpty()) builder.delete(builder.length - 1, builder.length)
        AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.EVENTS, builder, primaryColor.argb, textSizeSp)
        views.setTextViewText(eventViews[0], if (preview) AgendaPreviewText.limit(builder) else builder)
        primaryColor.applyTextColor(views, eventViews[0])
        views.setTextViewTextSize(eventViews[0], android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        views.setViewVisibility(eventViews[0], android.view.View.VISIBLE)
        for (i in 1 until eventViews.size) views.setViewVisibility(eventViews[i], android.view.View.GONE)

        val firstEventIntent = Intent(Intent.ACTION_VIEW).apply {
            data = android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, events[0].id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        views.setOnClickPendingIntent(
            eventViews[0],
            PendingIntent.getActivity(context, events[0].id.toInt(), firstEventIntent, PendingIntent.FLAG_IMMUTABLE)
        )
    }

    fun loadCalendarEvents(
        context: Context,
        views: RemoteViews,
        textSizeSp: Float,
        primaryColor: WidgetColor,
        secondaryColor: WidgetColor,
        prefs: SharedPreferences,
        appWidgetId: Int = android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID,
        preview: Boolean = false
    ) {
        val eventViews = listOf(
            R.id.text_event_1, R.id.text_event_2, R.id.text_event_3,
            R.id.text_event_4, R.id.text_event_5, R.id.text_event_6,
            R.id.text_event_7, R.id.text_event_8, R.id.text_event_9,
            R.id.text_event_10
        )

        if (androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.READ_CALENDAR
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // Interactive permission prompt in widget
            views.setTextViewText(eventViews[0], "• " + context.getString(R.string.widget_tap_grant_calendar))
            AgendaRowsStore.save(
                context,
                appWidgetId,
                AgendaRowsStore.EVENTS,
                "• " + context.getString(R.string.widget_tap_grant_calendar),
                secondaryColor.argb,
                textSizeSp
            )
            secondaryColor.applyTextColor(views, eventViews[0])
            views.setTextViewTextSize(eventViews[0], android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            views.setViewVisibility(eventViews[0], android.view.View.VISIBLE)

            val settingsIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(context, 1001, settingsIntent, PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(eventViews[0], pendingIntent)

            for (i in 1 until eventViews.size) {
                views.setViewVisibility(eventViews[i], android.view.View.GONE)
            }
            return
        }

        try {
            val events = fetchCalendarEvents(context, prefs)
            bindCalendarEvents(
                context, views, events, textSizeSp, primaryColor, secondaryColor, eventViews, prefs, appWidgetId, preview
            )
        } catch (e: Exception) {
            android.util.Log.e("LWidget", "Error loading calendar events", e)
            AgendaRowsStore.save(context, appWidgetId, AgendaRowsStore.EVENTS, "", secondaryColor.argb, textSizeSp)
            for (viewId in eventViews) {
                views.setViewVisibility(viewId, android.view.View.GONE)
            }
        }
    }
}
