/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.core.AuxiliaryPanel
import org.fcitx.fcitx5.android.core.AuxiliaryTarget
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateAccent
import org.fcitx.fcitx5.android.input.candidates.CapsuleColors
import org.fcitx.fcitx5.android.input.font.FontFaceSpans
import org.fcitx.fcitx5.android.input.font.FontProviders
import org.fcitx.fcitx5.android.input.font.FontRole
import splitties.dimensions.dp

/** A separate touch surface. Nothing in this row contributes to editor text or cursor offsets. */
internal class AuxiliaryStrip(
    ctx: Context,
    private val theme: Theme,
    private val candidateSizeSp: (() -> Float)?,
    private val select: (AuxiliaryTarget) -> Unit
) : LinearLayout(ctx) {
    private val scroller = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
    private val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private var panel: AuxiliaryPanel? = null
    private var fontGeneration = FontProviders.fontGeneration
    private var mainSize = 0f
    private var colors: CapsuleColors? = null

    fun configureGradient(accent: CandidateAccent, surface: Int) {
        val palette = accent.capsule(theme, surface)
        if (palette == colors) return
        colors = palette
        background = GradientDrawable(gradientDirection(), intArrayOf(
            palette.start, ColorUtils.setAlphaComponent(palette.start, 0)
        ))
        // Reuse the binding rules, including stale-target invalidation, on a surface change.
        panel?.let { current ->
            panel = null
            bind(current)
        }
    }

    private fun gradientDirection() = if (layoutDirection == LAYOUT_DIRECTION_RTL) {
        GradientDrawable.Orientation.RIGHT_LEFT
    } else GradientDrawable.Orientation.LEFT_RIGHT

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        super.onRtlPropertiesChanged(layoutDirection)
        (background as? GradientDrawable)?.orientation = gradientDirection()
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        // The marker stays at the boundary even if the user scrolls the words.
        // It is not part of the preedit, the selectable list or TalkBack order.
        val marker = object : View(ctx) {
            private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeWidth = 1.7f * resources.displayMetrics.density
                strokeCap = Paint.Cap.ROUND
            }

            override fun onDraw(canvas: Canvas) {
                ink.color = colors?.arrow ?: ColorUtils.blendARGB(theme.candidateTextColor, theme.accentKeyBackgroundColor, 0.5f)
                val x = width / 2f
                val y = height / 2f
                val dx = if (layoutDirection == LAYOUT_DIRECTION_RTL) -dp(5) / 2f else dp(5) / 2f
                val dy = dp(9) / 2f
                canvas.drawLine(x - dx, y - dy, x + dx, y, ink)
                canvas.drawLine(x - dx, y + dy, x + dx, y, ink)
            }
        }
        marker.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(marker, dp(16), dp(20))
        // ContentWrapper supplies the exact encoding-row height whenever a preedit is
        // present. Keep every layer of the horizontal choice surface at that height so
        // a short label cannot leave a smaller rectangular background inside the capsule.
        scroller.addView(row, LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
        addView(scroller, LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
    }

    fun bind(value: AuxiliaryPanel?) {
        if (value == null && panel == null) return
        val generation = FontProviders.fontGeneration
        val size = candidateSizeSp?.invoke()
            ?: FontProviders.getFontSize("cand_font", FontProviders.DEFAULT_CANDIDATE_FONT_SIZE)
        if (panel == value && fontGeneration == generation && mainSize == size) return
        mainSize = size
        val resetScroll = panel?.tips != value?.tips || panel?.candidates?.map { it.text } != value?.candidates?.map { it.text }
        panel = value
        fontGeneration = generation
        // A new revision invalidates every old touch target, including a finger still down.
        row.removeAllViews()
        if (value == null || (value.tips.isEmpty() && value.candidates.isEmpty())) {
            visibility = GONE
            return
        }
        for (tip in value.tips) {
            row.addView(label(tip.text).apply {
                if (tip.level == "error") {
                    setTextColor(colors?.error ?: ColorUtils.blendARGB(theme.candidateTextColor, 0xffdf413b.toInt(), 0.7f))
                }
            })
        }
        for (word in value.candidates) {
            row.addView(label(word.text).apply {
                if (word.comment.isNotEmpty()) contentDescription = "${word.text} ${word.comment}"
                if (colors == null) setBackgroundColor(ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 24))
                setOnClickListener { if (panel === value) select(word.target) }
            })
        }
        visibility = VISIBLE
        if (resetScroll) scroller.scrollTo(0, 0)
    }

    private fun label(value: String) = TextView(context).apply {
        setTextColor(colors?.ink ?: theme.candidateTextColor)
        textSize = (mainSize * 2f / 3f).coerceAtLeast(minOf(mainSize, 11f))
        typeface = FontProviders.resolveTypeface("cand_font", typeface)
        text = value
        FontFaceSpans.apply(this, FontRole.Candidate)
        setSingleLine()
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.MATCH_PARENT
        )
        minimumWidth = dp(36)
        // The parent preedit wrapper supplies the row height. Keeping a fixed
        // minimum here makes a short encoding jump when auxiliary choices appear.
        minimumHeight = 0
        setPadding(dp(9), 0, dp(9), 0)
    }
}
