/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.core.KeyCodec
import org.fcitx.fcitx5.android.data.theme.IconTheme
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.normalizeSharedKeyLetters
import org.fcitx.fcitx5.android.input.voice.js.JsAppButtonBinding
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutObjects
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.LayoutKeyOperations
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils

/** Metadata belongs to the ordinary entry, including when the edited rows are split. */
internal fun Map<String, CandidateFilterMode>.effectiveFilterMode(owner: String): CandidateFilterMode =
    this[owner] ?: this[LayoutJsonUtils.baseLayoutNameFromEntryKey(owner)] ?: CandidateFilterMode.PINYIN

/** All mutations are on a detached copy. A failed operation never changes the editor. */
internal object LayoutAssistantPatch {
    data class Result(val document: LayoutDocument, val changes: List<String>)
    private val keyTypes = setOf("AlphabetKey", "CapsKey", "LayoutSwitchKey", "CommaKey", "LanguageKey", "SpaceKey", "SymbolKey", "ReturnKey", "BackspaceKey", "NumPadKey", "MiniSpaceKey", "PlaceholderKey", "StickyModifierKey", "MacroKey")
    private val colors = setOf("backgroundColor", "textColor", "altTextColor", "activeBackgroundColor", "activeTextColor", "shadowColor")
    private val monetColors = colors.mapTo(mutableSetOf()) { it + "Monet" }
    private val actions = setOf("tap", "swipeUp", "swipeDown", "swipe", "longPress")
    private val fields = setOf("type", "main", "alt", "displayText", "sharedLetters", "label", "subLabel", "modifier", "sym", "transparent", "weight", "rowHeightPercent", "splitAfter", "splitRowDisabled", "swipeUpLabel", "swipeDownLabel", "swipeLabel", "altLabel", "longPressLabel", "iconSlot", "independentColor", "composeOverride") + colors + monetColors + actions
    private val boolFields = setOf("transparent", "splitAfter", "splitRowDisabled", "independentColor")
    private val gridFields = setOf("column", "columnSpan", "rowSpan")
    private val editingFields = fields + gridFields
    private val sectionGeometry = gridFields + setOf("row", "gridColumns", "gridRows", "gridRowHeights")
    private val dualSwipe = setOf("MacroKey", "StickyModifierKey", "CapsKey", "LayoutSwitchKey", "SymbolKey", "ReturnKey", "BackspaceKey")
    private val appIds = setOf("undo", "redo", "cursor_move", "floating_toggle", "split_keyboard", "key_alt_labels_toggle", "clipboard", "emoji", "voice_input", "theme_toggle", "random_theme", "language_switch", "theme", "icon_theme", "input_method_options", "switch_input_method", "rime_schema_menu", "reload_config", "virtual_keyboard", "one_handed_keyboard", "edit_text_keyboard_layout", "text_keyboard_layout_file_select", "text_keyboard_layout_profiles", "ai_assistant", "js_tools", "browse_user_data_dir", "settings_global_options", "settings_input_methods", "settings_candidates_window", "settings_clipboard", "settings_symbol", "settings_input_stats", "settings_js_plugins", "settings_scheme_updates", "settings_data_backup", "settings_advanced", "settings_developer", "settings_about", "settings_license", "edit_fontset", "more")
    private const val MAX_AUX_KEYS = 64
    private const val DEFAULT_AUX_SIZE_PERCENT = 15f
    private val modifierNames = setOf("Ctrl_L", "Ctrl_R", "Alt_L", "Alt_R", "Shift_L", "Shift_R", "Meta_L", "Meta_R", "Super_L", "Super_R", "Hyper_L", "Hyper_R", "Mode_switch", "ISO_Level3_Shift", "ISO_Level5_Shift")

