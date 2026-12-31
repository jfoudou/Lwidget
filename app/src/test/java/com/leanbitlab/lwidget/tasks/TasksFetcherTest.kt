package com.leanbitlab.lwidget.tasks

import android.content.Context
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import com.leanbitlab.lwidget.R
import com.leanbitlab.lwidget.render.WidgetColor

@RunWith(RobolectricTestRunner::class)
class TasksFetcherTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class TaskProvider : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ): Cursor {
            val due = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            return MatrixCursor(arrayOf("title", "completed", "deleted", "dueDate", "_id")).apply {
                addRow(arrayOf("Open", 0, 0, due, 1L))
                if (selection?.contains("completed=0") != true) {
                    val now = System.currentTimeMillis()
                    addRow(arrayOf("Done", now, 0, due, 2L))
                    addRow(arrayOf("Done long ago", now - 31L * 24 * 60 * 60 * 1000, 0, due, 4L))
                }
                addRow(arrayOf("Undated", 0, 0, 0L, 3L))
            }
        }
    }

    @Test
    fun completedAndUndatedTasksRespectOptions() {
        ShadowContentResolver.registerProviderInternal("org.tasks", TaskProvider())
        val hidden = TasksFetcher.fetchActiveTasks(context, 20, showCompleted = false, showUndated = false)!!
        assertEquals(listOf("Open"), hidden.map { it.title })

        val shown = TasksFetcher.fetchActiveTasks(context, 20, showCompleted = true, showUndated = true)!!
        assertEquals(listOf("Open", "Done", "Undated"), shown.map { it.title })
        assertEquals(listOf(1L, 2L, 3L), shown.map { it.id })
        assertEquals(true, shown[1].completed)
    }

    @Test
    fun overdueHeadingUsesDrawableInsteadOfEmoji() {
        for ((layout, id) in listOf(
            R.layout.widget_tasks_overdue to R.id.text_tasks_overdue_toggle,
            R.layout.widget_agenda_combined to R.id.text_agenda_overdue_toggle
        )) {
            for (collapsed in listOf(true, false)) {
                val views = android.widget.RemoteViews(context.packageName, layout)
                TasksFetcher.bindOverdueHeading(context, views, id, collapsed, 14f, WidgetColor(android.graphics.Color.WHITE))
                val root = views.apply(context, android.widget.FrameLayout(context))
                val heading = root.findViewById<android.widget.TextView>(id)
                assertEquals(context.getString(R.string.agenda_overdue_tasks), heading.text.toString())
                assertNotNull(heading.compoundDrawablesRelative[2])
                assertNull(heading.background)
            }
        }
    }

    @Test
    fun testUnreachableProviderIsNotReportedAsNoTasks() {
        // No org.tasks provider is registered, so query() returns null
        assertNull(TasksFetcher.fetchActiveTasks(context, 5))
    }

    @Test
    fun testFormatDueSuffixZeroOrNegative() {
        assertEquals("", TasksFetcher.formatDueSuffix(context, 0L))
        assertEquals("", TasksFetcher.formatDueSuffix(context, -1000L))
    }

    @Test
    fun testFormatDueSuffixOverdue() {
        val yesterday = LocalDate.now().minusDays(1)
        val millis = yesterday.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(" (Overdue)", TasksFetcher.formatDueSuffix(context, millis))
    }

    @Test
    fun testFormatDueSuffixToday() {
        val today = LocalDate.now()
        val millis = today.atTime(23, 59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(" (Today)", TasksFetcher.formatDueSuffix(context, millis))
    }

    @Test
    @Config(qualifiers = "ru")
    fun testFormatDueSuffixIsLocalized() {
        val today = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val tomorrow = LocalDate.now().plusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(" (Сегодня)", TasksFetcher.formatDueSuffix(context, today))
        assertEquals(" (Завтра)", TasksFetcher.formatDueSuffix(context, tomorrow))
    }

    @Test
    fun testFormatDueSuffixTomorrow() {
        val tomorrow = LocalDate.now().plusDays(1)
        val millis = tomorrow.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(" (Tomorrow)", TasksFetcher.formatDueSuffix(context, millis))
    }

    @Test
    fun testFormatDueSuffixFutureDate() {
        val future = LocalDate.now().plusDays(10)
        val millis = future.atTime(15, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val suffix = TasksFetcher.formatDueSuffix(context, millis)
        assert(suffix.startsWith(" (") && suffix.endsWith(")"))
    }
}
