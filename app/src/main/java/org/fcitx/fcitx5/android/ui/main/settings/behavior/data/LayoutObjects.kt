/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils as Layout

/** Names identify layouts on disk. A child selection owns all variants, not just the visible rows. */
internal object LayoutObjects {
    fun validName(name: String) = name.isNotBlank() && name == name.trim() &&
        !name.startsWith("__") && name !in setOf("default", "@builtin", "@wanxiang-number", "constructor", "prototype", ".", "..") &&
        name.none { it.isISOControl() || it in ":/\\" }

    fun owners(d: LayoutDocument) = (d.entries.keys + d.heights.keys + d.landscapeHeights.keys +
        d.auxKeys.keys + d.auxConfigs.keys + d.filterModes.keys).mapTo(linkedSetOf(), Layout::auxBarOwnerKey)

    fun owns(root: String, entry: String) = entry == root || entry.startsWith("$root:")

    private fun layer(map: Map<*, *>): String? {
        if (map["type"] != "layer" || map["mode"] == "back") return null
        return (map["target"] as? String)?.trim()?.takeIf {
            it.isNotEmpty() && !(map["mode"] == "to" && it in setOf("Symbol", "Emoji", "Kaomoji"))
        }
    }

    /** Keep extension primitives as JSON: a large integer must not round through Double. */
    private fun preservedJsonValue(value: JsonElement, field: String? = null): Any? = when (value) {
        is JsonObject -> value.mapValues { (key, child) -> preservedJsonValue(child, key) }
        is JsonArray -> value.map { preservedJsonValue(it) }
        is JsonPrimitive -> if (value.isString && field in setOf("type", "mode", "target")) Layout.toAny(value) else value
    }

