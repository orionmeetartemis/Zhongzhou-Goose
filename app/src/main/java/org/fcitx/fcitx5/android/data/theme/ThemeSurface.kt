/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.data.theme.ThemeSurfaceImage.ScaleMode

@Parcelize
@Serializable
data class KeySurfaceImages(
    val normal: String? = null,
    val pressed: String? = null,
    val preserveArt: Boolean = false,
    // 通用连体键开关：为 true 时对应侧去除横向键距内缩，使相邻贴图无缝拼合
    val joinLeft: Boolean = false,
    val joinRight: Boolean = false,
) : Parcelable

internal fun Theme.keySurfaceImages(key: String): KeySurfaceImages? =
    (this as? Theme.Custom)?.keySurfaceImages?.get(key)

internal fun Theme.Custom.mapSurfacePaths(transform: (String) -> String): Theme.Custom = copy(
    surfaceImages = surfaceImages.mapValues { (_, path) -> transform(path) },
    keySurfaceImages = keySurfaceImages.mapValues { (_, images) ->
        images.copy(normal = images.normal?.let(transform), pressed = images.pressed?.let(transform))
    },
)

internal fun Theme.Custom.surfacePaths(): Sequence<String> = sequence {
    yieldAll(surfaceImages.values)
    for (images in keySurfaceImages.values) {
        images.normal?.let { yield(it) }
        images.pressed?.let { yield(it) }
    }
}

enum class ThemeSurface {
    BAR,
    KEY, KEY_PRESSED,
    LETTER, LETTER_PRESSED,
    LETTER_LOWERCASE, LETTER_LOWERCASE_PRESSED,
    FUNCTION, FUNCTION_PRESSED,
    ACTION, ACTION_PRESSED,
    CANDIDATE, CANDIDATE_PRESSED, CANDIDATE_HIGHLIGHT,
    PREEDIT, TOOL, TOOL_PRESSED, SYMBOL, SYMBOL_HIGHLIGHT, SPACE_DECORATION,
    BACKSPACE, BACKSPACE_PRESSED, SPACE, SPACE_PRESSED
}

internal fun Theme.surfaceDrawable(surface: ThemeSurface, useNinePatch: Boolean = true): Drawable? =
    (this as? Theme.Custom)?.surfaceImages?.get(surface)?.let { path ->
        when (surface) {
            ThemeSurface.SPACE_DECORATION -> ThemeSurfaceImage.decoration(path)
            ThemeSurface.BAR -> ThemeSurfaceImage.drawable(path, useNinePatch, ScaleMode.PRESERVE_ART)
            // 空格与相邻按键都要填满实际键帽高度，避免宽贴图居中后在上下留白。
            ThemeSurface.KEY, ThemeSurface.KEY_PRESSED,
            ThemeSurface.LETTER, ThemeSurface.LETTER_PRESSED,
            ThemeSurface.LETTER_LOWERCASE, ThemeSurface.LETTER_LOWERCASE_PRESSED,
            ThemeSurface.FUNCTION, ThemeSurface.FUNCTION_PRESSED,
            ThemeSurface.ACTION, ThemeSurface.ACTION_PRESSED,
            ThemeSurface.BACKSPACE, ThemeSurface.BACKSPACE_PRESSED,
            ThemeSurface.SPACE, ThemeSurface.SPACE_PRESSED -> ThemeSurfaceImage.drawable(path, useNinePatch, ScaleMode.KEYCAP)
            else -> ThemeSurfaceImage.drawable(path, useNinePatch)
        }
    }

internal fun pressedSurface(pressed: Drawable, normal: Drawable? = null): Drawable =
    StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        if (normal != null) addState(intArrayOf(), normal)
    }
