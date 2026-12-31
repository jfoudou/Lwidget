package com.leanbitlab.lwidget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout

/** A wrap-content preview whose measured height cannot take over the settings screen. */
class PreviewFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val maxHeight = resources.getDimensionPixelSize(R.dimen.settings_preview_max_height)
        if (measuredHeight > maxHeight) {
            super.onMeasure(
                widthMeasureSpec,
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.EXACTLY)
            )
        }
    }
}