    fun apply(base: LayoutDocument, entryKey: String, operations: JsonArray, isTextEditingLayout: Boolean = defaultTextEditingEntry(entryKey), jsAppActionIds: Set<String> = emptySet(), menus: () -> LayoutMenuTargets = { LayoutMenuTargets() }): Result {
        require(operations.size in 1..64) { "Expected 1–64 operations" }
        require(operations.toString().length <= 256 * 1024) { "Proposal is too large" }
        val rows = requireNotNull(base.entries[entryKey]) { "The target entry no longer exists" }
            .map { row -> row.map { copyMap(it) }.toMutableList() }.toMutableList()
        // Legacy editing grids use the array index as the row. Explicit grid sections
        // share the span fields but keep their own coordinates as read-only metadata.
        val editing = !rows.any(LayoutJsonUtils::hasGridMetadata) &&
            (isTextEditingLayout || rows.any { row -> row.any { key -> gridFields.any { it in key } } })
        val writable = if (editing) editingFields else fields
        val heights = base.heights.toMutableMap()
        val landscape = base.landscapeHeights.toMutableMap()
        val filterModes = base.filterModes.toMutableMap()
        val auxConfigs = base.auxConfigs.toMutableMap()
        val auxKeys = base.auxKeys.mapValues { (_, keys) -> keys.map { copyMap(it) }.toMutableList() }.toMutableMap()
        val touchedAux = mutableSetOf<String>()
        val changes = mutableListOf<String>()
        operations.forEachIndexed { index, element ->
            val op = element as? JsonObject ?: error("Operation "+index+" must be an object")
            fun allowed(vararg names: String) = require(op.keys.all { it in names || it == "type" }) { "Unknown operation field" }
            fun row(name: String = "row", insert: Boolean = false): Int = integer(op[name], name).also {
                require(it in 0..(rows.size - if (insert) 0 else 1)) { "Row index is outside the current entry" }
            }
            fun column(r: Int, name: String = "column", insert: Boolean = false): Int = integer(op[name], name).also {
                require(it in 0..(rows[r].size - if (insert) 0 else 1)) { "Key index is outside the row" }
            }
            when (val type = string(op["type"], "type")) {
                "update_key" -> {
                    allowed("row", "column", "set", "remove")
                    val r = row(); val c = column(r)
                    val old = rows[r][c]
                    val set = op["set"] as? JsonObject ?: error("set must be an object")
                    require(set.keys.all { it in writable }) { "Unknown key field in set" }
                    val remove = (op["remove"] as? JsonArray)?.map { string(it, "remove") }.orEmpty()
                    require(op["remove"] == null || op["remove"] is JsonArray) { "remove must be an array" }
                    require(remove.all { it in writable } && remove.none { it in set }) { "Invalid remove fields" }
                    val next = copyMap(old)
                    remove.forEach(next::remove)
                    set.forEach { (k, v) -> next[k] = fromJson(v) }
                    preserveOverrideExtensions(next, old)
                    validateKey(next, base, entryKey, editing = editing, previous = old, jsAppActionIds = jsAppActionIds,
                        menus = menus, rowMetadata = LayoutJsonUtils.rowMetadata(rows[r]))
                    val editsRowMarker = "splitRowDisabled" in set || "splitRowDisabled" in remove
                    require(!editsRowMarker || c == 0) { "splitRowDisabled belongs on the first key" }
                    val disabled = if (editsRowMarker) next["splitRowDisabled"] == true else LayoutKeyOperations.isSplitRowDisabled(rows[r])
                    rows[r][c] = next
                    LayoutKeyOperations.setSplitRowDisabled(rows[r], disabled)
                    changes += "update_key: row "+(r+1)+", key "+(c+1)+" — "+(set.keys + remove).joinToString()
                }
                "insert_key" -> {
                    allowed("row", "column", "key")
                    val r = row(); val c = column(r, insert = true)
                    require(!LayoutJsonUtils.hasGridMetadata(rows[r])) {
                        "Cannot insert keys into an explicit grid section"
                    }
                    val rowMetadata = LayoutJsonUtils.rowMetadata(rows[r])
                    val key = newKey(op["key"], null, base, entryKey, editing, jsAppActionIds, menus, rowMetadata)
                    require(c == 0 || !key.containsKey("splitRowDisabled")) { "splitRowDisabled belongs on the first key" }
                    val disabled = if (c == 0 && key.containsKey("splitRowDisabled")) key["splitRowDisabled"] == true else LayoutKeyOperations.isSplitRowDisabled(rows[r])
                    rows[r].add(c, key)
                    LayoutKeyOperations.setSplitRowDisabled(rows[r], disabled)
                    LayoutJsonUtils.setRowMetadata(rows[r], rowMetadata)
                    changes += "insert_key: row "+(r+1)+", key "+(c+1)
                }
                "delete_key" -> {
                    allowed("row", "column")
                    val r = row(); val c = column(r)
                    LayoutKeyOperations.removeKey(rows[r], c)
                    changes += "delete_key: row "+(r+1)+", key "+(c+1)
                }
                "move_key" -> {
                    allowed("fromRow", "fromColumn", "toRow", "toColumn")
                    val from = row("fromRow"); val source = column(from, "fromColumn")
                    val to = row("toRow")
                    require(from == to || (!LayoutJsonUtils.hasGridMetadata(rows[from]) && !LayoutJsonUtils.hasGridMetadata(rows[to]))) {
                        "Cannot move keys across grid sections"
                    }
                    val sourceMetadata = LayoutJsonUtils.rowMetadata(rows[from])
                    val targetMetadata = if (from == to) sourceMetadata else LayoutJsonUtils.rowMetadata(rows[to])
                    val key = copyMap(rows[from][source]).apply {
                        remove("splitRowDisabled")
                        remove(LayoutJsonUtils.ROW_METADATA_FIELD)
                    }
                    LayoutKeyOperations.removeKey(rows[from], source)
                    val dest = column(to, "toColumn", true)
                    if (dest == 0 && rows[to].firstOrNull()?.get("splitRowDisabled") == true) {
                        rows[to][0].remove("splitRowDisabled"); key["splitRowDisabled"] = true
                    }
                    rows[to].add(dest, key)
                    LayoutJsonUtils.setRowMetadata(rows[from], sourceMetadata)
                    if (from != to) LayoutJsonUtils.setRowMetadata(rows[to], targetMetadata)
                    changes += "move_key: "+(from+1)+":"+(source+1)+" → "+(to+1)+":"+(dest+1)
                }
                "replace_row", "insert_row" -> {
                    allowed("row", "keys")
                    val r = row(insert = type == "insert_row")
                    val keys = op["keys"] as? JsonArray ?: error("keys must be an array")
                    require(keys.size in 1..64) { "A row needs 1–64 keys" }
                    val previous = if (type == "replace_row") rows[r] else emptyList()
                    val rowMetadata = LayoutJsonUtils.rowMetadata(previous)
                    val next = keys.mapIndexed { c, value ->
                        newKey(value, previous.getOrNull(c), base, entryKey, editing, jsAppActionIds, menus, rowMetadata)
                    }.toMutableList()
                    if (type == "replace_row") {
                        requireGridReplacement(previous, next)
                        if (previous.firstOrNull()?.get("splitRowDisabled") == true && !next[0].containsKey("splitRowDisabled")) next[0]["splitRowDisabled"] = true
                        rows[r] = next
                        LayoutJsonUtils.setRowMetadata(rows[r], rowMetadata)
                    } else rows.add(r, next)
                    changes += type+": row "+(r+1)+", "+next.size+" keys"
                }
                "delete_row" -> {
                    allowed("row")
                    val r = row(); rows.removeAt(r)
                    changes += "delete_row: row "+(r+1)
                }
                "replace_rows" -> {
                    allowed("rows")
                    val supplied = op["rows"] as? JsonArray ?: error("rows must be an array")
                    require(supplied.size in 1..64) { "Expected 1–64 rows" }
                    val rowMetadata = rows.map(LayoutJsonUtils::rowMetadata)
                    val next = supplied.mapIndexed { r, value ->
                        val keys = value as? JsonArray ?: error("Each row must be an array")
                        require(keys.size in 1..64) { "A row needs 1–64 keys" }
                        val previous = rows.getOrNull(r)
                        keys.mapIndexed { c, key ->
                            newKey(key, previous?.getOrNull(c), base, entryKey, editing, jsAppActionIds, menus, rowMetadata.getOrNull(r))
                        }.toMutableList().also {
                            requireGridReplacement(previous.orEmpty(), it)
                            if (previous?.firstOrNull()?.get("splitRowDisabled") == true && !it[0].containsKey("splitRowDisabled")) it[0]["splitRowDisabled"] = true
                            LayoutJsonUtils.setRowMetadata(it, rowMetadata.getOrNull(r))
                        }
                    }
                    rows.clear(); rows.addAll(next)
                    changes += "replace_rows: "+rows.size+" rows"
                }
                "set_height" -> {
                    allowed("orientation", "value")
                    val destination = when (string(op["orientation"], "orientation")) {
                        "portrait" -> heights
                        "landscape" -> landscape
                        else -> error("Unknown orientation")
                    }
                    require(op.containsKey("value")) { "Missing height value" }
                    val value = op["value"]
                    require(entryKey != TextEditingLayoutResolver.TEXT_EDITOR_LAYOUT) { "text_editor uses a fixed-height bar" }
                    val owner = LayoutJsonUtils.auxBarOwnerKey(entryKey)
                    if (value == JsonNull) destination.remove(owner)
                    else destination[owner] = integer(value, "value").also { require(it in 10..90) { "Height must be 10–90" } }
                    changes += "set_height: "+owner+" / "+string(op["orientation"], "orientation")+" = "+value
                }
                "set_candidate_filter_mode" -> {
                    allowed("value")
                    val owner = LayoutJsonUtils.auxBarOwnerKey(entryKey)
                    val value = op["value"]
                    if (value == JsonNull) {
                        // Remove the override. A literal null on disk would instead select pinyin.
                        filterModes.remove(owner)
                    } else {
                        val name = string(value, "value")
                        filterModes[owner] = CandidateFilterMode.entries.firstOrNull { it.value == name }
                            ?: error("Candidate filter mode must be pinyin or stroke")
                    }
                    auxConfigs[owner]?.let { config ->
                        auxConfigs[owner] = config.copy(filterMode = filterModes.effectiveFilterMode(owner))
                    }
                    changes += "set_candidate_filter_mode: $owner = $value"
                }
                "set_aux_bar" -> {
                    allowed("position", "sizePercent", "tabVisibleCount", "pinLastKey", "clear")
                    val owner = LayoutJsonUtils.auxBarOwnerKey(entryKey)
                    if (op["clear"] == JsonPrimitive(true)) {
                        require(op.keys.none { it != "type" && it != "clear" }) { "clear cannot be combined with other fields" }
                        if (owner == LayoutJsonUtils.baseLayoutNameFromEntryKey(owner)) auxConfigs.remove(owner)
                        else auxConfigs[owner] = null
                        auxKeys.remove(owner)
                        touchedAux += owner
                        changes += "set_aux_bar: "+owner+" — cleared"
                    } else {
                        require(op.containsKey("position") || op.containsKey("sizePercent") || op.containsKey("tabVisibleCount") || op.containsKey("pinLastKey")) { "set_aux_bar needs a field or clear" }
                        val current = auxConfigs[owner]?.takeUnless { it.isDisabled }
                        val position = if (op.containsKey("position")) auxPosition(op["position"]) else current?.position ?: AuxBarPosition.Top
                        val sizePercent = when {
                            op.containsKey("sizePercent") -> auxSizePercent(op["sizePercent"], position)
                            position == AuxBarPosition.AbovePreedit -> 0f
                            else -> current?.sizePercent?.takeIf { it in 5f..95f } ?: DEFAULT_AUX_SIZE_PERCENT
                        }
                        val tabVisibleCount = if (op.containsKey("tabVisibleCount")) auxTabVisibleCount(op["tabVisibleCount"]) else current?.tabVisibleCount ?: AuxBarConfig.DEFAULT_TAB_VISIBLE_COUNT
                        val pinLastKey = if (op.containsKey("pinLastKey")) boolean(op["pinLastKey"], "pinLastKey") else current?.pinLastKey ?: false
                        val next = AuxBarConfig(
                            position = position,
                            sizePercent = sizePercent,
                            tabVisibleCount = tabVisibleCount,
                            pinLastKey = pinLastKey,
                            filterMode = current?.filterMode ?: filterModes.effectiveFilterMode(owner),
                            t9 = current?.t9?.immutableCopy()
                        )
                        require(!next.pinLastKey || next.position == AuxBarPosition.Left || next.position == AuxBarPosition.Right) { "T9 needs the auxiliary bar on the left or right" }
                        auxConfigs[owner] = next
                        touchedAux += owner
                        changes += "set_aux_bar: "+owner+" — "+describeAux(next)
                    }
                }
                "set_aux_keys" -> {
                    allowed("keys")
                    val owner = requireAuxOwner(auxConfigs, entryKey)
                    val supplied = op["keys"] as? JsonArray ?: error("keys must be an array")
                    require(supplied.size in 1..MAX_AUX_KEYS) { "The auxiliary bar needs 1–"+MAX_AUX_KEYS+" keys" }
                    val previous = auxKeys[owner].orEmpty()
                    auxKeys[owner] = supplied.mapIndexed { index, element ->
                        newKey(element, previous.getOrNull(index), base, entryKey, false, jsAppActionIds, menus)
                    }.toMutableList()
                    touchedAux += owner
                    changes += "set_aux_keys: "+owner+" — "+supplied.size+" keys"
                }
                "insert_aux_key" -> {
                    allowed("index", "key")
                    val owner = requireAuxOwner(auxConfigs, entryKey)
                    val keys = auxKeys.getOrPut(owner) { mutableListOf() }
                    require(keys.size < MAX_AUX_KEYS) { "The auxiliary bar supports at most "+MAX_AUX_KEYS+" keys" }
                    val index = integer(op["index"], "index").also {
                        require(it in 0..keys.size) { "Auxiliary key index is outside the bar" }
                    }
                    keys.add(index, newKey(op["key"], null, base, entryKey, false, jsAppActionIds, menus))
                    touchedAux += owner
                    changes += "insert_aux_key: "+owner+" — "+index
                }
                "delete_aux_key" -> {
                    allowed("index")
                    val owner = requireAuxOwner(auxConfigs, entryKey)
                    val keys = auxKeys[owner]?.takeIf { it.isNotEmpty() } ?: error("The auxiliary bar has no keys for this entry")
                    require(keys.size > 1) { "The auxiliary bar cannot be left without keys; clear it instead" }
                    val index = integer(op["index"], "index").also {
                        require(it in 0..keys.lastIndex) { "Auxiliary key index is outside the bar" }
                    }
                    keys.removeAt(index)
                    auxKeys[owner] = keys
                    touchedAux += owner
                    changes += "delete_aux_key: "+owner+" — "+index
                }
                else -> error("Unknown layout operation: "+type)
            }
            require(rows.isNotEmpty() && rows.all { it.isNotEmpty() }) { "The result cannot have empty rows" }
            require(rows.all { row -> row.drop(1).none { it["splitRowDisabled"] == true } }) { "splitRowDisabled belongs on the first key" }
            require(rows.size <= 64 && rows.all { it.size <= 64 } && rows.sumOf { it.size } <= 1024) { "Layout exceeds the size limit" }
            require(touchedAux.all { auxKeys[it].let { keys -> keys == null || keys.size in 1..MAX_AUX_KEYS } }) { "The auxiliary bar supports 1–"+MAX_AUX_KEYS+" keys" }
        }
        require(rows.isNotEmpty() && rows.all { it.isNotEmpty() }) { "The result cannot have empty rows" }
        // A later operation may free weight for an auto key or repair a moved key's weight.
        for (row in rows) {
            if (LayoutJsonUtils.hasGridMetadata(row)) LayoutJsonUtils.layoutRowToJson(row)
            if (LayoutJsonUtils.foxyRowWidths(row) == null) {
                require(row.all { LayoutKeyOperations.isValidLegacyWeight(it["weight"]) }) {
                    "Outside object rows, weight must be a number in 0..1"
                }
            }
        }
        require(toJson(rows).toString().length <= 256 * 1024) { "The target entry exceeds the context size limit" }
        if (editing) {
            require(rows.size <= 32 && rows.sumOf { it.size } <= 512) { "A text-editing layout supports at most 32 rows and 512 keys" }
            require(rows.flatten().all { it["type"] !in setOf("PlaceholderKey", "StickyModifierKey") }) { "Unsupported text-editing key type" }
            val parsed = TextEditingLayoutLoader.fromRows(rows)
            require(parsed != null && parsed.rows.map { it.size } == rows.map { it.size }) { "Invalid text-editing keys or overlapping/out-of-bounds grid cells" }
        }
        require(toJson(auxKeys.filterKeys { it in touchedAux }).toString().length <= 256 * 1024) { "The auxiliary bar exceeds the context size limit" }
        return Result(base.copy(entries = base.entries + (entryKey to rows), heights = heights, landscapeHeights = landscape, auxConfigs = auxConfigs, auxKeys = auxKeys, filterModes = filterModes), changes)
    }

