/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum
import org.fcitx.fcitx5.android.data.theme.Theme

enum class CandidateAccent(override val stringRes: Int, private val color: Int?) : ManagedPreferenceEnum {
    ThemeColor(R.string.accent_from_theme, null),
    Jade(R.string.accent_jade, 0xff13796b.toInt()),
    Ocean(R.string.accent_ocean, 0xff2563b7.toInt()),
    Iris(R.string.accent_iris, 0xff7352ad.toInt()),
    Rose(R.string.accent_rose, 0xffad4267.toInt()),
    Amber(R.string.accent_amber, 0xff9c580e.toInt()),
    Slate(R.string.accent_slate, 0xff485969.toInt());

    companion object {
        fun current() = AppPrefs.getInstance().keyboard.candidateAccent.getValue()
    }

    fun background(theme: Theme) = color ?: theme.genericActiveBackgroundColor
    fun foreground(theme: Theme, highlightImage: Boolean = false) =
        if (color == null || highlightImage) theme.genericActiveForegroundColor else Color.WHITE

    // The capsule fades into the actual bar. Check both ends, even for a
    // custom theme with a translucent highlight or a very pale accent.
    internal fun capsule(theme: Theme, surface: Int): CapsuleColors {
        val base = ColorUtils.setAlphaComponent(surface, 255)
        val source = background(theme).takeUnless { Color.alpha(it) == 0 } ?: theme.accentKeyBackgroundColor
        val accent = ColorUtils.setAlphaComponent(source, 255)
        val fallback = if (ColorUtils.calculateLuminance(base) > 0.179) Color.BLACK else Color.WHITE
        fun ratio(ink: Int, bg: Int) = ColorUtils.calculateContrast(ink, bg)
        val ink = theme.candidateTextColor.takeIf { ratio(it, base) >= 4.5 } ?: fallback
        var alpha = 78
        while (alpha > 0 && ratio(ink, ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(accent, alpha), base)) < 4.5) {
            alpha = (alpha - 6).coerceAtLeast(0)
        }
        val start = ColorUtils.setAlphaComponent(accent, alpha)
        val first = ColorUtils.compositeColors(start, base)
        val arrow = accent.takeIf { ratio(it, first) >= 3 && ratio(it, base) >= 3 } ?: ink
        val errorRed = if (fallback == Color.BLACK) 0xff911211.toInt() else 0xffffb4ab.toInt()
        val error = errorRed.takeIf { ratio(it, first) >= 4.5 && ratio(it, base) >= 4.5 } ?: ink
        return CapsuleColors(start, ink, arrow, error)
    }
}

internal data class CapsuleColors(val start: Int, val ink: Int, val arrow: Int, val error: Int)
