/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.config

import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.input.action.EmojiAction
import org.fcitx.fcitx5.android.input.action.HideKeyboardAction
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry
import org.junit.Assert.*
import org.junit.Test

class ButtonsLayoutConfigTest {
    @Test fun unresolvedFirstMemberKeepsTheStatusFolderAccessibleWithoutRedirectingATap() {
        val first = ConfigurableButton("custom_cleared", text = "清")
        val folder = ConfigurableButton("group", members = listOf(first, ConfigurableButton("undo")), tapFirst = true)
        val entry = StatusAreaEntry.Folder(folder, "Folder", null)
        assertNull(entry.tapTarget)
        assertEquals("清", entry.displayText)
        assertEquals("undo", entry.button.members.last().id)
    }

    @Test fun folderRetainsBindingAndNeverRedirectsAHiddenFirstAction() {
        val voice = ConfigurableButton("voice_input")
        val app = ConfigurableButton("js_app:js:example/tool", icon = "file:tool.png")
        val folder = ConfigurableButton("group_1", members = listOf(voice, app), tapFirst = true)
        val saved = ButtonsLayoutConfig(listOf(folder), emptyList(), kawaiiBarPosition = 27)
        val restored = Json.decodeFromString<ButtonsLayoutConfig>(Json.encodeToString(saved))
        assertEquals(saved, restored)
        assertEquals(listOf(folder), restored.displayedKawaiiBarButtons())
        val visible = restored.displayedKawaiiBarButtons(password = true).single()
        assertEquals(listOf(app), visible.members)
        assertFalse(visible.tapFirst)
        assertTrue(ButtonsLayoutConfig(emptyList(), listOf(folder)).displayedKawaiiBarButtons().isEmpty())
    }

    @Test fun invalidMembersNeverExposeFixedControlsOrNestedFolders() {
        val button = ConfigurableButton("undo")
        val inner = ConfigurableButton("group_2", members = listOf(button))
        val folder = ConfigurableButton("group_1", members = listOf(inner, ConfigurableButton("hide_keyboard"),
            ConfigurableButton("input_method_options"), button, button))
        assertEquals(listOf(button), listOf(folder).visibleButtons().single().members)
        assertTrue(listOf(folder.copy(members = listOf(inner))).visibleButtons().isEmpty())
    }

    @Test fun hideKeyboardIsAvailableToMacrosButStaysAFixedToolbarControl() {
        assertSame(HideKeyboardAction, ButtonAction.fromId("hide_keyboard"))
        assertFalse(HideKeyboardAction in ButtonAction.allConfigurableActions)
        assertTrue(listOf(ConfigurableButton("hide_keyboard")).visibleButtons().isEmpty())
    }

    @Test fun emojiIsAnOptionalPanelActionAndSurvivesSavingTheToolbar() {
        assertSame(EmojiAction, ButtonAction.fromId("emoji"))
        assertTrue(EmojiAction in ButtonAction.allConfigurableActions)
        assertEquals("toolbar.emoji", EmojiAction.iconSlot)
        val original = ButtonsLayoutConfig.default()
        assertEquals(listOf("undo", "redo", "cursor_move", "floating_toggle", "clipboard", "theme_toggle"),
            original.displayedKawaiiBarButtons().map { it.id })
        val config = original.copy(kawaiiBarButtons = listOf(ConfigurableButton("emoji")))
        val restored = Json.decodeFromString<ButtonsLayoutConfig>(Json.encodeToString(config))
        assertEquals("emoji", restored.displayedKawaiiBarButtons().single().id)
    }

    @Test fun removingTheDayNightControlSurvivesSavingAndReloading() {
        val config = ButtonsLayoutConfig.default().let { original ->
            original.copy(kawaiiBarButtons = original.kawaiiBarButtons.filterNot { it.id == "theme_toggle" })
        }
        val restored = Json.decodeFromString<ButtonsLayoutConfig>(Json.encodeToString(config))
        assertEquals(listOf("undo", "redo", "cursor_move", "floating_toggle", "clipboard"),
            restored.displayedKawaiiBarButtons().map { it.id })
    }

    @Test fun movingTheDayNightControlToStatusDoesNotCreateAnotherToolbarIcon() {
        val config = ButtonsLayoutConfig.default().let { original ->
            original.copy(kawaiiBarButtons = original.kawaiiBarButtons.filterNot { it.id == "theme_toggle" },
                statusAreaButtons = original.statusAreaButtons + ConfigurableButton("theme_toggle", text = "☀"))
        }
        val restored = Json.decodeFromString<ButtonsLayoutConfig>(Json.encodeToString(config))
        assertFalse(restored.displayedKawaiiBarButtons().any { it.id == "theme_toggle" })
        assertEquals(1, restored.statusAreaButtons.count { it.id == "theme_toggle" })
        assertEquals("☀", restored.statusAreaButtons.last().text)
    }

    @Test fun newDefaultsIncludeTheControlAndLegacyMoreDoesNotReplaceSavedButtons() {
        assertEquals(1, ButtonsLayoutConfig.default().displayedKawaiiBarButtons().count { it.id == "theme_toggle" })
        val configured = listOf(ConfigurableButton("clipboard", text = "剪"), ConfigurableButton("theme_toggle", text = "☀"))
        val config = ButtonsLayoutConfig(configured + ConfigurableButton("more"), emptyList())
        assertEquals(configured, config.displayedKawaiiBarButtons())
        assertTrue(config.copy(kawaiiBarButtons = emptyList()).displayedKawaiiBarButtons().isEmpty())
    }

    @Test fun retiredVoiceSwitchMigrationPersistsTheButtonOnce() {
        val file = java.io.File.createTempFile("buttons-layout-", ".json").apply { delete() }
        try {
            assertTrue(migrateLegacyVoiceInputButton(file))
            val migrated = Json.decodeFromString<ButtonsLayoutConfig>(file.readText())
            assertEquals(ButtonsLayoutConfig.default().kawaiiBarButtons + ConfigurableButton("voice_input"),
                migrated.kawaiiBarButtons)
            assertTrue(migrated.hasVoiceInputButton())
            val written = file.readText()
            assertTrue(migrateLegacyVoiceInputButton(file))
            assertEquals(written, file.readText())
        } finally {
            file.delete()
        }
    }

    @Test fun retiredVoiceSwitchMigrationPreservesConfiguredVoiceButtonAndMalformedFiles() {
        val configured = ButtonsLayoutConfig.default().let {
            it.copy(statusAreaButtons = it.statusAreaButtons + ConfigurableButton("voice_input", text = "语"))
        }
        val file = java.io.File.createTempFile("buttons-layout-", ".json").apply {
            writeText(Json.encodeToString(configured))
        }
        try {
            assertTrue(migrateLegacyVoiceInputButton(file))
            assertEquals(configured, Json.decodeFromString<ButtonsLayoutConfig>(file.readText()))
        } finally {
            file.delete()
        }

        val malformed = java.io.File.createTempFile("buttons-layout-", ".json").apply { writeText("{") }
        try {
            assertFalse(migrateLegacyVoiceInputButton(malformed))
            assertEquals("{", malformed.readText())
        } finally {
            malformed.delete()
        }
    }
}