    /** Bulk row replacement may reuse existing grid geometry, but never flatten a grid. */
    private fun requireGridReplacement(
        previous: List<Map<String, Any?>>,
        next: List<Map<String, Any?>>
    ) {
        if (!LayoutJsonUtils.hasGridMetadata(previous)) return
        require(runCatching { LayoutJsonUtils.layoutRowToJson(next) }.isSuccess) {
            "Cannot replace an explicit grid section without preserving its geometry"
        }
    }

    private fun newKey(
        value: JsonElement?, old: Map<String, Any?>?, base: LayoutDocument, entry: String, editing: Boolean,
        jsAppActionIds: Set<String>, menus: () -> LayoutMenuTargets, rowMetadata: Map<String, Any?>? = null
    ): MutableMap<String, Any?> {
        val obj = value as? JsonObject ?: error("A key must be an object")
        val writable = if (editing) editingFields else fields
        require(obj.keys.all { it in writable || (old?.containsKey(it) == true && toJson(old[it]) == obj[it]) }) { "Unknown key field" }
        val result = old?.filterKeys { it !in writable }?.let(::copyMap) ?: mutableMapOf()
        obj.forEach { (k, v) -> if (k in writable) result[k] = fromJson(v) }
        preserveOverrideExtensions(result, old)
        validateKey(result, base, entry, editing = editing, previous = old, jsAppActionIds = jsAppActionIds,
            menus = menus, rowMetadata = rowMetadata)
        return result
    }