    private fun preservedJson(value: Any?): JsonElement = when (value) {
        is JsonElement -> value
        is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to preservedJson(it.value) })
        is List<*> -> JsonArray(value.map(::preservedJson))
        else -> Layout.convertToJsonProperty(value)
    }

    fun resolve(target: String, base: String, known: Set<String>): String? =
        Layout.resolveLayerTarget(target, base, known::contains)

    fun childLabel(old: String, new: String): String =
        if (Layout.isLayerSubModeLabel(old)) Layout.toLayerSubModeLabel(new) else new

    fun targets(d: LayoutDocument, root: String): Map<String, Set<String>> {
        val found = linkedMapOf<String, MutableSet<String>>()
        fun scan(owner: String, value: Any?) {
            when (value) {
                is Map<*, *> -> {
                    layer(value)?.let { found.getOrPut(owner) { linkedSetOf() }.add(it) }
                    value.values.forEach { scan(owner, it) }
                }
                is List<*> -> value.forEach { scan(owner, it) }
            }
        }
        d.entries.forEach { (k, v) -> if (owns(root, k)) scan(k, v) }
        d.auxKeys.forEach { (k, v) -> if (owns(root, k)) scan(k, v) }
        d.auxConfigs.forEach { (k, v) -> if (owns(root, k)) {
            scan(k, v?.t9?.keys)
            v?.disabledJson?.let { scan(k, preservedJsonValue(it)) }
        } }
        return found
    }

    fun referring(d: LayoutDocument, selected: String): Set<String> {
        val known = owners(d)
        return known.map(Layout::baseLayoutNameFromEntryKey).distinct().flatMap { base ->
            targets(d, base).filterValues { values ->
                values.any { raw -> resolve(raw, base, known)?.let { owns(selected, it) } == true }
            }.keys
        }.toSet()
    }

    fun rename(d: LayoutDocument, source: String, name: String): LayoutDocument {
        require(validName(name)) { "名称为空、包含非法字符或使用了保留名" }
        val id = requireNotNull(Layout.parseEntryKey(source))
        require(!id.isSplit && id.subLayout?.let(Layout::isVariantSubModeLabel) != true)
        val target = if (id.subLayout == null) name else "${id.layoutName}:${childLabel(id.subLayout, name)}"
        // A root exists on disk even when it owns only children (no default rows or metadata).
        val known = owners(d).let { it + it.map(Layout::baseLayoutNameFromEntryKey) }
        require(known.any { owns(source, it) }) { "布局不存在" }
        if (source == target) return d
        require(known.none { owns(target, it) }) { "同级名称已存在" }
        require(target != "text_editor" || known.none {
            owns(source, it) && Layout.parseEntryKey(it)?.subLayout != null
        }) { "文本编辑底栏不支持子布局" }
        return transform(d, { true }, source, target, known, preserveReferences = true)
    }

    /** Rebuild only from a snapshot, so name or display-text collisions never leave partial edits. */
    fun transform(
        d: LayoutDocument, include: (String) -> Boolean, source: String, target: String, known: Set<String>,
        copiedChild: Boolean = false, preserveReferences: Boolean = false,
    ): LayoutDocument {
        val from = requireNotNull(Layout.parseEntryKey(source))
        val to = requireNotNull(Layout.parseEntryKey(target))
        fun path(k: String): String = when {
            // A copied default goes under one child, but local layer dependencies
            // remain its siblings. Never serialize a parent:child:grandchild.
            copiedChild && from.subLayout == null && owns(source, k) && Layout.auxBarOwnerKey(k) != source ->
                to.layoutName + k.removePrefix(source)
            owns(source, k) -> target + k.removePrefix(source)
            copiedChild && Layout.baseLayoutNameFromEntryKey(k) == from.layoutName && ':' in k ->
                to.layoutName + k.removePrefix(from.layoutName)
            else -> k
        }
        val renamedKnown = if (preserveReferences) known.mapTo(linkedSetOf(), ::path) else emptySet()
        fun rewrite(key: String, value: Any?): Any? = when (value) {
            is Map<*, *> -> value.entries.associateTo(linkedMapOf<String, Any?>()) { (k, v) ->
                k.toString() to rewrite(key, v)
            }.also { result ->
                val base = Layout.baseLayoutNameFromEntryKey(key)
                layer(value)?.let { raw ->
                    val resolved = resolve(raw, base, known) ?: raw
                    if (path(resolved) != resolved) {
                        val newPath = path(resolved)
                        val localPrefix = "${Layout.baseLayoutNameFromEntryKey(path(key))}:"
                        result["target"] = if (newPath.startsWith(localPrefix + Layout.LAYER_SUBMODE_PREFIX) &&
                            (':' !in raw || Layout.isLayerSubModeLabel(raw))) newPath.removePrefix(localPrefix) else newPath
                    }
                    if (preserveReferences) resolve(raw, base, known)?.let { previous ->
                        val nextBase = Layout.baseLayoutNameFromEntryKey(path(key))
                        require(resolve(result["target"] as String, nextBase, renamedKnown) == path(previous)) {
                            "重命名会改变宏引用对象：$key → $raw（同名布局遮蔽）"
                        }
                    }
                }
                val old = from.subLayout
                val new = to.subLayout
                val labels = result["displayText"] as? Map<*, *>
                if (base == from.layoutName && old != null && new != null && old != new && labels != null && old in labels) {
                    require(new !in labels || labels[new] == labels[old]) { "标签映射冲突：$old → $new" }
                    result["displayText"] = labels.entries.associateTo(linkedMapOf()) { (k, v) ->
                        (if (k == old) new else k.toString()) to v
                    }
                }
            }
            is List<*> -> value.map { rewrite(key, it) }.toMutableList()
            else -> value
        }
        @Suppress("UNCHECKED_CAST")
        fun cell(k: String, map: Map<String, Any?>) = rewrite(k, map) as Map<String, Any?>
        fun <T> move(map: Map<String, T>, copy: (String, T) -> T = { _, v -> v }) =
            map.filterKeys(include).entries.associate { (k, v) -> path(k) to copy(k, v) }
        return LayoutDocument(
            move(d.entries) { k, rows -> rows.map { row -> row.map { cell(k, it) } } },
            move(d.heights), move(d.landscapeHeights),
            move(d.auxConfigs) { k, config ->
                config?.copy(
                    t9 = config.t9?.run { copy(keys = keys.map { cell(k, it) }).immutableCopy() },
                    disabledJson = config.disabledJson?.let {
                        preservedJson(rewrite(k, preservedJsonValue(it))) as JsonObject
                    },
                )
            },
            move(d.auxKeys) { k, keys -> keys.map { cell(k, it) } }, move(d.filterModes),
        )
    }
}

