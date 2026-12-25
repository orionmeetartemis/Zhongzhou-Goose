/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.popup

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.popup.EmojiModifier.SkinTone
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmojiModifierTest {
    @Test fun longPressReplacesTheDisplayedToneAndRestoresPresentationSelectors() {
        assertEquals("👍🏽", EmojiModifier.getPreferredTone("👍", SkinTone.Type_4))
        assertEquals("👍🏽", EmojiModifier.getPreferredTone("👍🏽", SkinTone.Type_6))
        assertEquals(listOf("👍", "👍🏻", "👍🏼", "👍🏾", "👍🏿"),
            EmojiModifier.produceSkinTones("👍🏽")?.toList())
        assertEquals(listOf("✌️", "✌🏻", "✌🏼", "✌🏾", "✌🏿"),
            EmojiModifier.produceSkinTones("✌🏽")?.toList())
    }

    @Test fun changingBothPeopleLeavesTheHandshakeUnmodified() {
        val people = "🧑🏽‍🤝‍🧑🏽"
        assertEquals(people, EmojiModifier.getPreferredTone("🧑‍🤝‍🧑", SkinTone.Type_4))
        val expected = SkinTone.entries.filter { it != SkinTone.Type_4 }.map { "🧑${it.value}‍🤝‍🧑${it.value}" }
        assertEquals(expected, EmojiModifier.produceSkinTones(people)?.toList())
    }

    @Test fun unsupportedVariantsDoNotLeaveASingleIdenticalPopupKey() {
        assertEquals("👨‍👦", EmojiModifier.getPreferredTone("👨‍👦", SkinTone.Type_4))
        assertNull(EmojiModifier.produceSkinTones("👨‍👦"))
        assertNull(EmojiModifier.produceSkinTones("🏽"))
    }
}