    private fun validateKey(
        key: Map<String, Any?>, base: LayoutDocument, entry: String, depth: Int = 0, editing: Boolean = false,
        previous: Map<String, Any?>? = null, jsAppActionIds: Set<String> = emptySet(),
        menus: () -> LayoutMenuTargets = { LayoutMenuTargets() }, rowMetadata: Map<String, Any?>? = null
    ) {
        require(depth <= 1) { "Nested composeOverride is unsupported" }
        require(depth == 0 || key.keys.none { it in sectionGeometry }) { "Grid geometry is not allowed in composeOverride" }
        val writable = if (editing) editingFields else fields
        val type = key["type"] as? String ?: error("Missing key type")
        require(type in keyTypes) { "Unknown key type: "+type }
        key.forEach { (name, value) ->
            when {
                name !in writable -> Unit // Preserved existing extensions are never interpreted.
                value == null && name !in actions && name !in setOf("type", "composeOverride", "displayText") -> Unit
                name in gridFields -> {
                    val max = if (name == "rowSpan") 32 else if (name == "column") 127 else 128
                    number(value, name, if (name == "column") 0.0 else 1.0, max.toDouble())
                    require((value as Number).toDouble() == value.toInt().toDouble()) { name+" must be an integer" }
                }
                name in boolFields -> require(value is Boolean) { name+" must be boolean" }
                name == "weight" && rowMetadata?.get("objectForm") == true ->
                    require(value is Number || value == "auto") { "Object row weight must be a number or auto" }
                name == "weight" -> number(value, name, 0.0, 1.0)
                name == "rowHeightPercent" -> number(value, name, 1.0, 100.0)
                name in colors -> require(LayoutJsonUtils.parseOptionalInt(toJson(value)) != null && (value !is Number || (value.toDouble().isFinite() && value.toDouble() == value.toLong().toDouble() && value.toLong() in Int.MIN_VALUE.toLong()..0xffffffffL))) { "Invalid color: "+name }
                name in monetColors -> require(value is String && value.length <= 80) { "Invalid Monet color" }
                name == "iconSlot" -> {
                    // Custom theme slots remain legal. Only the reserved letter family is enumerated.
                    require(value is String && (value == previous?.get(name) ||
                        (value.isNotBlank() && value == value.trim() && value.length <= 16384 &&
                            (!value.startsWith("keys.letter.", ignoreCase = true) ||
                                value in IconTheme.LETTER_SLOTS || value in IconTheme.LOWERCASE_LETTER_SLOTS)))) {
                        "Use keys.letter.a–z or keys.letter.lowercase.a–z for letter slots"
                    }
                }
                name == "sharedLetters" -> require(type == "MacroKey" && value is List<*> &&
                    normalizeSharedKeyLetters(value) != null) { "sharedLetters needs 1–4 distinct ASCII letters" }
                name == "displayText" -> {
                    val oldLabels = previous?.get(name) as? Map<*, *>
                    require(value is String || (value is Map<*, *> && value.all { (label, text) ->
                        label is String && text is String && (label.isEmpty() || label == "default" ||
                            LayoutObjects.validName(label) || oldLabels?.get(label) == text)
                    })) { "displayText must be text or schema/text pairs" }
                }
                name in actions -> {
                    // Only this original key and action field may retain an unknown legacy value.
                    val unchanged = previous != null && type == previous["type"] && previous.containsKey(name) && toJson(previous[name]) == toJson(value)
                    if (!unchanged && name == "longPress" && value is Map<*, *> && "popupKey" in value) {
                        require(!editing && type != "PlaceholderKey" && value.keys == setOf("popupKey") &&
                            value["popupKey"] in menus().popupKeys) { "Choose an existing popup key" }
                    } else if (!unchanged) validateAction(value, base, entry, editing, jsAppActionIds, menus)
                }
                name == "composeOverride" -> {
                    require(depth == 0 && value is Map<*, *>) { "Invalid composeOverride" }
                    val override = copyMap(value.entries.associate { (k, v) -> require(k is String); k to v })
                    val previousOverride = previous?.get("composeOverride") as? Map<*, *>
                    require(override.all { (k, v) -> k in fields || (previousOverride?.containsKey(k) == true && previousOverride[k] == v) }) { "Unknown composeOverride field" }
                    override.putIfAbsent("type", type)
                    val previousKey = previousOverride?.entries?.associate { (k, v) -> require(k is String); k to v }?.toMutableMap()
                    previousKey?.putIfAbsent("type", previous?.get("type"))
                    validateKey(override, base, entry, depth + 1, editing, previousKey, jsAppActionIds, menus)
                }
                name == "sym" -> require((value is Number && value.toDouble().isFinite() && value.toDouble() == value.toInt().toDouble()) || (value is String && LayoutJsonUtils.resolveKeysym(value) != null)) { "Invalid NumPad keysym" }
                else -> require(value is String && value.length <= 16384) { name+" must be text" }
            }
        }
        fun nonblank(name: String) = require((key[name] as? String)?.isNotBlank() == true) { name+" must not be empty" }
        when (type) {
            "AlphabetKey" -> {
                nonblank("main")
                val alt = key["alt"]
                require((key["main"] as String).length == 1 && (alt == null || alt is String && alt.length <= 1)) {
                    "AlphabetKey needs one UTF-16 unit for main and at most one for alt"
                }
            }
            "MacroKey" -> if (key["sharedLetters"] == null) {
                nonblank("label")
                require(key["tap"] != null) { "MacroKey requires tap or sharedLetters" }
            }
            "StickyModifierKey" -> require(key["modifier"] in setOf("ctrl", "shift", "alt")) { "Invalid sticky modifier" }
            "LayoutSwitchKey", "SymbolKey", "NumPadKey" -> nonblank("label")
        }
        val editingKey = if (editing) LayoutJsonUtils.parseKeyJson(toJson(key).jsonObject)?.let(LayoutJsonUtils::createKeyDef) else null
        require("tap" !in key || type == "MacroKey" || (editingKey != null && editingKey.behaviors.none { it is KeyDef.Behavior.Press })) { "This key type does not consume custom tap" }
        require(("swipeUp" !in key && "swipeDown" !in key) || type in dualSwipe) { "This key type does not consume directional swipe macros" }
        require("longPress" !in key || (key["longPress"] as? Map<*, *>)?.containsKey("popupKey") == true || type in setOf("MacroKey", "StickyModifierKey") || (editingKey != null && editingKey.behaviors.none { it is KeyDef.Behavior.LongPress })) { "This key type does not consume custom longPress" }
        require("swipe" !in key || type in dualSwipe || type == "SpaceKey") { "This key type does not consume swipe" }
    }