/** A detached clipboard kept in the editor ViewModel, never a path into another profile. */
internal class LayoutClipboard private constructor(
    val profile: String, val root: String, private val document: LayoutDocument,
    private val defaultOnly: Boolean = false,
) {
    private val id = requireNotNull(Layout.parseEntryKey(root))
    val child get() = defaultOnly || id.subLayout != null
    val name get() = id.subLayout?.let(Layout::childNameFromLayerLabel) ?: id.layoutName
    fun label(name: String) = if (defaultOnly) name else id.subLayout?.let { LayoutObjects.childLabel(it, name) }

    /** Promote only the root's own rows and metadata to a child, not all its schemas. */
    fun forChild(): LayoutClipboard {
        if (child) return this
        require(root in document.entries || "$root:__variant__:split" in document.entries) {
            "源布局没有默认排列，请先复制具体子布局"
        }
        val mode = document.filterModes[root] ?: CandidateFilterMode.PINYIN
        // Absence of a bar on a standalone layout means off, not inherit from the new parent.
        return LayoutClipboard(profile, root, document.copy(
            auxConfigs = document.auxConfigs + (root to document.auxConfigs[root]?.copy(filterMode = mode)),
            filterModes = document.filterModes + (root to mode),
        ), defaultOnly = true)
    }

    private fun includes(owner: String, key: String) = if (defaultOnly && owner == root)
        Layout.auxBarOwnerKey(key) == root else LayoutObjects.owns(owner, key)

    private val known = LayoutObjects.owners(document)
    private val dependencies = linkedSetOf<String>()
    private val missing = linkedSetOf<String>()
    private var cycle: String? = null
    init {
        val done = mutableSetOf<String>()
        val path = linkedSetOf<String>()
        fun visit(key: String) {
            if (key in path) { cycle = (path.toList() + key).joinToString(" → "); return }
            if (!done.add(key)) return
            require(path.size < 64) { "布局依赖层数过多" }
            path += key
            LayoutObjects.targets(document, key).forEach { (entry, refs) ->
                if (!includes(key, entry)) return@forEach
                val base = Layout.baseLayoutNameFromEntryKey(entry)
                for (raw in refs) {
                    val resolved = LayoutObjects.resolve(raw, base, known)
                    if (resolved == null) { missing += raw; continue }
                    val parent = Layout.baseLayoutNameFromEntryKey(resolved)
                    val dep = if (child && parent == id.layoutName && ':' in resolved) resolved else parent
                    if (dep == key || includes(key, resolved)) continue
                    if (dep != root) dependencies += dep
                    visit(dep)
                }
            }
            path.remove(key)
        }
        visit(root)
    }

    private fun mapped(key: String, base: String) = if (child && key.startsWith("${id.layoutName}:"))
        base + key.removePrefix(id.layoutName) else key

    fun describe(base: String): String = buildList {
        if (dependencies.isNotEmpty()) add("依赖：" + dependencies.joinToString { mapped(it, base) })
        if (missing.isNotEmpty()) add("源文件缺少：" + missing.joinToString())
        cycle?.let { add("循环引用：$it") }
    }.joinToString("\n")

    fun paste(target: LayoutDocument, parent: String, newName: String, linkExisting: Boolean): LayoutDocument {
        require(LayoutObjects.validName(newName)) { "名称为空、包含非法字符或使用了保留名" }
        require(cycle == null) { "循环引用：$cycle" }
        val dest = if (child) "$parent:${label(newName)}" else newName
        if (child) {
            require(parent.isNotBlank() && ':' !in parent) { "请选择顶层布局作为父级" }
            require(parent != "text_editor") { "文本编辑底栏不支持子布局" }
        }
        val existing = LayoutObjects.owners(target)
        if (child) {
            require(existing.any { LayoutObjects.owns(parent, it) }) { "请选择已有的父布局" }
            LayoutHeightOverrides.requireCopyable(root, dest, document.heights, document.landscapeHeights,
                target.heights, target.landscapeHeights)
        } else require(dest != "text_editor" || known.none {
            LayoutObjects.owns(root, it) && Layout.parseEntryKey(it)?.subLayout != null
        }) { "文本编辑底栏不支持子布局" }
        require(existing.none { LayoutObjects.owns(dest, it) }) { "目标名称已存在：$dest" }
        val include = linkedSetOf(root)
        for (dep in dependencies) {
            val name = mapped(dep, parent)
            require(!LayoutObjects.owns(dest, name) && !LayoutObjects.owns(name, dest)) { "依赖与目标冲突：$name" }
            if (existing.any { LayoutObjects.owns(name, it) }) {
                require(linkExisting) { "同名依赖：$name，请选择关联已有对象" }
            } else include += dep
        }
        require(missing.isEmpty() || linkExisting) { "缺少依赖：${missing.joinToString()}" }
        val added = LayoutObjects.transform(document, { k -> include.any { includes(it, k) } },
            root, dest, known, copiedChild = child)
        val result = LayoutDocument(target.entries + added.entries, target.heights + added.heights,
            target.landscapeHeights + added.landscapeHeights, target.auxConfigs + added.auxConfigs,
            target.auxKeys + added.auxKeys, target.filterModes + added.filterModes)
        val rows = result.entries.keys.mapTo(mutableSetOf(), Layout::auxBarOwnerKey)
        val roots = include.map { if (it == root) dest else mapped(it, parent) }
        for (current in roots) LayoutObjects.targets(added, current).forEach { (key, values) ->
            val base = Layout.baseLayoutNameFromEntryKey(key)
            values.forEach { raw ->
                require(LayoutObjects.resolve(raw, base, rows) != null) { "目标文件缺少可用的布局：$raw" }
            }
        }
        return result
    }

    companion object {
        fun capture(profile: String, d: LayoutDocument, selected: String): LayoutClipboard {
            val root = Layout.auxBarOwnerKey(selected)
            require(LayoutObjects.owners(d).any { LayoutObjects.owns(root, it) }) { "未找到选中的布局" }
            val base = Layout.baseLayoutNameFromEntryKey(root)
            if (root == base) return LayoutClipboard(profile, root, d)
            // A child must not start inheriting the destination parent's unrelated settings.
            val auxSource = if (root in d.auxConfigs) root else base
            val mode = d.filterModes[root] ?: d.filterModes[base] ?: CandidateFilterMode.PINYIN
            fun frozen(horizontal: Boolean): Map<String, Int> {
                val values = if (horizontal) d.landscapeHeights else d.heights
                val height = LayoutHeightOverrides.resolve(root, d.heights, d.landscapeHeights, horizontal)
                return if (height != null) values + (root to height) else values - root
            }
            val split = ":__variant__:split"
            val rows = d.entries.toMutableMap()
            if (root !in rows) d.entries[base]?.let { rows[root] = it }
            if (root + split !in rows) d.entries[base + split]?.let { rows[root + split] = it }
            val snapshot = d.copy(
                entries = rows,
                heights = frozen(false), landscapeHeights = frozen(true),
                auxConfigs = d.auxConfigs + (root to d.auxConfigs[auxSource]?.copy(filterMode = mode)),
                auxKeys = d.auxKeys + (root to d.auxKeys[auxSource].orEmpty()),
                filterModes = d.filterModes + (root to mode),
            )
            return LayoutClipboard(profile, root, snapshot)
        }
    }
}
