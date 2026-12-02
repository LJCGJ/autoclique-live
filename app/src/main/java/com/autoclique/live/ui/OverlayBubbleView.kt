package com.autoclique.live.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.Button
import android.widget.FrameLayout

/** Botão flutuante que também pode ser movido pelo usuário. */
class OverlayBubbleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun performClick(): Boolean = super.performClick()
}