    private fun resolvesLayerTarget(target: String, baseName: String, base: LayoutDocument): Boolean {
        val parsed = LayoutJsonUtils.parseEntryKey(target) ?: return false
        val normalized = target.trim()
        val bareLayer = LayoutJsonUtils.isLayerSubModeLabel(target)
        val validBase = parsed.layoutName == "default" || LayoutObjects.validName(parsed.layoutName)
        val validChild = parsed.subLayout?.let {
            LayoutObjects.validName(if (bareLayer) it else LayoutJsonUtils.childNameFromLayerLabel(it))
        } ?: true
        if (target != normalized || parsed.isSplit || !(bareLayer || validBase) || !validChild) return false

        return LayoutJsonUtils.resolveLayerTarget(normalized, baseName, base.entries::containsKey) != null
    }

    private fun validateAction(value: Any?, base: LayoutDocument, entry: String, editing: Boolean, jsAppActionIds: Set<String>, menus: () -> LayoutMenuTargets) {
        val action = value as? Map<*, *> ?: error("An action must be an object")
        require(action.keys == setOf("macro")) { "Only macro actions are supported" }
        val steps = action["macro"] as? List<*> ?: error("macro must be an array")
        require(steps.size in 1..64) { "A macro needs 1–64 steps" }
        steps.forEach { raw ->
            val step = raw as? Map<*, *> ?: error("A macro step must be an object")
            fun allowed(vararg names: String) = require(step.keys.all { it in names || it == "type" }) { "Unknown macro step field" }
            fun text(name: String): String = (step[name] as? String)?.takeIf { it.isNotEmpty() } ?: error("Missing macro "+name)
            fun refs(name: String, modifier: Boolean = false) {
                val list = step[name] as? List<*> ?: error(name+" must be an array")
                require(list.size in 1..16) { "Expected 1–16 key references" }
                list.forEach { keyRef(it, modifier) }
            }
            when (val type = step["type"] as? String) {
                "tap", "down", "up" -> { allowed("keys"); refs("keys") }
                "text" -> { allowed("text"); require(text("text").length <= 16384) { "Macro text too long" } }
                "edit" -> { allowed("action"); require(text("action") in setOf("copy", "cut", "paste", "selectAll", "undo", "redo") || (editing && text("action") in setOf("toggleSelection", "toggle_selection"))) { "Unknown edit action" } }
                "app" -> {
                    allowed("id")
                    val id = text("id")
                    require(id in appIds || (id in jsAppActionIds && JsAppButtonBinding.decode(id) != null) ||
                        (id.startsWith(org.fcitx.fcitx5.android.input.popup.FOLDER_PREFIX) && id in menus().folderIds)) { "Unknown app action" }
                }
                "shortcut" -> { allowed("modifiers", "key"); refs("modifiers", true); keyRef(step["key"], false) }
                "layer" -> {
                    allowed("mode", "target")
                    val mode = text("mode"); require(mode in setOf("to", "osl", "back")) { "Unknown layer mode" }
                    require(!step.containsKey("target") || step["target"] is String) { "Layer target must be text" }
                    val target = step["target"] as? String ?: ""
                    require(mode == "back" || step["target"] is String) { "Layer target required" }
                    require(mode != "osl" || target.isNotBlank()) { "Layer target required" }
                    if (mode != "back" && target.isNotEmpty()) {
                        val baseName = LayoutJsonUtils.baseLayoutNameFromEntryKey(entry)
                        val panels = setOf("Symbol", "Emoji", "Kaomoji")
                        require(if (target in panels) mode == "to" else resolvesLayerTarget(target, baseName, base)) {
                            "Layer target does not exist in this profile"
                        }
                    }
                }
                else -> error("Unknown macro step: "+type)
            }
        }
    }

