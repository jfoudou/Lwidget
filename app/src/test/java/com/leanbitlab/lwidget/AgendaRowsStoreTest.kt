package com.leanbitlab.lwidget

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric

@RunWith(RobolectricTestRunner::class)
class AgendaRowsStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val widgetId = 42

    @Before
    fun setUp() {
        context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$widgetId", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun savesEachLineWithItsTextColorAndHeadingStyle() {
        val text = SpannableStringBuilder("Heading\n• task")
        text.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(ForegroundColorSpan(Color.GRAY), 8, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.COMBINED, text, Color.BLACK, 15f)

        assertEquals(
            listOf(
                AgendaRow("Heading", Color.BLACK, true),
                AgendaRow("• task", Color.GRAY, false)
            ),
            AgendaRowsStore.load(context, widgetId, AgendaRowsStore.COMBINED)
        )
        assertEquals(
            15f,
            context.getSharedPreferences("com.leanbitlab.lwidget.PREFS_$widgetId", Context.MODE_PRIVATE)
                .getFloat("agenda_text_size_${AgendaRowsStore.COMBINED}", 0f)
        )
    }

    @Test
    fun distinctTargetsSurviveDuplicateTitlesAndHeading() {
        val text = SpannableStringBuilder("Date\n• Same\n• Same\n• Same")
        val first = text.indexOf("•")
        val second = text.indexOf("•", first + 1)
        val third = text.indexOf("•", second + 1)
        text.setSpan(AgendaTarget(AgendaRowsStore.EVENT, 10), first, second - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(AgendaTarget(AgendaRowsStore.EVENT, 11), second, third - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(AgendaTarget(AgendaRowsStore.TASK, 12), third, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.COMBINED, text, Color.BLACK, 15f)
        val rows = AgendaRowsStore.load(context, widgetId, AgendaRowsStore.COMBINED)
        assertEquals(listOf(null, AgendaRowsStore.EVENT, AgendaRowsStore.EVENT, AgendaRowsStore.TASK), rows.map { it.targetType })
        assertEquals(listOf(-1L, 10L, 11L, 12L), rows.map { it.targetId })
    }

    @Test
    fun itemTargetsOpenTheirOwnEventOrTask() {
        for ((type, id, uri) in listOf(
            Triple(AgendaRowsStore.EVENT, 10L, "content://com.android.calendar/events/10"),
            Triple(AgendaRowsStore.TASK, 12L, "content://org.tasks/tasks/12")
        )) {
            val activity = Robolectric.buildActivity(AgendaOpenActivity::class.java, Intent(context, AgendaOpenActivity::class.java)
                .putExtra(AgendaOpenActivity.EXTRA_TARGET, type)
                .putExtra(AgendaOpenActivity.EXTRA_ID, id)).get()
            val target = activity.targetIntent()!!
            assertEquals(Intent.ACTION_VIEW, target.action)
            assertEquals(uri, target.data.toString())
            if (type == AgendaRowsStore.TASK) assertEquals("org.tasks", target.`package`)
        }
    }

    @Test
    fun preservesStrikethroughInAlignedTaskContent() {
        val first = AgendaRowsStore.noRepeatLine("Today", "9:00", "First", true)
        val next = AgendaRowsStore.noRepeatLine("Today", "11:30", "Finished", false)
        assertEquals("•\tToday\t9:00 First", first)
        assertEquals("Today\t•\t11:30 Finished", next)
        val text = SpannableStringBuilder("$first\n$next")
        val titleStart = text.indexOf("Finished")
        text.setSpan(android.text.style.StrikethroughSpan(), titleStart, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.TASKS, text, Color.BLACK, 14f)
        val rows = AgendaRowsStore.load(context, widgetId, AgendaRowsStore.TASKS)

        assertEquals(rows[1].text.indexOf("Finished"), rows[1].strikeStart)
        assertEquals(rows[1].text.length, rows[1].strikeEnd)

        val service = Robolectric.buildService(AgendaWidgetService::class.java).create().get()
        val factory = service.onGetViewFactory(Intent().apply {
            putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AgendaWidgetService.EXTRA_KIND, AgendaRowsStore.TASKS)
        })
        factory.onDataSetChanged()
        val parent = android.widget.FrameLayout(context)
        val view = factory.getViewAt(1)!!.apply(context, parent)
            .findViewById<android.widget.TextView>(R.id.text_agenda_row)
        val span = view.text as Spanned
        assertEquals("11:30 Finished", span.toString())
        val strike = span.getSpans(0, span.length, android.text.style.StrikethroughSpan::class.java).single()
        assertEquals(span.toString().indexOf("Finished"), span.getSpanStart(strike))
        assertEquals(span.length, span.getSpanEnd(strike))
    }

    @Test
    fun longRowsRemainSingleLineAndUseConfiguredTextSize() {
        val text = "A long event ".repeat(50)
        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.EVENTS, text, Color.BLACK, 17f)
        val service = Robolectric.buildService(AgendaWidgetService::class.java).create().get()
        val factory = service.onGetViewFactory(Intent().apply {
            putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AgendaWidgetService.EXTRA_KIND, AgendaRowsStore.EVENTS)
        })
        factory.onDataSetChanged()
        val view = factory.getViewAt(0)!!.apply(context, android.widget.FrameLayout(context)) as android.widget.TextView
        assertEquals(1, view.maxLines)
        assertEquals(android.text.TextUtils.TruncateAt.END, view.ellipsize)
        assertEquals(android.widget.TextView.AUTO_SIZE_TEXT_TYPE_NONE, view.autoSizeTextType)
        assertEquals(17f * context.resources.displayMetrics.scaledDensity, view.textSize, 0.01f)
        val heightSpec = android.view.View.MeasureSpec.makeMeasureSpec(100, android.view.View.MeasureSpec.AT_MOST)
        val narrowWidth = 120
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(narrowWidth, android.view.View.MeasureSpec.EXACTLY), heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertTrue(view.paint.measureText(text) > view.width - view.paddingLeft - view.paddingRight)
        assertEquals(17f * context.resources.displayMetrics.scaledDensity, view.textSize, 0.01f)
        val wideWidth = view.paint.measureText(text).toInt() + 100
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(wideWidth, android.view.View.MeasureSpec.EXACTLY), heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertTrue(view.paint.measureText(text) < view.width - view.paddingLeft - view.paddingRight)
        assertEquals(17f * context.resources.displayMetrics.scaledDensity, view.textSize, 0.01f)
        assertEquals(text, view.text.toString())
    }

    @Test
    fun repeatedDatesKeepTheirLayoutSpaceAndAlignContent() {
        val text = listOf(
            AgendaRowsStore.noRepeatLine("X", "", "First", true),
            AgendaRowsStore.noRepeatLine("X", "12:00 PM", "Second", false),
            AgendaRowsStore.noRepeatLine("X", "", "Third", false),
            AgendaRowsStore.noRepeatLine("Longer date", "9:00", "Fourth", true),
            AgendaRowsStore.noRepeatLine("Longer date", "19:15", "Fifth", false)
        ).joinToString("\n")
        for (kind in listOf(AgendaRowsStore.EVENTS, AgendaRowsStore.TASKS, AgendaRowsStore.COMBINED)) {
            AgendaRowsStore.save(context, widgetId, kind, text, Color.BLACK, 20f)
            val service = Robolectric.buildService(AgendaWidgetService::class.java).create().get()
            val factory = service.onGetViewFactory(Intent().apply {
                putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                putExtra(AgendaWidgetService.EXTRA_KIND, kind)
            })
            factory.onDataSetChanged()
            val parent = android.widget.FrameLayout(context)
            val views = (0..4).map { index ->
                val parcel = android.os.Parcel.obtain()
                val remote = try {
                    factory.getViewAt(index)!!.writeToParcel(parcel, 0)
                    parcel.setDataPosition(0)
                    android.widget.RemoteViews.CREATOR.createFromParcel(parcel)
                } finally {
                    parcel.recycle()
                }
                val view = remote.apply(context, parent)
                view.measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(1000, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(100, android.view.View.MeasureSpec.AT_MOST)
                )
                view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                view
            }
            fun assertRow(index: Int, date: String, continuation: Boolean, content: String) {
                val view = views[index]
                val first = view.findViewById<android.widget.TextView>(R.id.text_agenda_prefix_first)
                val second = view.findViewById<android.widget.TextView>(R.id.text_agenda_prefix_second)
                val description = view.findViewById<android.widget.TextView>(R.id.text_agenda_row)
                assertEquals(if (continuation) date else "•", first.text.toString())
                assertEquals(if (continuation) "•" else date, second.text.toString())
                assertEquals(if (continuation) android.view.View.INVISIBLE else android.view.View.VISIBLE, first.visibility)
                assertEquals(android.view.View.VISIBLE, second.visibility)
                assertTrue(first.width > 0)
                assertEquals(content, description.text.toString())
                assertEquals(1, description.maxLines)
                assertEquals(android.text.TextUtils.TruncateAt.END, description.ellipsize)
                assertEquals(android.widget.TextView.AUTO_SIZE_TEXT_TYPE_NONE, description.autoSizeTextType)
            }
            assertRow(0, "X", false, "First")
            assertRow(1, "X", true, "12:00 PM Second")
            assertRow(2, "X", true, "Third")
            assertRow(3, "Longer date", false, "9:00 Fourth")
            assertRow(4, "Longer date", true, "19:15 Fifth")
            fun contentLeft(index: Int) = views[index].findViewById<android.view.View>(R.id.text_agenda_row).left
            assertEquals(contentLeft(0), contentLeft(1))
            assertEquals(contentLeft(0), contentLeft(2))
            assertEquals(contentLeft(3), contentLeft(4))
            val firstBullet = views[0].findViewById<android.view.View>(R.id.text_agenda_prefix_first)
            val nextBullet = views[1].findViewById<android.view.View>(R.id.text_agenda_prefix_second)
            assertEquals(firstBullet.width, nextBullet.width)
            assertEquals(firstBullet.paddingEnd, nextBullet.paddingEnd)
        }
    }

    @Test
    fun refreshKeepsRowsAndConfiguredSizeInTheSameSnapshot() {
        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.EVENTS, "First", Color.BLACK, 17f)
        val service = Robolectric.buildService(AgendaWidgetService::class.java).create().get()
        val factory = service.onGetViewFactory(Intent().apply {
            putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AgendaWidgetService.EXTRA_KIND, AgendaRowsStore.EVENTS)
        })
        factory.onDataSetChanged()
        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.EVENTS, "Second", Color.BLACK, 23f)
        val parent = android.widget.FrameLayout(context)
        fun row() = factory.getViewAt(0)!!.apply(context, parent) as android.widget.TextView
        assertEquals("First", row().text.toString())
        assertEquals(17f * context.resources.displayMetrics.scaledDensity, row().textSize, 0.01f)
        factory.onDataSetChanged()
        assertEquals("Second", row().text.toString())
        assertEquals(23f * context.resources.displayMetrics.scaledDensity, row().textSize, 0.01f)
    }

    @Test
    fun boldTaskTitleDoesNotBoldDateOrBulletInAlignedRows() {
        val line = AgendaRowsStore.noRepeatLine("Today", "9:00", "Task", false)
        val text = SpannableStringBuilder(line)
        val start = text.indexOf("Task")
        text.setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(android.text.style.StrikethroughSpan(), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        AgendaRowsStore.save(context, widgetId, AgendaRowsStore.TASKS, text, Color.BLACK, 14f)
        val service = Robolectric.buildService(AgendaWidgetService::class.java).create().get()
        val factory = service.onGetViewFactory(Intent().apply {
            putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AgendaWidgetService.EXTRA_KIND, AgendaRowsStore.TASKS)
        })
        factory.onDataSetChanged()
        val root = factory.getViewAt(0)!!.apply(context, android.widget.FrameLayout(context))
        val prefix = root.findViewById<android.widget.TextView>(R.id.text_agenda_prefix_first).text as Spanned
        assertTrue(prefix.getSpans(0, prefix.length, StyleSpan::class.java).isEmpty())
        val content = root.findViewById<android.widget.TextView>(R.id.text_agenda_row).text as Spanned
        val bold = content.getSpans(0, content.length, StyleSpan::class.java).single()
        val strike = content.getSpans(0, content.length, android.text.style.StrikethroughSpan::class.java).single()
        assertEquals(content.toString().indexOf("Task"), content.getSpanStart(bold))
        assertEquals(content.getSpanStart(bold), content.getSpanStart(strike))
        assertEquals(content.length, content.getSpanEnd(bold))
    }
}
