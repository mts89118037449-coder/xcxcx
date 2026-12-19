package com.zagruzchik.app

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.EditText
import androidx.core.content.res.ResourcesCompat

internal fun EditText.auraField() {
    val d = resources.displayMetrics.density
    fun dp(n: Int) = (n * d + .5f).toInt()
    fun surface(active: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(if (active) 0xFF281F40.toInt() else 0xFF191724.toInt())
        setStroke(dp(1), if (active) 0xFFC4ADFF.toInt() else 0xFF514B62.toInt())
    }
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), surface(true))
        addState(intArrayOf(), surface(false))
    }
    setHintTextColor(0xFFBCB6CB.toInt())
    setTextColor(0xFFF8F7FC.toInt())
    textSize = 15f
    typeface = ResourcesCompat.getFont(context, R.font.onest_regular)
    minHeight = dp(52)
    setPaddingRelative(dp(14), dp(10), dp(14), dp(10))
}