    private fun defaultTextEditingEntry(entry: String): Boolean {
        val parsed = LayoutJsonUtils.parseEntryKey(entry)
        return entry == TextEditingLayoutResolver.TEXT_EDITOR_LAYOUT ||
            TextEditingLayoutResolver.isEditorLayerLabel(parsed?.subLayout ?: parsed?.layoutName ?: entry)
    }

    private fun preserveOverrideExtensions(key: MutableMap<String, Any?>, previous: Map<String, Any?>?) {
        val old = previous?.get("composeOverride") as? Map<*, *> ?: return
        val current = key["composeOverride"] as? Map<*, *> ?: return
        val next = copyMap(current.entries.associate { (k, v) -> require(k is String); k to v })
        old.forEach { (k, v) ->
            require(k is String)
            if (k !in fields) {
                require(!next.containsKey(k) || next[k] == v) { "Existing composeOverride extensions must be preserved" }
                next[k] = copyValue(v)
            }
        }
        key["composeOverride"] = next
    }

    private fun keyRef(value: Any?, modifier: Boolean) {
        val ref = value as? Map<*, *> ?: error("KeyRef must be an object")
        require(ref.size == 1) { "KeyRef must have exactly one field" }
        when {
            ref.containsKey("fcitx") -> {
                val name = ref["fcitx"] as? String ?: error("fcitx must be text")
                // BaseKeyboard's shortcut grammar accepts Ctrl_L/Ctrl_R, whereas the X11
                // catalogue uses Control_L/Control_R. Validate these by their runtime role.
                if (modifier) require(name in modifierNames) { "Not a shortcut modifier" }
                else require(name.length in 1..64 && KeyCodec.parse(name).sym != 0) { "Unknown Fcitx key name" }
            }
            ref.containsKey("android") -> {
                val code = ref["android"] as? Number ?: error("android must be an integer")
                require(code.toDouble().isFinite() && code.toDouble() == code.toInt().toDouble() && code.toInt() in 1..304) { "Invalid Android keycode" }
                if (modifier) require(code.toInt() in setOf(57, 58, 59, 60, 63, 113, 114, 117, 118)) { "Not an Android modifier key" }
            }
            else -> error("Unknown KeyRef field")
        }
    }

