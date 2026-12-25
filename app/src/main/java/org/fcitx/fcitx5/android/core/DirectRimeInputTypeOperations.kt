/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import org.fcitx.directrime.Native
import org.fcitx.fcitx5.android.core.engine.RimeInputType
import org.fcitx.fcitx5.android.core.engine.RimeInputTypes
import org.fcitx.fcitx5.android.core.engine.RimeInputTypesRepository
import timber.log.Timber
import java.io.File

/** Owner-thread management operations; all live state is projected from DirectRimeBackend. */
internal class DirectRimeInputTypeOperations(
    private val owner: Owner,
    private val nativeState: (String, Boolean) -> Array<String> = Native::inputTypeState,
    private val nativeSelect: (String, String, Boolean, Long) -> Boolean = Native::selectInputType,
) {
    interface Owner {
        val started: Boolean
        val maintenance: Boolean
        val evo: Boolean
        val generation: Long
        val configurationRevision: Long
        val profile: String
        val user: File
        val engineIdentity: String
        fun requireAvailable()
        fun requireProfile(profile: String, path: String)
        fun refresh()
    }

    fun loadRuntimeSettings(schema: String) = Native.runtimeSettings(schema).mapNotNull(::decodeNativeRow)

    fun readRuntimeSettings(schema: String, cache: MutableMap<String, List<RuntimeSetting>>? = null): RawConfig {
        owner.requireAvailable()
        val target = workspaceTarget()
        val groups = cache?.getOrPut(schema) { loadRuntimeSettings(schema) } ?: loadRuntimeSettings(schema)
        requireTarget(target)
        return RawConfig(arrayOf(
            target,
            RawConfig("Groups", groups.map { setting ->
                RawConfig(setting.id, arrayOf(
                    RawConfig("Label", setting.label),
                    RawConfig("Multiple", setting.multiple),
                    RawConfig("Fixed", setting.fixed),
                    RawConfig("Values", setting.values.map { value ->
                        RawConfig(value.id, arrayOf(
                            RawConfig("Label", value.label), RawConfig("Selected", value.selected),
                        ))
                    }.toTypedArray()),
                ))
            }.toTypedArray()),
        ))
    }

    fun selectRuntimeSetting(command: RawConfig, checkCancelled: () -> Unit) {
        val target = command.findByName("Target") ?: error("缺少输入设置操作目标")
        checkCancelled()
        requireTarget(target)
        val schema = command.findByName("Schema")?.value ?: error("缺少输入方案")
        val group = command.findByName("Group")?.value ?: error("缺少设置组")
        val selected = command.findByName("Values")?.subItems.orEmpty().map { it.name }
        val setting = Native.runtimeSettings(schema).mapNotNull(::decodeNativeRow)
            .firstOrNull { it.id == group } ?: error("该方案设置已变更")
        require(!setting.fixed && (setting.multiple || selected.size == 1) &&
            selected.distinct().size == selected.size &&
            selected.all { id -> setting.values.any { it.id == id } }) { "无效的方案设置" }
        checkCancelled()
        requireTarget(target)
        check(Native.selectRuntimeSetting(schema, group, selected.toTypedArray())) { "引擎拒绝设置变更" }
        // Selection is persisted atomically by EVO. Publish the live state while still on owner.
        owner.refresh()
    }

    fun read(schema: String): RawConfig {
        owner.requireAvailable()
        val target = workspaceTarget()
        val state = state(schema) ?: return RawConfig()
        requireTarget(target)
        return RawConfig(arrayOf(
            RawConfig("Schema", state.schemaId),
            RawConfig("File", state.customFile.absolutePath),
            RawConfig("Types", state.types.map { RawConfig(it.option, it.label) }.toTypedArray()),
            RawConfig("Enabled", state.enabled.joinToString("\n")),
            RawConfig("Deployed", state.deployed.joinToString("\n")),
            RawConfig("Selected", state.selected.orEmpty()),
            RawConfig("Reset", state.reset.orEmpty()),
            RawConfig("Editable", owner.evo && state.selectableTypes.isNotEmpty()),
            target,
        ))
    }

    fun select(command: RawConfig, checkCancelled: () -> Unit) {
        val target = command.findByName("Target") ?: error("缺少输入类型操作目标")
        checkCancelled()
        requireTarget(target)
        val schema = command.findByName("Schema")?.value ?: error("缺少输入方案")
        val option = command.findByName("Option")?.value ?: error("缺少输入类型")
        require(owner.evo) { "当前引擎不支持输入类型切换" }
        val current = state(schema) ?: error("当前方案未声明输入类型")
        require(current.selectableTypes.any { it.option == option }) { "该输入类型尚未启用或部署" }
        val previous = current.selected ?: error("无法读取当前输入类型")
        val publicationGeneration = owner.generation
        RimeInputTypesRepository.select(owner.user, option, schema) {
            // Keep cancellation and publication inside the file transaction, including the
            // interval spent in JNI. A rejected operation restores both effective choices.
            checkCancelled()
            requireTarget(target)
            // This is a profile preference, valid across editor focus changes. Native still
            // checks the compiled choice and maintenance state without creating an editor.
            if (!nativeSelect(schema, option, owner.evo, -1)) false else try {
                checkCancelled()
                requireTarget(target)
                if (publicationGeneration == owner.generation) owner.refresh()
                checkCancelled()
                requireTarget(target)
                true
            } catch (failure: Throwable) {
                try {
                    // The owner serializes binding changes. A generation invalidated by another
                    // thread must not prevent restoring the same engine/profile preference.
                    requireRollbackBinding(target)
                    check(nativeSelect(schema, previous, owner.evo, -1)) { "无法恢复原输入类型" }
                    if (!owner.maintenance && publicationGeneration == owner.generation)
                        owner.refresh()
                } catch (rollback: Throwable) {
                    if (rollback !== failure) failure.addSuppressed(rollback)
                }
                throw failure
            }
        }
    }

    /** Called after native initialization/deployment; native cleared its compiled preference map. */
    fun restorePreferences(schemas: List<String>) {
        if (!owner.evo || !owner.started) return
        for (schema in schemas) try {
            val value = state(schema) ?: continue
            val reset = value.reset ?: continue
            if (value.selectableTypes.any { it.option == reset }) nativeSelect(schema, reset, true, -1)
        } catch (error: Exception) {
            // Invalid user YAML must not make an otherwise usable native session unavailable.
            Timber.w(error, "Failed to restore input type preference for %s", schema)
        }
    }

    private fun state(schema: String): RimeInputTypes? {
        val state = RimeInputTypesRepository.read(owner.user, schema) ?: return null
        val deployed = if (owner.evo) nativeState(schema, true).toList() else emptyList()
        return state.copy(deployed = deployed.drop(1), selected = deployed.firstOrNull())
    }

    fun workspaceTarget() = RawConfig("Target", arrayOf(
        RawConfig("Profile", owner.profile), RawConfig("Path", owner.user.canonicalPath),
        RawConfig("Engine", owner.engineIdentity),
        RawConfig("ConfigurationRevision", owner.configurationRevision.toString()),
    ))

    private fun requireTarget(target: RawConfig) {
        owner.requireAvailable()
        require(owner.started && !owner.maintenance) { "引擎正在维护或不可用" }
        requireWorkspace(target)
    }

    fun requireWorkspace(target: RawConfig) {
        require(target.findByName("ConfigurationRevision")?.value == owner.configurationRevision.toString() &&
            target.findByName("Profile")?.value == owner.profile && target.findByName("Path")?.value == owner.user.canonicalPath) {
            "输入方案配置已改变，请重新打开方案列表"
        }
        require(target.findByName("Engine")?.value == owner.engineIdentity) { "输入引擎已改变" }
        owner.requireProfile(target.findByName("Profile")?.value ?: error("缺少工作目录"),
            target.findByName("Path")?.value ?: error("缺少工作目录路径"))
    }

    private fun requireRollbackBinding(target: RawConfig) {
        // Availability can change asynchronously while JNI is running. Roll back only the
        // unchanged live binding; native still enforces its own maintenance safety checks.
        require(owner.started) { "引擎已停止" }
        require(target.findByName("Engine")?.value == owner.engineIdentity) { "输入引擎已改变" }
        require(target.findByName("Profile")?.value == owner.profile &&
            target.findByName("Path")?.value == owner.user.canonicalPath) { "输入方案工作目录已改变" }
    }

    data class SettingValue(val id: String, val label: String, val selected: Boolean)
    data class RuntimeSetting(
        val id: String, val label: String, val multiple: Boolean, val fixed: Boolean,
        val values: List<SettingValue>,
    )

    companion object {
        private fun decodeNativeRow(row: Array<String>): RuntimeSetting? {
            if (row.size < 7 || (row.size - 4) % 3 != 0 || row[2] !in arrayOf("0", "1", "2"))
                return null
            return RuntimeSetting(row[0], row[1], row[2] == "2", row[3] == "1",
                row.drop(4).chunked(3).map { SettingValue(it[0], it[1], it[2] == "1") })
        }

        fun decodeRuntimeSettings(raw: RawConfig): List<RuntimeSetting> =
            raw.findByName("Groups")?.subItems.orEmpty().map { group ->
                RuntimeSetting(group.name, group.findByName("Label")?.value ?: group.name,
                    group.findByName("Multiple")?.value == "True", group.findByName("Fixed")?.value == "True",
                    group.findByName("Values")?.subItems.orEmpty().map {
                        SettingValue(it.name, it.findByName("Label")?.value ?: it.name,
                            it.findByName("Selected")?.value == "True")
                    })
            }

        fun decode(config: RawConfig): RimeInputTypes? {
            val schema = config.findByName("Schema")?.value ?: return null
            val file = config.findByName("File")?.value ?: return null
            fun list(name: String) = config.findByName(name)?.value.orEmpty().lineSequence().filter(String::isNotBlank).toList()
            return RimeInputTypes(
                config.findByName("Types")?.subItems.orEmpty().map { RimeInputType(it.name, it.value) },
                list("Enabled"), config.findByName("Reset")?.value?.takeIf(String::isNotBlank), schema, File(file),
                list("Deployed"), config.findByName("Selected")?.value?.takeIf(String::isNotBlank),
            )
        }
    }
}
