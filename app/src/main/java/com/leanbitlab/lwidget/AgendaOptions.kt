package com.leanbitlab.lwidget

import android.content.SharedPreferences

internal object AgendaOptions {
    const val LEGACY_DAYS = "agenda_days_ahead_idx"
    const val EVENT_DAYS = "events_days_ahead_idx"
    const val TASK_DAYS = "tasks_days_ahead_idx"
    val dayChoices = listOf(1, 7, 14, 30, 60, 90)

    fun daysIndex(prefs: SharedPreferences, key: String): Int =
        prefs.getInt(key, prefs.getInt(LEGACY_DAYS, 3)).takeIf { it in dayChoices.indices } ?: 3

    fun daysAhead(prefs: SharedPreferences, key: String): Int = dayChoices[daysIndex(prefs, key)]
}
