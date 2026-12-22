package com.leanbitlab.lwidget

import androidx.test.core.app.ApplicationProvider
import com.leanbitlab.lwidget.calendar.CalendarFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
class AwidgetCalendarEventsTest {

    @Test
    fun dateWithoutDayAbbreviationIncludesMonthForAllDates() {
        val today = LocalDate.of(2026, 12, 12)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (offset in -1L..8L) {
            val date = today.plusDays(offset)
            val start = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val allDay = CalendarFetcher.EventInfo(1, "Event", start, start + 86400000, true, true)
            assertEquals(date.format(CalendarFetcher.getFormatter("d MMM")),
                CalendarFetcher.formatEventTimeText(context, allDay, today, false))
            val timedStart = date.atTime(15, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val timed = allDay.copy(begin = timedStart, end = timedStart + 3600000, isAllDay = false)
            assertEquals("${date.format(CalendarFetcher.getFormatter("d MMM"))} 15:30",
                CalendarFetcher.formatEventTimeText(context, timed, today, false, true))
        }
    }

    @Test
    fun yesterdayOptionIncludesOverlappingEventsButNotOlderOrEndedToday() {
        val today = LocalDate.of(2026, 12, 12)
        val zone = ZoneId.systemDefault()
        fun time(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val now = time(today, 15)
        val yesterday = today.minusDays(1)
        val event = CalendarFetcher.EventInfo(1, "Event", time(yesterday, 10), time(yesterday, 11), true)
        assertFalse(CalendarFetcher.isEventRelevant(event, now, today))
        assertTrue(CalendarFetcher.isEventRelevant(event, now, today, true))
        assertFalse(CalendarFetcher.isEventRelevant(event.copy(begin = time(yesterday.minusDays(1), 10),
            end = time(yesterday, 0)), now, today, true))
        assertFalse(CalendarFetcher.isEventRelevant(event.copy(begin = time(today, 10),
            end = time(today, 11)), now, today, true))
        val start = yesterday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val end = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertTrue(CalendarFetcher.isEventRelevant(event.copy(begin = start, end = end, isAllDay = true), now, today, true))
    }

    @Test
    fun yesterdayOccurrenceOfOngoingAllDayEventIsNotLabeledToday() {
        val today = LocalDate.of(2026, 12, 12)
        val yesterday = today.minusDays(1)
        val begin = yesterday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val event = CalendarFetcher.EventInfo(1, "Event", begin, end, true, true, yesterday)
        assertEquals("Yesterday",
            CalendarFetcher.formatEventTimeText(ApplicationProvider.getApplicationContext(), event, today, true))
    }

    @Test
    fun yesterdayLabelHonorsDayAbbreviationSettingForTimedAndAllDay() {
        val today = LocalDate.of(2026, 12, 12)
        val yesterday = today.minusDays(1)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val allDayStart = yesterday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val allDay = CalendarFetcher.EventInfo(1, "Event", allDayStart, allDayStart + 86400000, true, true)
        val timedStart = yesterday.atTime(15, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val timed = allDay.copy(begin = timedStart, end = timedStart + 3600000, isAllDay = false)
        assertEquals("Yesterday", CalendarFetcher.formatEventTimeText(context, allDay, today, true))
        assertEquals("Yesterday 15:30", CalendarFetcher.formatEventTimeText(context, timed, today, true, true))
        val date = yesterday.format(CalendarFetcher.getFormatter("d MMM"))
        assertEquals(date, CalendarFetcher.formatEventTimeText(context, allDay, today, false))
        assertEquals("$date 15:30", CalendarFetcher.formatEventTimeText(context, timed, today, false, true))
    }

    @Test
    fun todayDetectionAccountsForMultidayOccurrences() {
        val today = LocalDate.of(2026, 12, 12)
        val begin = today.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val end = today.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val event = CalendarFetcher.EventInfo(1, "Event", begin, end, true, true)
        assertTrue(CalendarFetcher.isDisplayedToday(event, today))
        assertTrue(CalendarFetcher.isDisplayedToday(event.copy(displayDate = today), today))
        assertFalse(CalendarFetcher.isDisplayedToday(event.copy(displayDate = today.minusDays(1)), today))
        assertFalse(CalendarFetcher.isDisplayedToday(event.copy(end = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()), today))
    }

    @Test
    fun multidaySortTimeHandlesContinuationsMidnightAndSingleDayEvents() {
        val first = LocalDate.of(2026, 12, 12)
        val zone = ZoneId.systemDefault()
        fun millis(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val event = CalendarFetcher.EventInfo(1, "Trip", millis(first, 12), millis(first.plusDays(3), 19), true)
        assertEquals(java.time.LocalTime.of(12, 0), CalendarFetcher.sortTime(event.copy(displayDate = first)))
        assertEquals(java.time.LocalTime.MIN, CalendarFetcher.sortTime(event.copy(displayDate = first.plusDays(1))))
        assertEquals(java.time.LocalTime.of(19, 0), CalendarFetcher.sortTime(event.copy(displayDate = first.plusDays(3))))
        val midnight = event.copy(end = millis(first.plusDays(3), 0), displayDate = first.plusDays(2))
        assertEquals(java.time.LocalTime.MAX, CalendarFetcher.sortTime(midnight))
        val singleDay = event.copy(end = millis(first, 20), displayDate = first)
        assertEquals(java.time.LocalTime.of(12, 0), CalendarFetcher.sortTime(singleDay))
    }

    @Test
    fun multidayTimedEventShowsOnlyItsStartAndEndTimes() {
        val first = LocalDate.of(2026, 9, 15)
        val last = first.plusDays(2)
        val start = first.atTime(9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val end = last.atTime(17, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val event = CalendarFetcher.EventInfo(1, "Trip", start, end, true)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        assertEquals("9:30", CalendarFetcher.displayTime(event.copy(displayDate = first), false))
        assertEquals("", CalendarFetcher.displayTime(event.copy(displayDate = first.plusDays(1)), false))
        assertEquals("5:15", CalendarFetcher.displayTime(event.copy(displayDate = last), false))
        assertEquals("Today", CalendarFetcher.formatEventTimeText(context, event.copy(displayDate = first.plusDays(1)), first.plusDays(1)))
        assertEquals("Today 5:15", CalendarFetcher.formatEventTimeText(context, event.copy(displayDate = last), last))
        val midnightEnd = last.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("", CalendarFetcher.displayTime(event.copy(end = midnightEnd, displayDate = last.minusDays(1)), false))
    }

    @Test
    fun testAllDayEventInNegativeTimezoneShowsCorrectDate() {
        val originalTz = TimeZone.getDefault()
        try {
            // Simulate New York (UTC-4 in daylight saving)
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))

            val targetDate = LocalDate.of(2026, 9, 15)
            // Android stores all-day events at midnight UTC
            val beginUtcMillis = targetDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val endUtcMillis = targetDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

            val event = CalendarFetcher.EventInfo(
                id = 1L,
                title = "Conference",
                begin = beginUtcMillis,
                end = endUtcMillis,
                isLocal = true,
                isAllDay = true
            )

            // 1. On the day of the event (Sept 15), it must show "Today"
            val textToday = CalendarFetcher.formatEventTimeText(
                context = ApplicationProvider.getApplicationContext(),
                event = event,
                today = LocalDate.of(2026, 9, 15),
                showDayAbbr = true
            )
            assertEquals("Today", textToday)

            // 2. On the day before the event (Sept 14), it must show "Tomorrow"
            val textTomorrow = CalendarFetcher.formatEventTimeText(
                context = ApplicationProvider.getApplicationContext(),
                event = event,
                today = LocalDate.of(2026, 9, 14),
                showDayAbbr = true
            )
            assertEquals("Tomorrow", textTomorrow)

            // 3. Five days before the event (Sept 10), it must show the day ("15/Tue")
            val textNear = CalendarFetcher.formatEventTimeText(
                context = ApplicationProvider.getApplicationContext(),
                event = event,
                today = LocalDate.of(2026, 9, 10),
                showDayAbbr = true
            )
            assertEquals("15/Tue", textNear)
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    @Test
    fun testAllDayEventInPositiveTimezoneShowsCorrectDate() {
        val originalTz = TimeZone.getDefault()
        try {
            // Simulate Tokyo (UTC+9)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))

            val targetDate = LocalDate.of(2026, 9, 15)
            val beginUtcMillis = targetDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val endUtcMillis = targetDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

            val event = CalendarFetcher.EventInfo(
                id = 2L,
                title = "National Holiday",
                begin = beginUtcMillis,
                end = endUtcMillis,
                isLocal = true,
                isAllDay = true
            )

            val textToday = CalendarFetcher.formatEventTimeText(
                context = ApplicationProvider.getApplicationContext(),
                event = event,
                today = LocalDate.of(2026, 9, 15),
                showDayAbbr = true
            )
            assertEquals("Today", textToday)

            val textTomorrow = CalendarFetcher.formatEventTimeText(
                context = ApplicationProvider.getApplicationContext(),
                event = event,
                today = LocalDate.of(2026, 9, 14),
                showDayAbbr = true
            )
            assertEquals("Tomorrow", textTomorrow)
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    @Test
    fun testOngoingMultiDayAllDayEvent() {
        val startDate = LocalDate.of(2026, 9, 14)
        val endDate = LocalDate.of(2026, 9, 18)
        val beginUtc = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val endUtc = endDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        val event = CalendarFetcher.EventInfo(
            id = 3L,
            title = "Vacation",
            begin = beginUtc,
            end = endUtc,
            isLocal = true,
            isAllDay = true
        )

        // On Sept 15, event is ongoing: should show "Today"
        val textMidway = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = event,
            today = LocalDate.of(2026, 9, 15)
        )
        assertEquals("Today", textMidway)

        // Relevance check
        assertTrue(CalendarFetcher.isEventRelevant(event, System.currentTimeMillis(), LocalDate.of(2026, 9, 15)))
        assertTrue(CalendarFetcher.isEventRelevant(event, System.currentTimeMillis(), LocalDate.of(2026, 9, 17)))
        assertFalse(CalendarFetcher.isEventRelevant(event, System.currentTimeMillis(), LocalDate.of(2026, 9, 18)))
    }

    @Test
    fun testEventRelevanceFiltering() {
        val today = LocalDate.of(2026, 9, 15)
        val now = today.atTime(21, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() // 9 PM local

        // 1. Single-day all day event for today
        val todayAllDay = CalendarFetcher.EventInfo(
            id = 10L,
            title = "Today All-Day",
            begin = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            end = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            isLocal = true,
            isAllDay = true
        )
        assertTrue("Today's all day event must remain relevant even at 9 PM local",
            CalendarFetcher.isEventRelevant(todayAllDay, now, today))

        // 2. Single-day all day event for yesterday
        val yesterday = today.minusDays(1)
        val yesterdayAllDay = CalendarFetcher.EventInfo(
            id = 11L,
            title = "Yesterday All-Day",
            begin = yesterday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            end = yesterday.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            isLocal = true,
            isAllDay = true
        )
        assertFalse("Yesterday's all day event must not be relevant today",
            CalendarFetcher.isEventRelevant(yesterdayAllDay, now, today))

        // 3. Timed event that already ended
        val endedTimed = CalendarFetcher.EventInfo(
            id = 12L,
            title = "Lunch Meeting",
            begin = now - 3600_000 * 2,
            end = now - 3600_000,
            isLocal = true,
            isAllDay = false
        )
        assertFalse("Past timed event must not be relevant",
            CalendarFetcher.isEventRelevant(endedTimed, now, today))

        // 4. Timed event in progress
        val currentTimed = CalendarFetcher.EventInfo(
            id = 13L,
            title = "Ongoing Meeting",
            begin = now - 1800_000,
            end = now + 1800_000,
            isLocal = true,
            isAllDay = false
        )
        assertTrue("Active timed event must be relevant",
            CalendarFetcher.isEventRelevant(currentTimed, now, today))
    }

    @Test
    fun testEventTimeFormattingIn12HourAnd24HourModes() {
        val today = LocalDate.of(2026, 9, 15) // Tuesday
        // 19:30 local time (7:30 PM)
        val eveningTime = today.atTime(19, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val eveningEvent = CalendarFetcher.EventInfo(
            id = 20L,
            title = "Dinner",
            begin = eveningTime,
            end = eveningTime + 3600_000,
            isLocal = true,
            isAllDay = false
        )

        // 12-hour mode
        val text12h = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = eveningEvent,
            today = today,
            showDayAbbr = true,
            is24Hour = false
        )
        assertEquals("Today 7:30", text12h)

        // 24-hour mode
        val text24h = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = eveningEvent,
            today = today,
            showDayAbbr = true,
            is24Hour = true
        )
        assertEquals("Today 19:30", text24h)

        // Tomorrow in 24-hour mode
        val tomorrow = today.minusDays(1)
        val textTomorrow24h = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = eveningEvent,
            today = tomorrow,
            showDayAbbr = true,
            is24Hour = true
        )
        assertEquals("Tomorrow 19:30", textTomorrow24h)

        // Near future (within 1 week) with day abbreviation in 24-hour mode
        val threeDaysEarlier = today.minusDays(3) // Saturday
        val textNear24h = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = eveningEvent,
            today = threeDaysEarlier,
            showDayAbbr = true,
            is24Hour = true
        )
        assertEquals("Tue 19:30", textNear24h)

        // Midnight check (00:15)
        val midnightTime = today.atTime(0, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val midnightEvent = CalendarFetcher.EventInfo(
            id = 21L,
            title = "Midnight Call",
            begin = midnightTime,
            end = midnightTime + 1800_000,
            isLocal = true,
            isAllDay = false
        )
        val midnight12h = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = midnightEvent,
            today = today,
            showDayAbbr = true,
            is24Hour = false
        )
        assertEquals("Today 12:15", midnight12h)

        val midnight24h = CalendarFetcher.formatEventTimeText(
            context = ApplicationProvider.getApplicationContext(),
            event = midnightEvent,
            today = today,
            showDayAbbr = true,
            is24Hour = true
        )
        assertEquals("Today 0:15", midnight24h)
    }
}
