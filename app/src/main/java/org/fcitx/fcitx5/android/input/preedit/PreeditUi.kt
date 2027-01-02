/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.content.Context
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.text.Spanned
import android.text.SpannedString
import android.text.style.DynamicDrawableSpan
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import androidx.core.text.buildSpannedString
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeSurface
import org.fcitx.fcitx5.android.data.theme.surfaceDrawable
import org.fcitx.fcitx5.android.core.AuxiliaryTarget
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.ContinuousCornerGeometry
import org.fcitx.fcitx5.android.input.bar.PreeditShapeDrawable
import org.fcitx.fcitx5.android.input.candidates.CandidateAccent
import org.fcitx.fcitx5.android.input.font.FontProviders
import org.fcitx.fcitx5.android.input.font.FontFaceSpans
import org.fcitx.fcitx5.android.input.font.FontRole
import org.fcitx.fcitx5.android.input.strokeSequenceGlyphs
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.verticalLayout
import kotlin.math.ceil

open class PreeditUi(
    override val ctx: Context,
    private val theme: Theme,
    private val setupTextView: (TextView.() -> Unit)? = null,
    private val cardTopRadiusProvider: () -> Float = { 0f },
    private val preeditRadiusProvider: () -> Float = { 0f },
    private val cursorStyleProvider: () -> PreeditCursorStyle = {
        AppPrefs.getInstance().keyboard.preeditCursorStyle.getValue()
    },
    candidateSizeSp: (() -> Float)? = null,
    onAuxiliarySelected: (AuxiliaryTarget) -> Unit = {},
    private val alignmentProvider: () -> AuxiliaryAlignment = {
        AppPrefs.getInstance().keyboard.auxiliaryAlignment.getValue()
    },
    singleLine: Boolean = AppPrefs.getInstance().keyboard.preeditSingleLine.getValue(),
    private val gradient: Boolean = AppPrefs.getInstance().keyboard.auxiliaryGradient.getValue(),
    initialSurface: Int = theme.backgroundColor,
    private val onStatusHintPresented: (Long, Long) -> Unit = { _, _ -> }
) : Ui {

    class CursorSpan(ctx: Context, @ColorInt color: Int, metrics: Paint.FontMetricsInt) :
        DynamicDrawableSpan() {
        private val drawable = ShapeDrawable(RectShape()).apply {
            paint.color = color
            setBounds(0, metrics.ascent, ctx.dp(1), metrics.bottom)
        }

        override fun getDrawable() = drawable
    }

    /**
     * 光标条的绘制度量取自 [upView] 的字体度量，字号一变就必须重建，
     * 否则改完「字体设定」里的预编辑字号后，光标条还按旧字号的高度画。
     */
    private var cursorSpanCache: CursorSpan? = null

    private val cursorSpan: CursorSpan
        get() = cursorSpanCache
            ?: CursorSpan(ctx, theme.candidateTextColor, upView.paint.fontMetricsInt)
                .also { cursorSpanCache = it }

    /**
     * [applyConfiguredFont] 最近一次应用到的字体数据版本号
     * （见 [org.fcitx.fcitx5.android.input.font.FontProviders.fontGeneration]）。
     *
     * 预编辑视图只在构造时读一次 `preedit_font` 的字号与字体，而 `PreeditUi` 实例会长期
     * 存活（`PreeditComponent.ui` 与浮动候选窗的 `CandidatesView` 各持一个），所以在
     * 「字体设定」保存后，不改字号就只能等下一个输入会话重建视图 —— 与候选栏同类的问题。
     */
    private var appliedFontGeneration = FontProviders.fontGeneration

    private fun applyConfiguredFont(view: TextView) {
        // Apply preedit font settings after external setup to avoid being overridden
        // by candidate window style hooks.
        val fontSize = FontProviders.getFontSize("preedit_font", 16f)
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize)
        view.typeface = FontProviders.resolveTypeface("preedit_font", view.typeface)
        FontFaceSpans.bind(view, FontRole.Preedit, view.typeface.style)
    }

    private fun createTextView() = PreeditTextView(ctx).apply {
        setTextColor(theme.candidateTextColor)
        setupTextView?.invoke(this)
        applyConfiguredFont(this)
        reserveUnderlineSpace()
    }

    /**
     * 字体数据版本号前进时重读 `preedit_font` 的字号与字体。
     *
     * 挂在 [update] 上（每次输入面板事件都会走），因为预编辑只在合成中可见：用户改完
     * 字体设定回到键盘、打出第一个编码时，这一帧就会用上新字号，不会先按旧字号画一次。
     * 无变化时只做一次 [FontProviders.fontGeneration] 读，开销可忽略。
     */
    private fun refreshConfiguredFontIfNeeded(): Boolean {
        val generation = FontProviders.fontGeneration
        if (generation == appliedFontGeneration) return false
        appliedFontGeneration = generation
        applyConfiguredFont(upView)
        applyConfiguredFont(downView)
        dateView?.let(::applyConfiguredFont)
        // 度量变了，光标条重建；两个视图都要重新测高。
        cursorSpanCache = null
        upView.requestLayout()
        downView.requestLayout()
        return true
    }

    private val upView = createTextView()

    private val downView = createTextView()

    private val strip = AuxiliaryStrip(ctx, theme, candidateSizeSp, onAuxiliarySelected)
    private val content = verticalLayout {
        add(upView, lParams())
        add(downView, lParams())
    }

    // A status hint without a composition still wraps. Only parent the code row in
    // the viewport while composing, so neither the hint nor the strip scrolls with it.
    private val viewport = if (singleLine) CodeViewport(ctx, upView) else null

    private class CodeViewport(context: Context, private val code: TextView) : HorizontalScrollView(context) {
        private var cursor = 0
        private var reveal = false

        init {
            isHorizontalScrollBarEnabled = false
        }

        fun follow(offset: Int) {
            cursor = offset
            reveal = true
            requestLayout()
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            val textLayout = code.layout ?: return
            if ((!reveal && !changed) || width == 0) return
            val x = code.totalPaddingLeft + ceil(textLayout.getPrimaryHorizontal(
                cursor.coerceIn(0, textLayout.text.length)
            )).toInt()
            val margin = minOf(dp(12), width / 3)
            scrollTo(scrollX.coerceIn(x + margin - width, x - margin), 0)
            reveal = false
        }
    }

    private fun scrollEncoding(offset: Int?) {
        val scroll = viewport ?: return
        if (offset != null) {
            if (scroll.parent == null) {
                content.removeView(upView)
                scroll.addView(upView, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                content.addView(scroll, 0, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
            scroll.follow(offset)
        } else if (scroll.parent != null) {
            content.removeView(scroll)
            scroll.removeView(upView)
            content.addView(upView, 0, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    /**
     * 承载预编辑文字的容器，也是编码区胶囊背景的绘制者。
     *
     * 视图高度等于文字行高（与原实现一致），胶囊主体左缘相对本视图左缘右移
     * [ContinuousCornerGeometry.preeditBodyOffset]，底部两侧的反向圆角在**这段高度内部**
     * 让出，弧线收在键盘卡片上圆角与顶边的切点处。
     * 本视图左缘通常不落在卡片左缘（键盘侧边距、单手模式留白），这段差值由父布局
     * 的 padding 决定，每次测量/绘制现取，因此运行期改变留白无需重建。
     */
    private class ContentWrapper(
        context: Context,
        private val content: View,
        private val strip: AuxiliaryStrip,
        private val cardTopRadiusProvider: () -> Float,
        private val preeditRadiusProvider: () -> Float
    ) : FrameLayout(context) {

        private val childClipPath = Path()
        private val childClipBounds = RectF()

        /** 父布局的两侧 padding 分别对应卡片两侧的内缩（单手模式下可能不相等）。 */
        private fun leftCardInset(): Float = (parent as? View)?.paddingLeft?.toFloat() ?: 0f

        private fun rightCardInset(): Float = (parent as? View)?.paddingRight?.toFloat() ?: 0f

        /** 胶囊主体左缘相对本视图左缘的位移。 */
        private fun bodyOffset(): Float = ContinuousCornerGeometry.preeditBodyOffset(
            cardTopRadiusProvider(),
            leftCardInset(),
            preeditRadiusProvider()
        )

        /** 主体右缘到本视图右缘的留白，和左侧使用同一圆角接续规则。 */
        private fun rightBodyOffset(): Float = ContinuousCornerGeometry.preeditBodyOffset(
            cardTopRadiusProvider(),
            rightCardInset(),
            preeditRadiusProvider()
        )

        /** 反向圆角的外扩宽度（水平半径），与 [ContinuousCornerGeometry.addPreeditPath] 一致。 */
        private fun flareWidth(): Float = preeditRadiusProvider().coerceAtLeast(0f)

        /** 扣掉右侧只供卡片圆角使用的透明留白，供触摸区域取实际背景宽度。 */
        val decoratedWidth: Int
            get() = ceil(width - rightBodyOffset() + flareWidth()).toInt().coerceIn(0, width)

        init {
            addView(content)
            addView(strip)
        }

        var compactEnd = false
            set(value) {
                if (field == value) return
                field = value
                requestLayout()
            }

        fun configureDecoration(@ColorInt color: Int) {
            background = PreeditShapeDrawable(
                color = color,
                insetProvider = ::leftCardInset,
                rightInsetProvider = ::rightCardInset,
                cardTopRadiusProvider = cardTopRadiusProvider,
                preeditRadiusProvider = preeditRadiusProvider
            )
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // 必须在文字测量前扣掉两侧主体位移。先按整宽测量再平移会让长文本越界，
            // 也会把右侧反向弧推到卡片的圆角外。
            val leftOffset = ceil(bodyOffset()).toInt()
            val rightOffset = ceil(rightBodyOffset()).toInt()
            val insets = leftOffset + rightOffset
            val bounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
            val available = (MeasureSpec.getSize(widthMeasureSpec) - insets).coerceAtLeast(0)
            val hasStrip = strip.visibility == VISIBLE
            // A long preedit wraps, leaving two fifths of the body for touch and scrolling.
            val editorWidth = if (bounded && hasStrip) {
                MeasureSpec.makeMeasureSpec(available * 3 / 5, MeasureSpec.AT_MOST)
            } else getChildMeasureSpec(widthMeasureSpec, insets, content.layoutParams.width)
            content.measure(editorWidth, getChildMeasureSpec(heightMeasureSpec, 0, content.layoutParams.height))
            if (hasStrip) {
                // The encoding rows own the vertical rhythm. An auxiliary item is a
                // horizontal choice attached to that row and must never make the
                // capsule taller just because its label has a larger natural height.
                // Tips with no encoding still use their own natural single-row height.
                val stripHeightSpec = if (content.measuredHeight > 0) {
                    MeasureSpec.makeMeasureSpec(content.measuredHeight, MeasureSpec.EXACTLY)
                } else {
                    getChildMeasureSpec(heightMeasureSpec, 0, LayoutParams.WRAP_CONTENT)
                }
                strip.measure(
                    getChildMeasureSpec(widthMeasureSpec, insets + content.measuredWidth, LayoutParams.WRAP_CONTENT),
                    stripHeightSpec
                )
            }
            // 反向圆角从原有高度里让出，不额外加高：视图高度仍等于文字行高，
            // 否则底对齐的整块（连同文字）会被顶高一个圆角半径。没有编码时，
            // 只读提示或辅助选项仍需要自己的自然高度。
            val height = if (content.measuredHeight > 0) content.measuredHeight
            else if (hasStrip) strip.measuredHeight
            else 0
            val desiredWidth = if (compactEnd && hasStrip && bounded) MeasureSpec.getSize(widthMeasureSpec)
                else insets + content.measuredWidth + if (hasStrip) strip.measuredWidth else 0
            setMeasuredDimension(
                resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec)
            )
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val start = ceil(bodyOffset()).toInt()
            val end = width - ceil(rightBodyOffset()).toInt()
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val editorX = if (rtl) end - content.measuredWidth else start
            val editorY = (height - content.measuredHeight) / 2
            content.layout(editorX, editorY, editorX + content.measuredWidth, editorY + content.measuredHeight)
            if (strip.visibility == GONE) return
            val x = when {
                rtl && compactEnd -> start
                rtl -> content.left - strip.measuredWidth
                compactEnd -> end - strip.measuredWidth
                else -> content.right
            }
            val y = (height - strip.measuredHeight) / 2
            strip.layout(x, y, x + strip.measuredWidth, y + strip.measuredHeight)
        }

        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
            if (child !== strip || strip.visibility != VISIBLE || strip.width <= 0 || strip.height <= 0) {
                return super.drawChild(canvas, child, drawingTime)
            }

            // Candidate labels have translucent rectangular backgrounds. Clip only
            // the strip to the same preedit path as the wrapper background so the
            // encoding-side seam stays straight while the outer trailing edge keeps
            // the configured corner, including RTL and compact-end placement. Let
            // ViewGroup perform the normal child draw so foregrounds, disappearing
            // children, and drawing order retain their usual behavior.
            childClipBounds.set(0f, 0f, width.toFloat(), height.toFloat())
            ContinuousCornerGeometry.addPreeditPath(
                childClipPath,
                childClipBounds,
                bodyOffset(),
                preeditRadiusProvider(),
                rightBodyOffset()
            )
            val save = canvas.save()
            canvas.clipPath(childClipPath)
            val drawn = super.drawChild(canvas, child, drawingTime)
            canvas.restoreToCount(save)
            return drawn
        }
    }

    private val surface = theme.surfaceDrawable(ThemeSurface.PREEDIT)
    private val wrapper = ContentWrapper(ctx, content, strip, cardTopRadiusProvider, preeditRadiusProvider).apply {
        if (surface != null) background = surface
    }

    override val root: View = FrameLayout(ctx).apply {
        clipChildren = false
        clipToPadding = false
        addView(wrapper, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }

    private var pendingHintId = 0L
    private var presentedHintId = 0L
    private val visibleBounds = Rect()
    private val hintPreDrawListener = android.view.ViewTreeObserver.OnPreDrawListener {
        val id = pendingHintId
        if (id != 0L && id != presentedHintId && visible && root.isShown &&
            root.getGlobalVisibleRect(visibleBounds) && !visibleBounds.isEmpty) {
            presentedHintId = id
            onStatusHintPresented(id, SystemClock.uptimeMillis())
        }
        true
    }

    init {
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.viewTreeObserver.addOnPreDrawListener(hintPreDrawListener)
            }
            override fun onViewDetachedFromWindow(view: View) {
                view.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(hintPreDrawListener)
                presentedHintId = 0
            }
        })
    }

    private var panelVisible = false
    private var dateView: TextClock? = null
    internal val showingDate: Boolean get() = dateView?.isShown == true
    val visible: Boolean get() = panelVisible || dateView != null

    // Keep the clock out of both preedit strings and candidate indexing. Removing it
    // also cancels an in-flight touch and detaches its time/date receiver.
    internal fun setIdleDate(show: Boolean, commit: (String) -> Unit) {
        val needed = show && !panelVisible
        if (needed == (dateView != null)) return
        if (!needed) {
            content.removeView(dateView)
            dateView = null
            return
        }
        val clock = TextClock(ctx).apply {
            format12Hour = "yyyy年M月d日"
            format24Hour = format12Hour
            setTextColor(theme.candidateTextColor)
            setupTextView?.invoke(this)
            applyConfiguredFont(this)
            setOnClickListener {
                if (dateView === this) commit(text.toString())
            }
        }
        dateView = clock
        content.addView(clock, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /**
     * 胶囊在**根视图坐标系**里可见的宽度（含两侧反向圆角与外扩出去的部分），
     * 即键盘触摸区域需要覆盖的范围。根视图左缘即键盘卡片左缘。
     */
    val actualContentWidth: Int
        get() {
            if (!visible || root.visibility != View.VISIBLE) return 0
            return (wrapper.left + wrapper.decoratedWidth).coerceAtMost(root.width)
        }

    private var decorationColor = initialSurface

    init {
        if (gradient) strip.configureGradient(CandidateAccent.current(), initialSurface)
    }

    fun configureDecoration(@ColorInt color: Int) {
        decorationColor = color
        if (surface == null) wrapper.configureDecoration(color)
        if (gradient) strip.configureGradient(CandidateAccent.current(), color)
    }

    private fun updateTextView(view: PreeditTextView, str: CharSequence, visible: Boolean) {
        view.setPreeditText(str)
        view.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun withCursor(preedit: SpannedString, cursor: Int, style: PreeditCursorStyle): SpannedString {
        if (preedit.isEmpty() || cursor !in 0..preedit.length) return preedit
        if (cursor in 1 until preedit.length && Character.isSurrogatePair(preedit[cursor - 1], preedit[cursor])) {
            return preedit
        }
        // librime 的 soft_cursor 在插入点放一个 U+2038。只在显示副本中处理该位置的标记。
        val softCursor = if (preedit.getOrNull(cursor) == '‸') "‸" else ""
        val afterCursor = cursor + softCursor.length
        val marker = when (style) {
            PreeditCursorStyle.Underline -> if (afterCursor < preedit.length) "|" else ""
            PreeditCursorStyle.Caret -> "‸"
            PreeditCursorStyle.Hidden -> ""
        }
        if (marker == softCursor) return preedit
        return buildSpannedString {
            append(preedit)
            replace(cursor, afterCursor, marker)
            if (marker == "|") {
                setSpan(cursorSpan, cursor, cursor + 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            }
        }
    }

    /**
     * Panel the two text views were last rendered for.
     *
     * [update] is called for candidate-only events too, where the panel is the very object that
     * was rendered a moment ago; rebuilding its spans and re-setting both text views then only
     * costs a relayout. The rendered spans also depend on the font and cursor style.
     */
    private var appliedPanel: FcitxEvent.InputPanelEvent.Data? = null
    private var appliedCursorStyle: PreeditCursorStyle? = null

    fun update(inputPanel: FcitxEvent.InputPanelEvent.Data) {
        pendingHintId = inputPanel.statusHintId.takeIf { inputPanel.auxUp.isNotEmpty() } ?: 0
        if (refreshConfiguredFontIfNeeded()) appliedPanel = null
        strip.bind(inputPanel.auxiliary)
        wrapper.compactEnd = strip.visibility == View.VISIBLE && alignmentProvider() == AuxiliaryAlignment.End
        val cursorStyle = cursorStyleProvider()
        if (appliedPanel == inputPanel && appliedCursorStyle == cursorStyle) return
        appliedPanel = inputPanel
        appliedCursorStyle = cursorStyle
        val activeBkg = theme.genericActiveBackgroundColor
        val textColor = upView.currentTextColor
        val remainderColor = ColorUtils.setAlphaComponent(textColor, Color.alpha(textColor) * 7 / 10)
        val accent = theme.accentKeyBackgroundColor
        val confirmedBackground = ColorUtils.setAlphaComponent(accent, Color.alpha(accent) * 12 / 100)
        // Tint the readable text color rather than using a potentially low-contrast accent directly.
        val tintedText = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(textColor, accent, 0.25f), Color.alpha(textColor))
        val confirmedText = if (Color.alpha(decorationColor) == 255 &&
            ColorUtils.calculateContrast(tintedText, ColorUtils.compositeColors(confirmedBackground, decorationColor)) >= 4.5
        ) tintedText else textColor
        val preedit = inputPanel.preedit.toSpannedString(
            activeBkg, remainderColor, confirmedBackground, confirmedText,
            showUnderline = cursorStyle == PreeditCursorStyle.Underline
        )
        // The UTF-16 cursor belongs to the encoding, before adding hints or stroke glyphs.
        val marked = withCursor(preedit, inputPanel.preedit.cursor, cursorStyle)
        val upString = if (inputPanel.auxUp.isEmpty()) marked else buildSpannedString {
            append(inputPanel.auxUp.toSpannedString(activeBkg))
            append(marked)
        }
        val showStrokeWarning = inputPanel.stroke.truncated &&
            (inputPanel.stroke.available || inputPanel.stroke.sequence.isNotEmpty())
        val originalDown = inputPanel.auxDown.toSpannedString(activeBkg)
        // Filter columns stay five plain items. Report incomplete scans in the existing
        // auxiliary text row instead, without putting status text into engine preedit.
        val downString = if (!showStrokeWarning) originalDown else buildSpannedString {
            append(originalDown)
            if (isNotEmpty()) append(' ')
            append(ctx.getString(R.string.stroke_filter_incomplete))
        }
        downView.contentDescription = if (showStrokeWarning) buildString {
            if (originalDown.isNotEmpty()) { append(originalDown); append(' ') }
            append(ctx.getString(R.string.stroke_filter_truncated))
        } else null
        val strokeGlyphs = if (inputPanel.stroke.available) {
            strokeSequenceGlyphs(inputPanel.stroke.sequence)
        } else ""
        val hasUp = upString.isNotEmpty() || strokeGlyphs.isNotEmpty()
        val hasDown = downString.isNotEmpty()
        panelVisible = hasUp || hasDown || strip.visibility == View.VISIBLE
        if (!panelVisible) {
            scrollEncoding(null)
            updateTextView(upView, "", false)
            updateTextView(downView, "", false)
            return
        }
        if (dateView != null) setIdleDate(false) {}
        val upStringWithStrokes = if (strokeGlyphs.isEmpty()) upString else buildSpannedString {
            append(upString)
            if (isNotEmpty()) append(' ')
            append(strokeGlyphs)
        }
        if (viewport != null) {
            val cursor = inputPanel.preedit.cursor
            val offset = when {
                marked.isEmpty() -> null
                cursor !in preedit.indices -> upStringWithStrokes.length
                else -> inputPanel.auxUp.length + cursor.coerceAtMost(marked.length)
            }
            scrollEncoding(offset)
        }
        updateTextView(upView, upStringWithStrokes, hasUp)
        updateTextView(downView, downString, hasDown)
    }
}
