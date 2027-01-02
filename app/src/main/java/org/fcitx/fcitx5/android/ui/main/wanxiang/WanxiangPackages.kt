/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.wanxiang

import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.data.WanxiangProtection

/** Public release asset protocol; no upstream updater code or runtime is bundled. */
@Serializable
internal data class WanxiangSelection(
    // Existing Base preferences and queued jobs omit the default scheme from JSON.
    val scheme: Scheme = Scheme.BASE,
    val auxiliary: String = "zrm",
    val channel: Channel = Channel.STABLE,
    val source: Source = Source.CNB,
    val scope: Scope = Scope.ALL,
    val protection: String = WanxiangProtection.DEFAULT,
    val extraDictionaries: List<String> = emptyList(),
    val evoComponents: List<WanxiangPackage.Kind>? = null,
    // Already queued selections must retain their original install behavior.
    val autoMountExtras: Boolean? = null,
    val githubProxyPrefix: String = "",
) {
    enum class Scheme { BASE, PRO, LITE, PURE, EVO }
    enum class Channel { STABLE, PREVIEW }
    enum class Source { CNB, GITHUB }
    enum class Scope { ALL, SCHEME, DICTIONARY, MODEL, EXTRA }

    fun selectedEvoComponents(): List<WanxiangPackage.Kind> = evoComponents
        ?: EVO_COMPONENTS.filter { scope == Scope.ALL || scope.name == it.name }

    fun packages(): List<WanxiangPackage> {
        require(auxiliary in auxiliaryCodes)
        WanxiangProtection(protection)
        require(extraDictionaries.size <= 200 && extraDictionaries.distinct().size == extraDictionaries.size &&
            extraDictionaries.all { it.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}")) }) { "无效附加词库" }
        if (scheme == Scheme.EVO) {
            val selected = selectedEvoComponents()
            require(selected.distinct().size == selected.size && selected.all { it in EVO_COMPONENTS })
            val packages = EVO_COMPONENTS.filter { it in selected }
                .map { kind -> if (kind == WanxiangPackage.Kind.MODEL)
                    WanxiangPackage(kind, EVO_MODEL_NAME, EVO_MODEL_URL, EVO_MODEL_FALLBACK_URL)
                else WanxiangPackage(kind, EVO_ARCHIVE_NAME, EVO_ARCHIVE_URL) }
            return packages + extraPackages()
        }
        val variant = when (scheme) {
            Scheme.PRO -> "$auxiliary-fuzhu"
            else -> scheme.name.lowercase(java.util.Locale.ROOT)
        }
        val schema = "rime-wanxiang-$variant.zip"
        val dictionary = if (scheme == Scheme.PRO) "pro-$variant-dicts.zip" else "$variant-dicts.zip"
        fun url(kind: WanxiangPackage.Kind, name: String): String = when (source) {
            Source.GITHUB -> when (kind) {
                WanxiangPackage.Kind.MODEL -> "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/$name"
                WanxiangPackage.Kind.SCHEME -> if (channel == Channel.STABLE)
                    "https://github.com/amzxyz/rime-wanxiang/releases/latest/download/$name"
                else "https://github.com/amzxyz/rime-wanxiang/releases/download/dict-nightly/$name"
                WanxiangPackage.Kind.DICTIONARY -> "https://github.com/amzxyz/rime-wanxiang/releases/download/dict-nightly/$name"
                WanxiangPackage.Kind.EXTRA -> "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/wanxiang/dicts/$name"
            }
            Source.CNB -> {
                val release = when (kind) {
                    WanxiangPackage.Kind.MODEL -> "download/model"
                    WanxiangPackage.Kind.SCHEME -> if (channel == Channel.STABLE) "latest/download" else "download/v1.0.0"
                    WanxiangPackage.Kind.DICTIONARY -> "download/v1.0.0"
                    WanxiangPackage.Kind.EXTRA -> error("Extra dictionaries use their own repository")
                }
                "https://cnb.cool/amzxyz/rime-wanxiang/-/releases/$release/$name"
            }
        }
        val main = listOf(
            WanxiangPackage.Kind.SCHEME to schema,
            WanxiangPackage.Kind.DICTIONARY to dictionary,
            WanxiangPackage.Kind.MODEL to MODEL_NAME
        ).filter { (kind, _) -> scope == Scope.ALL || scope.name == kind.name }
            .map { (kind, name) -> WanxiangPackage(kind, name, url(kind, name)) }
        return main + extraPackages()
    }

    private fun extraPackages() =
        if ((scheme == Scheme.EVO && evoComponents != null) ||
            scope in setOf(Scope.ALL, Scope.DICTIONARY, Scope.EXTRA)) extraDictionaries.map {
            WanxiangPackage(WanxiangPackage.Kind.EXTRA, "$it.dict.yaml",
                "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/wanxiang/dicts/$it.dict.yaml")
        } else emptyList()

    companion object {
        val DEFAULT_EVO_COMPONENTS = listOf(WanxiangPackage.Kind.SCHEME, WanxiangPackage.Kind.DICTIONARY)
        val EVO_COMPONENTS = DEFAULT_EVO_COMPONENTS + WanxiangPackage.Kind.MODEL
        const val EVO_ARCHIVE_NAME = "rime-wanxiang-for-librime-evo.zip"
        const val EVO_ARCHIVE_URL = "https://github.com/amzxyz/rime-wanxiang/archive/refs/heads/rime-wanxiang-for-librime-evo.zip"
        const val EVO_MODEL_NAME = "wanxiang-lts-zh-hans.dlm"
        // Release contract: the EVO model must be published at this exact name.
        // Never fall back to the incompatible .gram asset.
        const val EVO_MODEL_URL = "https://cnb.cool/amzxyz/rime-wanxiang/-/releases/download/model/$EVO_MODEL_NAME"
        const val EVO_MODEL_FALLBACK_URL = "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/$EVO_MODEL_NAME"
        const val MODEL_NAME = "wanxiang-lts-zh-hans.gram"
        val auxiliaryCodes = listOf("zrm", "wx", "flypy", "moqi", "hanxin", "shouyou", "shyplus", "tiger", "wubi")
    }
}

internal data class WanxiangPackage(val kind: Kind, val name: String, val url: String, val fallbackUrl: String? = null) {
    fun downloadSources(): List<WanxiangPackage> =
        listOf(copy(fallbackUrl = null)) + listOfNotNull(fallbackUrl?.let { copy(url = it, fallbackUrl = null) })

    // Preserve existing GitHub checkpoints, but never use their ETags or
    // partial bytes against a different origin.
    fun downloadKey(): String = when {
        url == WanxiangSelection.EVO_ARCHIVE_URL -> "evo-branch"
        url == WanxiangSelection.EVO_MODEL_URL -> "MODEL:CNB"
        kind == Kind.EXTRA -> "${kind}:${name}"
        else -> kind.name
    }

    enum class Kind { SCHEME, DICTIONARY, MODEL, EXTRA }
}
