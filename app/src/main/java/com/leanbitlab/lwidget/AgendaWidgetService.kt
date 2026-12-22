package com.leanbitlab.lwidget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class AgendaWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        AgendaRowsFactory(applicationContext, intent)

    private class AgendaRowsFactory(
        private val context: android.content.Context,
        intent: Intent
    ) : RemoteViewsFactory {
        private val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        private val kind = intent.getStringExtra(EXTRA_KIND) ?: AgendaRowsStore.EVENTS
        @Volatile
        private var snapshot = AgendaRowsSnapshot(emptyList(), 14f)

        override fun onCreate() = Unit
        override fun onDataSetChanged() {
            snapshot = AgendaRowsStore.loadSnapshot(context, appWidgetId, kind)
        }
        override fun onDestroy() {
            snapshot = AgendaRowsSnapshot(emptyList(), 14f)
        }
        override fun getCount() = snapshot.rows.size
        override fun getViewAt(position: Int): RemoteViews? {
            val current = snapshot
            val row = current.rows.getOrNull(position) ?: return null
            val textSize = current.textSizeSp * row.sizeScale
            val firstTab = row.text.indexOf('\t')
            val secondTab = if (firstTab >= 0) row.text.indexOf('\t', firstTab + 1) else -1
            val first = if (secondTab >= 0) row.text.substring(0, firstTab) else ""
            val second = if (secondTab >= 0) row.text.substring(firstTab + 1, secondTab) else ""
            val aligned = secondTab >= 0 && (first == "•" || second == "•")
            val contentStart = if (aligned) secondTab + 1 else 0
            val views = RemoteViews(context.packageName, if (aligned) {
                R.layout.widget_agenda_aligned_row
            } else {
                R.layout.widget_agenda_row
            })
            fun styledText(value: String, offset: Int = 0) = android.text.SpannableString(value).apply {
                if (row.bold) setSpan(
                    android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    0, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                if (row.boldStart >= offset && row.boldEnd > row.boldStart && row.boldEnd <= offset + length) {
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        row.boldStart - offset, row.boldEnd - offset, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (row.strikeStart >= offset && row.strikeEnd > row.strikeStart && row.strikeEnd <= offset + length) {
                    setSpan(android.text.style.StrikethroughSpan(), row.strikeStart - offset, row.strikeEnd - offset,
                        android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (aligned) {
                views.setTextViewText(R.id.text_agenda_prefix_first, styledText(first))
                views.setTextViewText(R.id.text_agenda_prefix_second, styledText(second))
                views.setViewVisibility(R.id.text_agenda_prefix_first, if (second == "•") android.view.View.INVISIBLE else android.view.View.VISIBLE)
                for (id in intArrayOf(R.id.text_agenda_prefix_first, R.id.text_agenda_prefix_second)) {
                    views.setTextColor(id, row.color)
                    views.setTextViewTextSize(id, android.util.TypedValue.COMPLEX_UNIT_SP, textSize)
                }
            }
            views.setTextViewText(R.id.text_agenda_row, styledText(row.text.substring(contentStart), contentStart))
            views.setTextColor(R.id.text_agenda_row, row.color)
            val click = Intent().apply {
                putExtra(AgendaOpenActivity.EXTRA_TARGET, row.targetType)
                putExtra(AgendaOpenActivity.EXTRA_ID, row.targetId)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            views.setOnClickFillInIntent(if (aligned) R.id.agenda_aligned_row else R.id.text_agenda_row, click)
            views.setTextViewTextSize(R.id.text_agenda_row, android.util.TypedValue.COMPLEX_UNIT_SP, textSize)
            return views
        }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 2
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = true
    }

    companion object {
        const val EXTRA_KIND = "agenda_kind"
    }
}
