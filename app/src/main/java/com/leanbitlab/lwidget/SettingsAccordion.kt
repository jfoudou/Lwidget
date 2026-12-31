/*
 * Copyright (C) 2026 LeanBitLab
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */


package com.leanbitlab.lwidget

import com.google.android.material.textfield.MaterialAutoCompleteTextView
import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.view.ViewGroup
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import androidx.core.widget.NestedScrollView
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager

internal fun MainActivity.toggleSectionExpansion(
    header: View,
    content: View,
    chevron: ImageView,
    prefKey: String,
    sectionKey: String? = null
) {
    val nestedScrollView = findViewById<NestedScrollView>(R.id.nested_scroll_view)
    val nowExpanded = content.visibility != View.VISIBLE

    if (!nowExpanded && sectionKey != null) {
        collapseSectionNestedContent(sectionKey)
    }

    // Animate the whole tab: expanding one section can also collapse another
    val parentViewGroup = tabContainerOf(header) ?: (header.parent as? ViewGroup) ?: (nestedScrollView as? ViewGroup)
    if (parentViewGroup != null) {
        TransitionManager.beginDelayedTransition(
            parentViewGroup,
            AutoTransition().apply {
                duration = 220L
                interpolator = FastOutSlowInInterpolator()
            }
        )
    }

    if (nowExpanded) collapseOtherSections(header, content)

    content.visibility = if (nowExpanded) View.VISIBLE else View.GONE
    prefs.edit().putBoolean(prefKey, nowExpanded).apply()

    chevron.animate()
        .rotation(if (nowExpanded) 180f else 0f)
        .setDuration(220L)
        .setInterpolator(FastOutSlowInInterpolator())
        .start()

    if (nowExpanded && nestedScrollView != null) {
        // After the 220 ms transition, so the header's position is final
        header.postDelayed({
            if (!isDestroyed && !isFinishing) {
                val rect = android.graphics.Rect()
                header.getDrawingRect(rect)
                nestedScrollView.offsetDescendantRectToMyCoords(header, rect)
                val scrollY = nestedScrollView.scrollY
                val viewportHeight = nestedScrollView.height
                val headerTop = rect.top
                if (headerTop < scrollY || headerTop > scrollY + (viewportHeight * 0.65f)) {
                    nestedScrollView.smoothScrollTo(0, headerTop.coerceAtLeast(0))
                }
            }
        }, 240L)
    }
}

internal data class ExpandableSection(val content: View, val chevron: ImageView, val sectionKey: String?)

private fun MainActivity.tabContainerOf(view: View): ViewGroup? =
    generateSequence(view.parent) { it.parent }.filterIsInstance<ViewGroup>().firstOrNull { it.id in tabContainerIds }

/** Expanded sections of the same tab, except those [header] sits inside (the changelog lives in About). */
private fun MainActivity.otherExpandedSections(header: View, content: View): List<Map.Entry<String, ExpandableSection>> {
    val tab = tabContainerOf(header)
    val ancestors = generateSequence(header.parent) { it.parent }.filterIsInstance<View>().toList()
    return expandableSections.entries.filter { (_, other) ->
        other.content !== content && other.content.visibility == View.VISIBLE &&
            other.content !in ancestors && tabContainerOf(other.content) === tab
    }
}

/** Only one section per tab stays expanded. */
private fun MainActivity.collapseOtherSections(header: View, content: View) {
    for ((prefKey, other) in otherExpandedSections(header, content)) {
        other.sectionKey?.let { collapseSectionNestedContent(it) }
        other.content.visibility = View.GONE
        other.chevron.animate().rotation(0f).setDuration(220L).setInterpolator(FastOutSlowInInterpolator()).start()
        prefs.edit().putBoolean(prefKey, false).apply()
    }
}

