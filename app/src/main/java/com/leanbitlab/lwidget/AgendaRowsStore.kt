package com.leanbitlab.lwidget

import android.content.Context
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import org.json.JSONArray
import org.json.JSONObject

internal data class AgendaRow(
    val text: String,
    val color: Int,
    val bold: Boolean,
    val strikeStart: Int = -1,
    val strikeEnd: Int = -1,
    val boldStart: Int = -1,
    val boldEnd: Int = -1,
    val targetType: String? = null,
    val targetId: Long = -1L,
    val sizeScale: Float = 1f
)

internal data class AgendaRowsSnapshot(val rows: List<AgendaRow>, val textSizeSp: Float)
internal data class AgendaTarget(val type: String, val id: Long = -1L)

internal object AgendaPreviewText {
    fun limit(text: CharSequence, maxLines: Int = 10): CharSequence {
        val source = text.toString()
        val lineCount = if (source.isEmpty()) 0 else
            source.count { it == '\n' } + if (source.endsWith('\n')) 0 else 1
        if (lineCount <= maxLines || maxLines < 2) return text

        var cut = -1
        repeat(maxLines - 1) { cut = source.indexOf('\n', cut + 1) }
        if (cut < 0) return text
        return android.text.SpannableStringBuilder(text.subSequence(0, cut + 1)).append("…")
    }
}

internal object AgendaRowsStore {
    const val EVENTS = "events"
    const val TASKS = "tasks"
    const val COMBINED = "combined"
    const val EVENT = "event"
    const val TASK = "task"
    const val SETTINGS = "settings"

    const val TODAY_SCALE = 1.25f

    fun enlargeToday(text: android.text.Spannable, start: Int, end: Int, enabled: Boolean, isToday: Boolean, scale: Float = TODAY_SCALE) {
        if (enabled && isToday && end > start) {
            text.setSpan(RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun noRepeatLine(date: String, time: String, title: String, showDate: Boolean): String {
        val content = if (time.isEmpty()) title else "$time $title"
        return if (showDate) "•\t$date\t$content" else "$date\t•\t$content"
    }

    private fun preferences(context: Context, appWidgetId: Int) = context.getSharedPreferences(
        if (appWidgetId == android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
            "com.leanbitlab.lwidget.PREFS"
        } else {
            "com.leanbitlab.lwidget.PREFS_$appWidgetId"
        },
        Context.MODE_PRIVATE
    )

    fun save(
        context: Context,
        appWidgetId: Int,
        kind: String,
        text: CharSequence,
        defaultColor: Int,
        textSizeSp: Float
    ) {
        val rows = JSONArray()
        val spanned = text as? Spanned
        val value = text.toString()
        var lineStart = 0
        while (lineStart <= value.length) {
            val lineEnd = value.indexOf('\n', lineStart).let { if (it < 0) value.length else it }
            val line = value.substring(lineStart, lineEnd)
            if (line.isNotEmpty()) {
                var color = defaultColor
                var bold = false
                var boldStart = -1
                var boldEnd = -1
                var strikeStart = -1
                var strikeEnd = -1
                var sizeScale = 1f
                val target = spanned?.getSpans(lineStart, lineEnd, AgendaTarget::class.java)?.firstOrNull()
                if (spanned != null && lineEnd > lineStart) {
                    spanned.getSpans(lineStart, lineEnd, ForegroundColorSpan::class.java)
                        .firstOrNull { spanned.getSpanEnd(it) - spanned.getSpanStart(it) > 1 }
                        ?.let { color = it.foregroundColor }
                    spanned.getSpans(lineStart, lineEnd, StyleSpan::class.java)
                        .firstOrNull { it.style and Typeface.BOLD != 0 }?.let {
                            boldStart = (spanned.getSpanStart(it) - lineStart).coerceAtLeast(0)
                            boldEnd = (spanned.getSpanEnd(it) - lineStart).coerceAtMost(line.length)
                            bold = boldStart == 0 && boldEnd == line.length
                            if (bold) {
                                boldStart = -1
                                boldEnd = -1
                            }
                        }
                    spanned.getSpans(lineStart, lineEnd, android.text.style.StrikethroughSpan::class.java)
                        .firstOrNull()?.let {
                            strikeStart = (spanned.getSpanStart(it) - lineStart).coerceAtLeast(0)
                            strikeEnd = (spanned.getSpanEnd(it) - lineStart).coerceAtMost(line.length)
                        }
                    spanned.getSpans(lineStart, lineEnd, RelativeSizeSpan::class.java)
                        .firstOrNull { spanned.getSpanStart(it) <= lineStart && spanned.getSpanEnd(it) >= lineEnd }
                        ?.let { sizeScale = it.sizeChange }
                }
                rows.put(JSONObject().put("text", line).put("color", color).put("bold", bold)
                    .put("strikeStart", strikeStart).put("strikeEnd", strikeEnd)
                    .put("boldStart", boldStart).put("boldEnd", boldEnd)
                    .put("targetType", target?.type).put("targetId", target?.id ?: -1L)
                    .put("sizeScale", sizeScale.toDouble()))
            }
            if (lineEnd == value.length) break
            lineStart = lineEnd + 1
        }
        preferences(context, appWidgetId).edit()
            .putString("agenda_rows_$kind", rows.toString())
            .putFloat("agenda_text_size_$kind", textSizeSp)
            .apply()
    }

    fun load(context: Context, appWidgetId: Int, kind: String): List<AgendaRow> =
        loadSnapshot(context, appWidgetId, kind).rows

    fun loadSnapshot(context: Context, appWidgetId: Int, kind: String): AgendaRowsSnapshot {
        val saved = preferences(context, appWidgetId).all
        val encoded = saved["agenda_rows_$kind"] as String?
        val json = if (encoded == null) JSONArray() else JSONArray(encoded)
        val rows = List(json.length()) { index ->
            val row = json.getJSONObject(index)
            AgendaRow(
                row.getString("text"), row.getInt("color"), row.getBoolean("bold"),
                row.optInt("strikeStart", -1), row.optInt("strikeEnd", -1),
                row.optInt("boldStart", -1), row.optInt("boldEnd", -1),
                row.optString("targetType", "").ifEmpty { null }, row.optLong("targetId", -1L),
                row.optDouble("sizeScale", 1.0).toFloat()
            )
        }
        return AgendaRowsSnapshot(rows, saved["agenda_text_size_$kind"] as Float? ?: 14f)
    }
}
