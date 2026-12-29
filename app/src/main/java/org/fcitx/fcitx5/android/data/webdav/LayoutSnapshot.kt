/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles as Files
import org.fcitx.fcitx5.android.input.config.UserJsonConfigStore
import org.fcitx.fcitx5.android.input.keyboard.NumericLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutTransferValidation
import org.fcitx.fcitx5.android.utils.FilePathGuard
import org.fcitx.fcitx5.android.utils.appContext
import java.io.File
import java.nio.file.Files as NioFiles

/** This file has no connection with scheduled Rime sync. Only the explicit settings actions use it. */
@Serializable
internal data class LayoutSnapshot(
    val version: Int,
    val global: String,
    val bindings: Map<String, String>,
    val numeric: String,
    val editing: String,
    val profiles: Map<String, String>,
) {
    fun validate(): LayoutSnapshot {
        require(version == 1 && profiles.size in 1..256 && bindings.size <= 4096) { "不支持的布局快照" }
        require(global in profiles && bindings.values.all { it in profiles }) { "快照引用了缺失的布局文件" }
        require(bindings.keys.all { id -> id.isNotBlank() && id.none(Char::isISOControl) }) { "无效的方案 ID" }
        require(profiles.keys.map { it.lowercase() }.distinct().size == profiles.size) { "套装名称重复" }
        for ((name, raw) in profiles) {
            require(name == Files.normalizeTextKeyboardLayoutProfile(name) &&
                !backup.matches(name) && Files.textKeyboardLayoutFileName(name).toByteArray().size <= 255) { "无效套装名称：$name" }
            val cleaned = UserJsonConfigStore.cleanJson(raw, stripLineComments = true)
            LayoutTransferValidation.validate(Json.parseToJsonElement(cleaned))
            val check = LayoutDataManager(appContext)
            require(check.loadSharedLayout(raw) && check.validateEntries().isEmpty()) { "无效布局：$name" }
        }
        return this
    }

    /** Same-name different contents are always new files; bindings follow the resulting names. */
    fun install(): Map<String, String> = synchronized(installLock) {
        validate()
        val dir = requireNotNull(Files.configDir())
        val external = requireNotNull(appContext.getExternalFilesDir(null))
        FilePathGuard.resolveWritePath(dir, external).mkdirs()
        val created = mutableListOf<File>()
        val names = linkedMapOf<String, String>()
        val reserved = profiles.keys.mapTo(mutableSetOf()) { it.lowercase() }
        val prefs = AppPrefs.getInstance()
        val keyboard = prefs.keyboard
        val globalPref = keyboard.textKeyboardLayoutProfile
        val shared = globalPref.sharedPreferences
        val previous = listOf(globalPref, keyboard.schemaKeyboardBindings, keyboard.numericLayoutOverride,
            prefs.textEditing.layoutOverride).associate { it.key to shared.getString(it.key, null) }
        var writingPrefs = false
        try {
            for ((name, content) in profiles) {
                var index = 0
                while (true) {
                    val candidate = if (index == 0) name else "$name (WebDAV $index)"
                    if (index++ > 0 && candidate.lowercase() in reserved) continue
                    val file = requireNotNull(Files.textKeyboardLayoutJson(candidate))
                    FilePathGuard.resolveWritePath(file, external)
                    if (file.exists()) {
                        if (!file.isFile || file.length() != content.toByteArray().size.toLong() || file.readText() != content) continue
                    } else {
                        // Publish a complete file without replacing any local version.
                        val tmp = File.createTempFile("layout-import-", ".tmp", dir)
                        try {
                            tmp.writeText(content)
                            NioFiles.move(tmp.toPath(), file.toPath())
                            created += file
                        } finally { tmp.delete() }
                    }
                    names[name] = candidate
                    reserved += candidate.lowercase()
                    break
                }
            }
            val remapped = bindings.mapValues { names.getValue(it.value) }
            val edit = shared.edit().putString(globalPref.key, names.getValue(global))
                .putString(keyboard.numericLayoutOverride.key, NumericLayoutResolver.normalizePreference(numeric))
                .putString(prefs.textEditing.layoutOverride.key, editing)
            if (remapped.isEmpty()) edit.remove(keyboard.schemaKeyboardBindings.key)
            else edit.putString(keyboard.schemaKeyboardBindings.key, Json.encodeToString(remapped.toSortedMap().toMap()))
            writingPrefs = true
            check(edit.commit()) { "未能保存方案选择" }
        } catch (error: Exception) {
            if (writingPrefs) {
                val rollback = shared.edit()
                previous.forEach { (key, value) -> rollback.putString(key, value) }
                rollback.commit()
            }
            created.forEach { it.delete() }
            throw error
        }
        TextKeyboard.invalidateLayoutCache()
        ConfigProviders.refreshConfigTargets()
        names
    }

    companion object {
        private val installLock = Any()
        private val backup = Regex(".*_backup_\\d{8}_\\d{6}(?:_.*)?$")
        const val REMOTE = "layouts-v1.json"
        const val LIMIT = 16L * 1024 * 1024

        fun capture(): LayoutSnapshot {
            val prefs = AppPrefs.getInstance()
            val global = prefs.keyboard.textKeyboardLayoutProfile.getValue()
            val bindings = SchemaKeyboardBindings.bindings()
            var remaining = LIMIT
            val profiles = Files.listTextKeyboardLayoutProfiles().associateWith { profile ->
                val file = requireNotNull(Files.textKeyboardLayoutJson(profile))
                FilePathGuard.resolveWritePath(file, appContext.getExternalFilesDir(null))
                if (!file.exists() && profile == Files.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE) {
                    LayoutDataManager(appContext).apply { loadFromFile(null) }.exportCurrentJsonCompact()
                } else {
                    remaining -= file.length()
                    require(remaining >= 0) { "布局快照超过 16 MiB" }
                    file.readText()
                }
            }
            return LayoutSnapshot(1, global, bindings,
                NumericLayoutResolver.normalizePreference(prefs.keyboard.numericLayoutOverride.getValue()),
                prefs.textEditing.layoutOverride.getValue(), profiles).validate()
        }

        fun download(client: WebDavClient): LayoutSnapshot {
            val file = File.createTempFile("layouts-", ".json", appContext.cacheDir)
            try {
                client.download(REMOTE, file, appContext.cacheDir, LIMIT)
                return Json.decodeFromString<LayoutSnapshot>(file.readText()).validate()
            } finally { file.delete() }
        }
    }

    fun upload(client: WebDavClient, existing: WebDavClient.Entry?) {
        validate()
        val file = File.createTempFile("layouts-", ".json", appContext.cacheDir)
        try {
            file.writeText(Json.encodeToString(this))
            require(file.length() <= LIMIT) { "布局快照超过 16 MiB" }
            val condition = if (existing == null) UploadPrecondition(requireMissing = true)
                else UploadPrecondition(existing.etag, existing.lastModified)
            client.upload(file, REMOTE, condition)
        } finally { file.delete() }
    }
}