/** Registers a section and restores its saved state, unless another one in its tab is already open. */
private fun MainActivity.restoreSection(
    header: View, content: View, chevron: ImageView, prefKey: String, sectionKey: String? = null
) {
    var expanded = prefs.getBoolean(prefKey, false)
    if (expanded && otherExpandedSections(header, content).isNotEmpty()) {
        expanded = false
        prefs.edit().putBoolean(prefKey, false).apply()
    }
    expandableSections[prefKey] = ExpandableSection(content, chevron, sectionKey)
    content.visibility = if (expanded) View.VISIBLE else View.GONE
    chevron.rotation = if (expanded) 180f else 0f
}

internal fun MainActivity.bindFoldedSection(
    headerId: Int, iconResId: Int?, title: String,
    contentId: Int,
    toggleRowId: Int,
    prefShowKey: String, defShow: Boolean,
    sizeRowId: Int? = null, prefSizeKey: String? = null,
    defSize: Float = 14f, minSize: Float = 10f, maxSize: Float = 72f,
    selectorRowId: Int? = null, selectorOptions: List<String>? = null,
    prefSelectorKey: String? = null, defSelectorIdx: Int = 0,
    isContent: Boolean = false,
    subSettingsContainerId: Int? = null
): SwitchMaterial {
    val header = findViewById<View>(headerId)
    val chevron = header.findViewById<ImageView>(R.id.header_chevron)
    val headerIcon = header.findViewById<ImageView>(R.id.header_icon)
    val headerTitle = header.findViewById<TextView>(R.id.header_title)
    val content = findViewById<View>(contentId)

    val sectionKey = prefShowKey.replace("show_", "")
    val expandedPrefKey = "section_${sectionKey}_expanded"
    accordionViews[expandedPrefKey] = content
    accordionHeaders[expandedPrefKey] = header

    headerTitle.text = title
    if (iconResId != null) {
        headerIcon.setImageResource(iconResId)
        headerIcon.visibility = View.VISIBLE
    } else {
        headerIcon.visibility = View.GONE
    }

    // Expand/collapse - restore the saved state
    restoreSection(header, content, chevron, expandedPrefKey, sectionKey)

    // Header click: smooth expand/collapse with auto-scroll
    header.setOnClickListener {
        toggleSectionExpansion(header, content, chevron, expandedPrefKey, sectionKey)
    }

    // The Enable switch sits in the section header. The whole row is moved there at bind time,
    // so its ids, lookups (row_*_toggle -> row_switch) and listeners stay exactly as they were.
    val toggleRow = findViewById<View>(toggleRowId)
    val toggleSwitch = toggleRow.findViewById<SwitchMaterial>(R.id.row_switch)
    toggleRow.findViewById<TextView>(R.id.row_label).visibility = View.GONE
    if (toggleRow.parent !== header) {
        (toggleRow.parent as ViewGroup).removeView(toggleRow)
        toggleRow.setPaddingRelative(0, 0, (8 * resources.displayMetrics.density).toInt(), 0)
        val headerRow = header as ViewGroup
        headerRow.addView(
            toggleRow, headerRow.indexOfChild(chevron),
            android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
    }
    toggleSwitch.contentDescription = title

    toggleSwitch.tag = prefShowKey
    if (isContent) contentSwitches.add(toggleSwitch)

    val isShown = prefs.getBoolean(prefShowKey, defShow)
    toggleSwitch.isChecked = isShown

    // Sub-settings alpha
    val subSettings = subSettingsContainerId?.let { findViewById<View>(it) }
    subSettings?.alpha = if (isShown) 1.0f else 0.4f

    // Internal listener - sub-settings stay visible whatever the switch says
    toggleSwitch.setOnCheckedChangeListener { _, isChecked ->
        prefs.edit().putBoolean(prefShowKey, isChecked).apply()
        subSettings?.alpha = if (isChecked) 1.0f else 0.4f
        updateWidget()
        if (isContent) updateToggleAvailability()
    }

    // Size row setup
    if (sizeRowId != null && prefSizeKey != null) {
        val sizeRowInner = findViewById<View>(sizeRowId)
        val slider = sizeRowInner.findViewById<Slider>(R.id.row_slider)
        val valueLabel = sizeRowInner.findViewById<TextView>(R.id.row_value)
        val sizeLabel = sizeRowInner.findViewById<TextView>(R.id.row_label)
        sizeLabel.setText(R.string.label_size)

        val currentSize = prefs.getFloat(prefSizeKey, defSize)
        slider.valueFrom = minSize
        slider.valueTo = maxSize
        slider.value = currentSize.coerceIn(minSize, maxSize)
        valueLabel.text = "${currentSize.toInt()}"

        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                valueLabel.text = "${value.toInt()}"
                prefs.edit().putFloat(prefSizeKey, value).apply()
                scheduleWidgetUpdate()
            }
        }
    }

    // Selector row setup (the world clock time zone uses bindTimezoneSearch instead)
    if (selectorRowId != null && selectorOptions != null && prefSelectorKey != null) {
        val selectorRowInner = findViewById<View>(selectorRowId)
        val autoCompleteTextView = selectorRowInner.findViewById<MaterialAutoCompleteTextView>(R.id.row_value)
        val selectorLabel = selectorRowInner.findViewById<TextView>(R.id.row_label)
        selectorLabel.text = title

        autoCompleteTextView.setSimpleItems(selectorOptions.toTypedArray())

        val currentIdx = prefs.getInt(prefSelectorKey, defSelectorIdx)
        autoCompleteTextView.setText(selectorOptions.getOrElse(currentIdx) { selectorOptions[defSelectorIdx] }, false)
        autoCompleteTextView.setOnItemClickListener { _, _, position, _ ->
            prefs.edit().putInt(prefSelectorKey, position).apply()
            updateWidget()
            selectorRowInner.clearFocus()
            autoCompleteTextView.clearFocus()
        }

        // Clear focus/dropdown shade when dismissed
        autoCompleteTextView.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                autoCompleteTextView.clearFocus()
            }
        }
    }

    return toggleSwitch
}