    private fun requireAuxOwner(configs: Map<String, AuxBarConfig?>, entryKey: String): String {
        val owner = LayoutJsonUtils.auxBarOwnerKey(entryKey)
        require(configs[owner]?.let { !it.isDisabled } == true) { "Configure the auxiliary bar before editing its keys" }
        return owner
    }

    private fun auxPosition(value: JsonElement?): AuxBarPosition = when (val name = string(value, "position")) {
        "top" -> AuxBarPosition.Top
        "bottom" -> AuxBarPosition.Bottom
        "left" -> AuxBarPosition.Left
        "right" -> AuxBarPosition.Right
        "above_preedit" -> AuxBarPosition.AbovePreedit
        else -> error("Unknown auxiliary bar position: "+name)
    }

    private fun auxSizePercent(value: JsonElement?, position: AuxBarPosition): Float {
        if (position == AuxBarPosition.AbovePreedit) return 0f
        val size = (value as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull ?: error("sizePercent must be numeric")
        require(size.isFinite()) { "sizePercent must be finite" }
        return size.coerceIn(5f, 95f)
    }

    private fun auxTabVisibleCount(value: JsonElement?): Float {
        val count = (value as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull ?: error("tabVisibleCount must be numeric")
        require(count.isFinite()) { "tabVisibleCount must be finite" }
        return AuxBarConfig.normalizeTabVisibleCount(count)
    }

    private fun describeAux(config: AuxBarConfig): String = config.position.name.lowercase()+" / "+config.sizePercent+"% / tabs "+config.tabVisibleCount+(if (config.pinLastKey) " / t9" else "")

    private fun boolean(value: JsonElement?, name: String): Boolean = (value as? JsonPrimitive)?.booleanOrNull ?: error(name+" must be true or false")

    private fun number(value: Any?, name: String, min: Double, max: Double) {
        val n = (value as? Number)?.toDouble() ?: error(name+" must be numeric")
        require(n.isFinite() && n in min..max) { name+" is outside its range" }
    }
    private fun integer(value: JsonElement?, name: String): Int = (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: error(name+" must be an integer")
    private fun string(value: JsonElement?, name: String): String = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error(name+" must be text")
    internal fun toJson(value: Any?): JsonElement = LayoutJsonUtils.convertToJsonProperty(value)
    private fun fromJson(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonObject -> value.mapValues { fromJson(it.value) }.toMutableMap()
        is JsonArray -> value.map(::fromJson).toMutableList()
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.intOrNull ?: value.longOrNull ?: value.doubleOrNull ?: error("Invalid JSON number")
    }
    private fun copyMap(value: Map<String, Any?>): MutableMap<String, Any?> = value.mapValues { copyValue(it.value) }.toMutableMap()
    private fun copyValue(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries.associate { (k, v) -> require(k is String); k to copyValue(v) }.toMutableMap()
        is List<*> -> value.map(::copyValue).toMutableList()
        else -> value
    }
}
