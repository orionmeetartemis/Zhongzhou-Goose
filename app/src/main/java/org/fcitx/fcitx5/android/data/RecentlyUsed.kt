/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication
import timber.log.Timber
import java.util.ArrayDeque

class RecentlyUsed(val type: String, val limit: Int, private val trackFrequency: Boolean = false) {

    companion object {
        // for backwords compatibility only
        const val DIR_NAME = "recently_used"
        const val PREFERENCE_NAME = "picker_recently_used"
    }

    private val sharedPreferences = FcitxApplication.getInstance().directBootAwareContext
        .getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)

    private val maxItems = limit.coerceAtLeast(0)
    private val map = LinkedHashMap<String, Int>(maxItems)
    private val countsKey = "${type}_counts"

    init {
        val migrated = migrate()
        val loadedItems = migrated ?: load()
        val counts = if (trackFrequency && migrated == null) loadCounts() else emptyMap()
        loadedItems.forEach { map[it] = counts[it]?.coerceAtLeast(1) ?: 1 }
        val trimmed = trimToLimit()
        if (trimmed || loadedItems.size != map.size) {
            save()
        }
    }

    val items: List<String> get() = map.keys.reversed()

    fun items(rankByFrequency: Boolean): List<String> =
        if (trackFrequency && rankByFrequency) items.sortedByDescending(map::getValue) else items

    private fun loadCounts(): Map<String, Int> = runCatching {
        sharedPreferences.getString(countsKey, null)?.let { Json.decodeFromString<Map<String, Int>>(it) }.orEmpty()
    }.getOrDefault(emptyMap())

    private fun load(): List<String> {
        val rawValue = sharedPreferences.getString(type, "") ?: ""
        if (rawValue.isEmpty()) {
            return emptyList()
        }
        return try {
            Json.decodeFromString<List<String>>(rawValue)
        } catch (_: Exception) {
            sharedPreferences.edit {
                remove(type)
            }
            emptyList()
        }
    }

    private fun save() {
        sharedPreferences.edit {
            putString(type, Json.encodeToString<List<String>>(map.keys.toList()))
            if (trackFrequency) {
                val counts = map.filterValues { it > 1 }
                if (counts.isEmpty()) remove(countsKey) else putString(countsKey, Json.encodeToString(counts))
            }
        }
    }

    fun insert(item: String) {
        val uses = map.remove(item) ?: 0
        map[item] = if (trackFrequency) uses.coerceAtMost(Int.MAX_VALUE - 1) + 1 else 1
        trimToLimit()
        save()
    }

    /** Remove the oldest entries until the configured recent list bound is satisfied. */
    private fun trimToLimit(): Boolean {
        var trimmed = false
        while (map.size > maxItems) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
            trimmed = true
        }
        return trimmed
    }

    fun migrate(): List<String>? {
        val dir = FcitxApplication.getInstance().directBootAwareContext.filesDir.resolve(DIR_NAME)
        val file = dir.resolve(type)
        if (file.exists()) {
            try {
                val lines = if (maxItems == 0) {
                    emptyList()
                } else {
                    file.useLines { source ->
                        val recent = ArrayDeque<String>()
                        source.forEach { line ->
                            if (recent.size == maxItems) recent.removeFirst()
                            recent.addLast(line)
                        }
                        recent.toList()
                    }
                }
                // save to sharedPreferences before deleting old file
                sharedPreferences.edit {
                    putString(type, Json.encodeToString<List<String>>(lines))
                    if (trackFrequency) remove(countsKey)
                }
                file.delete()
                if (dir.list()?.isEmpty() == true) {
                    dir.delete()
                }
                return lines
            } catch (e: Exception) {
                Timber.w("Failed to migrate RecentlyUsed(type=$type)")
                Timber.w(e)
                return null
            }
        }
        return null
    }
}
