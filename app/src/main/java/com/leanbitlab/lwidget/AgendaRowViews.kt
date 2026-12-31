package com.leanbitlab.lwidget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.text.Spannable
import android.text.SpannableString
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

/** Builds the same row RemoteViews for the launcher adapter and the settings preview. */
internal object AgendaRowViews {
    fun create(context: Context, row: AgendaRow, textSizeSp: Float, appWidgetId: Int): RemoteViews {
        val textSize = textSizeSp * row.sizeScale
        val firstTab = row.text.indexOf('\t')
        val secondTab = if (firstTab >= 0) row.text.indexOf('\t', firstTab + 1) else -1
        val first = if (secondTab >= 0) row.text.substring(0, firstTab) else ""
        val second = if (secondTab >= 0) row.text.substring(firstTab + 1, secondTab) else ""
        val bulletMarker = AgendaRowsStore.noRepeatLine("", "", "", showDate = true).substringBefore('\t')
        val firstIsBullet = first == bulletMarker
        val secondIsBullet = second == bulletMarker
        val aligned = secondTab >= 0 && (firstIsBullet || secondIsBullet)
        val contentStart = if (aligned) secondTab + 1 else 0
        val views = RemoteViews(context.packageName, if (aligned) {
            R.layout.widget_agenda_aligned_row
        } else {
            R.layout.widget_agenda_row
        })

        fun styledText(value: String, offset: Int = 0) = SpannableString(value).apply {
            if (row.bold) setSpan(StyleSpan(Typeface.BOLD), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (row.boldStart >= offset && row.boldEnd > row.boldStart && row.boldEnd <= offset + length) {
                setSpan(StyleSpan(Typeface.BOLD), row.boldStart - offset, row.boldEnd - offset,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (row.strikeStart >= offset && row.strikeEnd > row.strikeStart && row.strikeEnd <= offset + length) {
                setSpan(StrikethroughSpan(), row.strikeStart - offset, row.strikeEnd - offset,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        if (aligned) {
            views.setTextViewText(R.id.text_agenda_prefix_first, styledText(first))
            views.setTextViewText(R.id.text_agenda_prefix_second, styledText(second))
            views.setViewVisibility(R.id.text_agenda_prefix_first,
                if (secondIsBullet) View.INVISIBLE else View.VISIBLE)
            for (id in intArrayOf(R.id.text_agenda_prefix_first, R.id.text_agenda_prefix_second)) {
                views.setTextColor(id, row.color)
                views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, textSize)
            }
        }
        views.setTextViewText(R.id.text_agenda_row, styledText(row.text.substring(contentStart), contentStart))
        views.setTextColor(R.id.text_agenda_row, row.color)
        views.setTextViewTextSize(R.id.text_agenda_row, TypedValue.COMPLEX_UNIT_SP, textSize)

        val click = Intent().apply {
            putExtra(AgendaOpenActivity.EXTRA_TARGET, row.targetType)
            putExtra(AgendaOpenActivity.EXTRA_ID, row.targetId)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        views.setOnClickFillInIntent(if (aligned) R.id.agenda_aligned_row else R.id.text_agenda_row, click)
        return views
    }
}