// Dismiss keyboard and collapse nested subsections when a parent section collapses
internal fun MainActivity.collapseSectionNestedContent(sectionKey: String) {
    // World clock timezone search
    if (sectionKey == "world_clock") {
        val worldClockZoneRow = findViewById<View>(R.id.row_world_clock_zone)
        val searchEdit = worldClockZoneRow?.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.zone_search_edit)
        val listView = worldClockZoneRow?.findViewById<ListView>(R.id.zone_search_list)
        searchEdit?.clearFocus()
        listView?.visibility = View.GONE
    }
    // Appearance reorder section
    if (sectionKey == "appearance") {
        // collapse reorder too
    }
    // Appearance subsections
    if (sectionKey == "appearance") {
        val presetsContent = findViewById<View>(R.id.content_appearance_presets)
        val outlineContent = findViewById<View>(R.id.content_appearance_outline)
        val colorsContent = findViewById<View>(R.id.content_appearance_colors)
        val themeContent = findViewById<View>(R.id.content_appearance_theme)
        val fontContent = findViewById<View>(R.id.content_appearance_font)
        val transparencyContent = findViewById<View>(R.id.content_appearance_transparency)
        presetsContent?.visibility = View.GONE
        outlineContent?.visibility = View.GONE
        colorsContent?.visibility = View.GONE
        themeContent?.visibility = View.GONE
        fontContent?.visibility = View.GONE
        transparencyContent?.visibility = View.GONE
        prefs.edit()
            .putBoolean("section_appearance_presets_expanded", false)
            .putBoolean("section_appearance_outline_expanded", false)
            .putBoolean("section_appearance_colors_expanded", false)
            .putBoolean("section_appearance_theme_expanded", false)
            .putBoolean("section_appearance_font_expanded", false)
            .putBoolean("section_appearance_transparency_expanded", false)
            .apply()
        // Reset nested chevrons
        listOf(
            R.id.header_chevron_appearance_presets,
            R.id.header_chevron_appearance_outline,
            R.id.header_chevron_appearance_colors,
            R.id.header_chevron_appearance_theme,
            R.id.header_chevron_appearance_font,
            R.id.header_chevron_appearance_transparency
        ).forEach { id ->
            findViewById<android.widget.ImageView>(id)?.rotation = 0f
        }
    }
    dismissKeyboard()
}

internal fun MainActivity.dismissKeyboard() {
    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
    currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
}

internal fun MainActivity.bindNestedCard(
    headerId: Int, title: String, contentId: Int, sectionKey: String,
    chevronViewId: Int? = null
) {
    val header = findViewById<View>(headerId)
    val content = findViewById<View>(contentId)
    val chevronView = header.findViewById<ImageView>(
        chevronViewId ?: R.id.header_chevron
    )

    nestedViews[sectionKey] = content
    nestedHeaders[sectionKey] = header

    restoreSection(header, content, chevronView, sectionKey)

    header.setOnClickListener {
        toggleSectionExpansion(header, content, chevronView, sectionKey)
    }
}

internal fun MainActivity.bindCategoryFoldable(headerId: Int, contentId: Int, title: String, iconResId: Int, prefKey: String) {
    accordionViews[prefKey] = findViewById(contentId)
    accordionHeaders[prefKey] = findViewById(headerId)
    
    val header = findViewById<View>(headerId)
    header.findViewById<TextView>(R.id.header_title).text = title
    val headerIcon = header.findViewById<ImageView>(R.id.header_icon)
    if (iconResId != 0) {
        headerIcon.setImageResource(iconResId)
        headerIcon.visibility = View.VISIBLE
    } else {
        headerIcon.visibility = View.GONE
    }
    
    val content = findViewById<View>(contentId)
    val chevron = header.findViewById<ImageView>(R.id.header_chevron)
    restoreSection(header, content, chevron, prefKey)
    
    header.setOnClickListener {
        toggleSectionExpansion(header, content, chevron, prefKey)
    }
}

internal fun MainActivity.bindTimezoneSearch(
    rowId: Int, zoneIds: List<String>, prefKey: String, defaultVal: String
) {
    val row = findViewById<View>(rowId)
    val searchEdit = row.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.zone_search_edit)
    val listView = row.findViewById<ListView>(R.id.zone_search_list)

    val currentVal = prefs.getString(prefKey, defaultVal) ?: defaultVal
    searchEdit.setText(currentVal)

    var filteredList: MutableList<String> = mutableListOf()
    val filteredAdapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, filteredList)

    // Text watcher for filtering
    searchEdit.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) {
            val query = s?.toString()?.lowercase() ?: ""
            if (query.isEmpty()) {
                filteredList.clear()
                listView.visibility = View.GONE
                return
            }
            filteredList.clear()
            filteredList.addAll(zoneIds.filter { it.lowercase().contains(query) })
            filteredAdapter.notifyDataSetChanged()
            listView.visibility = if (filteredList.isEmpty()) View.GONE else View.VISIBLE
        }
    })

    listView.adapter = filteredAdapter
    listView.setOnItemClickListener { _, _, position, _ ->
        val selected = filteredList[position]
        searchEdit.setText(selected)
        listView.visibility = View.GONE
        searchEdit.clearFocus()
        prefs.edit().putString(prefKey, selected).apply()
        updateWidget()
    }

    // Intercept touch events so parent NestedScrollView doesn't steal them
    listView.setOnTouchListener { v, event ->
        v.parent.requestDisallowInterceptTouchEvent(true)
        false
    }

    // Show list on focus
    searchEdit.setOnFocusChangeListener { _, hasFocus ->
        if (hasFocus) {
            val query = searchEdit.text?.toString()?.lowercase() ?: ""
            if (query.isEmpty()) {
                filteredList.clear()
                filteredList.addAll(zoneIds)
                filteredAdapter.notifyDataSetChanged()
                listView.visibility = View.VISIBLE
            }
        }
    }
}
