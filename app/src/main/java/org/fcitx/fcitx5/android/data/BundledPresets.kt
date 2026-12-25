/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeFilesManager
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 内置资源（键盘布局 / 主题 / 图标主题 / 弹出定义）安装器。
 *
 * 这些资源随 APK 打包在 `assets/bundled/` 下，首次启动时解包到应用外部
 * 文件目录的对应位置，实现"开箱即用"：
 *
 * - `bundled/keyboard_layouts/TextKeyboardLayout.<名称>.json` → `config/`，并注册对应 profile
 * - `bundled/keyboard_layouts/PopupPreset.json`               → 不落盘，作为运行时默认弹出定义
 * - `bundled/themes/<主题名>.json`                            → `theme/`（自定义主题目录）
 * - `bundled/icon_themes/<主题名>.json`                       → `icon_themes/`
 * - `bundled/fonts/<字体文件名>`                              → `fonts/`（「字体设定」读取的目录）
 *
 * 安装幂等且不覆盖用户修改：每个资源以"asset 路径 + 字节数"为版本标记记录在
 * SharedPreferences 中；默认不覆盖已存在的文件，显式登记更新的资源只在
 * 文件大小和已证上一版 SHA-256 均匹配时替换，保留用户自行修改的版本。
 * 登记更新还记录旧字节数，允许修正旧登记后重试仍存在的原版文件；更新资源须同步登记旧字节数。
 * 目标文件不存在时总是按原名重新写出：用户删除的内置资源会在下次安装时补回，
 * 版本标记只用于判断已存在的文件是否需要更新（见 [installAsset]）。
 */
object BundledPresets {

    private const val PREF_NAME = "bundled_presets"
    private const val KEY_INSTALLED = "installed"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    /** 已处理版本及更新来源标记；用于判断已存在的文件是否需要更新，不阻止补回已删除的文件。 */
    private val handled: MutableSet<String> by lazy {
        prefs.getStringSet(KEY_INSTALLED, emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    private fun mark(vararg tags: String) {
        handled.addAll(tags)
        prefs.edit { putStringSet(KEY_INSTALLED, handled) }
    }

    /** Android assets 无法可靠列举中文文件名，直接维护清单最可靠。 */
    private val layoutAssets = listOf(
        "TextKeyboardLayout.大同-9+18+26keys.json",
        "TextKeyboardLayout.万象EVO九键与14键.json",
        "TextKeyboardLayout.QM-朝花.json",
        "TextKeyboardLayout.Sandy-数字行26+万象九键.json",
        "TextKeyboardLayout.Z-新万象9键+26键.json",
        "TextKeyboardLayout.水彩.json",
        "TextKeyboardLayout.普蓝.json"
    )

    /** 曾安装过的布局只用于识别存量安装，不会再随新安装资源复制。 */
    private val previouslyBundledLayoutAssets = listOf(
        "TextKeyboardLayout.九键布局.json",
        "TextKeyboardLayout.行之-26键.json",
        "TextKeyboardLayout.行之-万象九键v2.json"
    )

    /**
     * 「上一版内置内容」的字节大小，用于区分用户是否改过本地文件：
     * [installAsset] 以这里的登记值筛选，再核对已证原版 SHA-256 才原位替换，
     * 长度不同即视为用户自己编辑过、保留用户版本。
     *
     * 因此每次更新某个资源后，要把这里的值改成**更新前那一版的字节数**
     * （不是新版本的字节数），否则新内容对存量用户永不生效；未登记的
     * 资源则只在目标文件不存在时才写出。
     */
    private val assetSizes = mapOf(
        // 符号表由 SymbolCatalogs 直接读取。这里只登记上一版 Git 和 Windows APK 的原始字节。
        "bundled/symbols/symbols.json" to setOf(34396, 34653),
        "bundled/symbols/emoji.json" to setOf(19622, 19803),
        "bundled/symbols/emoji-search.json" to setOf(340889, 365817),
        "bundled/symbols/kaomoji.json" to setOf(30323, 30411),
        "bundled/keyboard_layouts/TextKeyboardLayout.万象EVO九键与14键.json" to setOf(47140, 49224),
        "bundled/keyboard_layouts/TextKeyboardLayout.QM-朝花.json" to setOf(75300),
        "bundled/keyboard_layouts/TextKeyboardLayout.大同-9+18+26keys.json" to setOf(13777),
        "bundled/keyboard_layouts/TextKeyboardLayout.Sandy-数字行26+万象九键.json" to setOf(36265),
        "bundled/icon_themes/谷歌.json" to setOf(68073),
        // 成套主题：保留既有登记、HEAD 资源及本轮已安装旧包的字节数。
        "bundled/icon_themes/水彩.json" to setOf(183743, 188289, 262232, 264678, 269247, 266801, 272667, 272801, 273016, 272705, 272839, 289976, 290112),
        "bundled/keyboard_layouts/TextKeyboardLayout.水彩.json" to setOf(30782, 29432, 34547, 35444),
        "bundled/themes/水彩.json" to setOf(838, 817, 844),
        "bundled/icon_themes/普蓝.json" to setOf(62181, 83553, 105328),
        "bundled/keyboard_layouts/TextKeyboardLayout.普蓝.json" to setOf(9436, 9902, 13424),
        "bundled/themes/普蓝.json" to setOf(701),
        "bundled/fonts/字体图标.otf" to setOf(9020)
    )

    /**
     * 已退役的内置资源：只有字节数和已证原版 SHA-256 均匹配才删除。
     *
     * 主题改名会留下旧文件名的那一份，它与新文件同名不同名地并存，主题列表里就会出现
     * 两张几乎一样的卡片。内容摘要未知或用户改过的文件保留，与 [installAsset] 的判定一致。
     */
    // Match only bytes verified against Git blobs or a previously built APK.
    private val originalAssetDigests = mapOf(
        "bundled/symbols/symbols.json" to setOf(
            "aebdbb64523ada24e4149c9c80c1ac1c47294d113c84c047bd39a369f628dfae",
            "192825bdcf5134d7096c95e67e17d0d79989e424c664704a7a6d2df98dc30bcc"
        ),
        "bundled/symbols/emoji.json" to setOf(
            "b360b3c5b5d6b0efe1d62255c00fb3e9bfda23ad8d1eb23ecd92fb053bc77e95",
            "0fc3c954c5cf3453969206cef57e7bf578b6e9b466f542bd02adf94a2aece0ae"
        ),
        "bundled/symbols/emoji-search.json" to setOf(
            "b6f9b5ef6b1a02560d72397bffe2f7d6585834efb762b729d95889f721354f2f",
            "84d19b989a8fccfb20471f31a2de38c56111e640ea322e8e61a227a47ae4adab"
        ),
        "bundled/symbols/kaomoji.json" to setOf(
            "4010e4b2d25f7015c5aa74ddd3c3e34e36eed90144ee91ee7bdfa86290ec80c5",
            "c825dcf1c754256da3541142970b1d4d61c66299c33aef6f65dde839f3e97018"
        ),
        "bundled/keyboard_layouts/TextKeyboardLayout.万象EVO九键与14键.json" to setOf("2d6fdb403b5f1005b53eedc34500f23b91a40b170f1ac0e0608fc3c714c5c3b9", "b482b2c2c91466a472a06c659fc80be90a63f059fab081c65cc542eb63ceb445"),
        "bundled/themes/水彩.json" to setOf("be8b517d41aa102aa208b0e3bf584f4ed57031b1bb3e786286f3593194b25e61", "96c8650919c640a6e772a1eb1ee82f4964903a7ac82b1c907abcd453e7ef2117"),
        "bundled/keyboard_layouts/TextKeyboardLayout.QM-朝花.json" to setOf("8f2cad4cd902de675a70f972481d7b612cb7bdeeadfc1e1180132ad29ca1f2c8"),
        "bundled/themes/普蓝.json" to setOf("cf9d28619794404226afa5e8439cca27b34c7040a62533eb00ab6762bc9a13db"),
        "bundled/fonts/字体图标.otf" to setOf("613c6c34aeb93b6d2ab2ff9f35fec27a6a94d8cca05908de9b253c6eeb99776b"),
        "bundled/icon_themes/普蓝.json" to setOf("b60f8c2d757abc4c46acff75b69cc35dc962c7d04d6b2556250ed1588e66af8b"),
        "bundled/icon_themes/水彩.json" to setOf(
            "deb78e0e0df46e6198352d0fa3fbf316e37dbda7d7423d56191d64ab2f121733",
            "dfcf4977d931834089aff9c2de2fc6e9704bf1b060cf4cfa482bb4dfb1af6ab9",
            "f1a5fa4a9590ede3f30d2ebac94bf3c1f8c72d42da1b567b4d59447d244822b7",
            "32a511919f3a81e399a3c93befdcc2b1f48ace469bb5ed4d8df5d4b3f00b19e4",
            // Previous watercolor.tgskin icon entry (LF) and its checked-out JSON (CRLF).
            "ee97107157face6e5defc8ca4219d856c9cf1fca2f4abf0cc47e573795b950ca",
            "c4e00e99c41f34f91db38213d7b2cdc791df33cc8c87dfcd42d6a4086497b0dd",
            // Previous watercolor.tgskin entry before Today (LF), and its checked-out JSON (CRLF).
            "340d9e5bf65dbceb4105535c7b56611856f9e9a3c0b23bd3d7549c59cb09c41c",
            "7efa23aa5eb00f7cac93fdeaf1dde721e928ce8a80555fd15b94d9a42035bc32",
        ),
        "bundled/keyboard_layouts/TextKeyboardLayout.普蓝.json" to setOf("d0ca164a1f9e797026b0fb11b7bc90c2189be50ccde05d8853373778c6f69a48"),
        "bundled/keyboard_layouts/TextKeyboardLayout.水彩.json" to setOf("f3133c7393aee97e4febdfee6bb9f9d86734c74b4708e17e320c26f619fdcd97"),
        "bundled/icon_themes/谷歌.json" to setOf("1428a57ea4d63793f0331ead33ca36a48346333321e1a4dc07616b838e671cb6"),
        "bundled/keyboard_layouts/TextKeyboardLayout.大同-9+18+26keys.json" to setOf("af642b985a0acbe54de58af7c5a280c5572a5faaf31422af4bb5e139e54b8c39"),
        "bundled/keyboard_layouts/TextKeyboardLayout.Sandy-数字行26+万象九键.json" to setOf("5dec5c1571763dacf49bb0b5096cde4550ec1efe1c898e2c284da9377f38290b")
    )

    private val retiredAssets = mapOf(
        "theme/水彩（浅色）.json" to 850L,
        "icon_themes/蓝狐狸.json" to 56240L,
        "config/TextKeyboardLayout.蓝狐狸.json" to 19729L,
        "theme/蓝狐狸.json" to 709L
    )

    private val themeAssets = listOf(
        "森林集·write.json",
        "长日将烬.json",
        "github-dark-dim.json",
        "industrial-orange-light.json",
        "isGboard.json",
        "sage-journey.json"
    )

    private val iconThemeAssets = listOf(
        "谷歌.json",
        "长日将烬.json",
        "松影线稿.json",
        "松影线稿·文楷版.json",
        "林间手札.json",
        "林间手札·文楷版.json",
        "苔色漫游.json",
        "苔色漫游·文楷版.json",
        "秋林拾色.json",
        "秋林拾色·文楷版.json"
    )

    /**
     * 内置字体：安装到 `fonts/`，即「字体设定」列出可选字体的目录。
     * 成套主题引用的字体必须在这里登记，否则新装设备上主题会指向一个不存在的文件。
     */
    private val fontAssets = listOf(
        "字体图标.otf"
    )

    private const val CARAMEL_LIGHT = "焦糖·浅色"
    private const val CARAMEL_DARK = "焦糖·深色"
    internal val renamedCaramelThemes = mapOf("Caramel Dawn" to CARAMEL_LIGHT, "Caramel Ember" to CARAMEL_DARK)

    // Only shipped entries map to these fixed destinations. The same archives can be shared
    // through the regular importer, which allocates new names for user imports.
    private fun kitEntries(name: String) = mapOf(
        "icons/icon_theme.json" to "icon_themes/$name.json",
        "fonts/files/字体图标.otf" to "fonts/theme-fontsets/$name/字体图标.otf",
        "fonts/fontset.json" to "fonts/theme-fontsets/$name/fontset.json",
        "theme/theme.json" to "theme/$name.json",
    )

    private val skinBundles = mapOf(
        "braun-minimal.tgskin" to mapOf(
            "theme/theme.json" to "theme/braun-minimal-light.json",
            "theme_dark/theme.json" to "theme/braun-minimal-dark.json",
        ),
        "wechat.tgskin" to mapOf(
            "theme/theme.json" to "theme/wechat-light.json",
            "theme_dark/theme.json" to "theme/WeChat Dark.json",
        ),
        "watercolor.tgskin" to kitEntries("水彩"),
        "prussian-blue.tgskin" to kitEntries("普蓝"),
        "caramel.tgskin" to mapOf(
            "theme/theme.json" to "theme/$CARAMEL_LIGHT.json",
            "theme_dark/theme.json" to "theme/$CARAMEL_DARK.json",
        ),
    )

    const val POPUP_PRESET_ASSET = "bundled/keyboard_layouts/PopupPreset.json"

    /** 布局文件名 → profile 名（去掉 TextKeyboardLayout. 前缀与 .json 后缀）。 */
    fun layoutProfileOf(fileName: String): String? {
        if (!fileName.startsWith("TextKeyboardLayout.") || !fileName.endsWith(".json")) return null
        return fileName.removePrefix("TextKeyboardLayout.").removeSuffix(".json")
    }

    /**
     * 在后台安装内置资源。重复调用是安全的；安装失败只记录日志，不影响启动。
     * [onComplete] 在本次安装尝试结束后于后台线程调用。
     */
    fun installAsync(onComplete: () -> Unit = {}) {
        scope.launch {
            runCatching { install() }.onFailure {
                Timber.w(it, "Failed to install bundled presets")
            }
            onComplete()
        }
    }

    private fun install() {
        val extDir = appContext.getExternalFilesDir(null) ?: return
        var installedCount = 0

        // 键盘布局：安装到 config/
        val configDir = UserConfigFiles.configDir() ?: File(extDir, "config").apply { mkdirs() }
        // 只有第一次铺内置布局时才自动选中第一套；之后用户显式选择 "default" 也要保留，
        // 不能因为每次启动都跑一遍而把他改回内置布局。
        val hadBundledLayout = (layoutAssets + previouslyBundledLayoutAssets).any { File(configDir, it).isFile }
        layoutAssets.forEach { name ->
            installAsset("bundled/keyboard_layouts/$name", File(configDir, name)).let { installedCount += it }
        }

        // 退役资源：只删除仍与上一版内置内容一致的文件，用户改过的保留。
        // 必须排在下面的改名迁移之前：迁移是否安全取决于旧文件是否还在——
        // 原版旧文件删掉才迁移选择，用户改过而留下的旧文件则保留其选择。
        retiredAssets.forEach { (path, size) ->
            val file = File(extDir, path)
            val assetPath = when {
                path.startsWith("theme/") -> "bundled/themes/" + path.removePrefix("theme/")
                path.startsWith("config/") -> "bundled/keyboard_layouts/" + path.removePrefix("config/")
                else -> "bundled/$path"
            }
            if (knownOriginalDigest(assetPath, file, setOf(size.toInt())) != null) {
                if (file.delete()) {
                    Timber.i("Retired bundled asset %s", path)
                    installedCount += 1
                }
            }
        }

        // 改名迁移必须每次跑；首次默认布局的选择只在还没有任何内置布局时做。
        ensureLayoutProfile(allowDefaultProfileSelection = !hadBundledLayout)

        // 主题：安装到 theme/（与用户自定义主题同目录）
        val themeDir = File(extDir, "theme").apply { mkdirs() }
        themeAssets.forEach { name ->
            installAsset("bundled/themes/$name", File(themeDir, name)).let { installedCount += it }
        }

        skinBundles.forEach { (archive, targets) ->
            installedCount += installSkinBundle(extDir, archive, targets)
        }

        // 图标主题：安装到 icon_themes/
        installedCount += installIconThemes(File(extDir, "icon_themes"))

        // 字体：安装到 fonts/（「字体设定」与成套主题的按键副字体都从这里取）
        val fontDir = UserConfigFiles.fontsDir() ?: File(extDir, "fonts").apply { mkdirs() }
        fontAssets.forEach { name ->
            installAsset("bundled/fonts/$name", File(fontDir, name)).let { installedCount += it }
        }

        if (installedCount > 0) {
            Timber.i("Bundled presets installed %d file(s)", installedCount)
        }
    }

    internal fun installIconThemes(directory: File, load: (String) -> ByteArray? = ::readAsset): Int =
        iconThemeAssets.sumOf { name ->
            val path = "bundled/icon_themes/$name"
            val file = File(directory, name)
            // 没有登记过可升级原件的主题只需补缺，避免每次启动都解压整套 SVG。
            if (file.isFile && path !in assetSizes) 0 else installAsset(path, file, load(path))
        }

    private fun retireCaramelOriginals(themeDir: File): Int = synchronized(ThemeFilesManager) {
        val originals = renamedCaramelThemes.keys.map { File(themeDir, "$it.json") }.filter { file ->
            val path = "bundled/themes/${file.name}"
            knownOriginalDigest(path, file, assetSizes[path]) != null
        }
        if (originals.isEmpty()) return@synchronized 0
        // A pre-existing definition can have the expected filename but fail to load.
        val installed = ThemeFilesManager.listThemes()
        if (installed.none { it.name == CARAMEL_LIGHT && !it.isDark } ||
            installed.none { it.name == CARAMEL_DARK && it.isDark }) return@synchronized 0
        originals.count { it.delete() }
    }

    private fun installSkinBundle(extDir: File, archive: String, targets: Map<String, String>): Int = runCatching {
        val contents = mutableMapOf<String, ByteArray>()
        ZipInputStream(appContext.assets.open("bundled/skins/$archive")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name in targets) contents[entry.name] = zip.readBytes()
            }
        }
        require(contents.keys == targets.keys) { "Missing component in $archive" }
        // Install bindings before publishing their theme. Keep the original logical asset IDs
        // so upgrades use the same digest checks as previously standalone definitions/icons.
        targets.entries.sumOf { (entry, relative) ->
            val file = File(extDir, relative)
            val path = if (relative.startsWith("theme/")) "bundled/themes/${file.name}" else "bundled/$relative"
            installAsset(path, file, contents.getValue(entry)).also { check(file.isFile) { "Cannot install $relative" } }
        }
    }.onFailure { Timber.w(it, "Failed to install bundled skin %s", archive) }.getOrDefault(0)

    /** 安装单个 asset。返回 1 表示本次实际写出了文件，0 表示跳过。 */
    private fun installAsset(assetPath: String, dest: File, assetBytes: ByteArray? = readAsset(assetPath)): Int {
        val bytes = assetBytes ?: return 0
        val tag = "$assetPath#${bytes.size}"
        val missing = !dest.isFile
        val previousDigest = knownOriginalDigest(assetPath, dest, assetSizes[assetPath])
        val updateTag = previousDigest?.let { "$tag#from-sha256=$it" } ?: tag
        // Length is only a cheap filter. Unknown content, including same-length edits,
        // must survive even when a legacy skip marker or old registration exists.
        if (!missing && (previousDigest == null || updateTag in handled)) {
            mark(tag)
            return 0
        }
        runCatching {
            dest.parentFile?.mkdirs()
            org.fcitx.fcitx5.android.utils.FileUtil.writeAtomically(dest) { it.write(bytes) }
        }.onFailure {
            Timber.w(it, "Failed to install bundled asset %s", assetPath)
            return 0
        }
        mark(tag, updateTag)
        Timber.d("Installed bundled asset %s", assetPath)
        return 1
    }

    private fun knownOriginalDigest(assetPath: String, file: File, sizes: Set<Int>?): String? {
        val allowed = originalAssetDigests[assetPath] ?: return null
        val registeredSizes = sizes ?: return null
        if (!file.isFile || registeredSizes.none { file.length() == it.toLong() }) return null
        return runCatching {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                var total = 0L
                val limit = registeredSizes.maxOrNull()!!.toLong()
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= limit) { "Bundled asset changed while fingerprinting" }
                    digest.update(buffer, 0, count)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }.takeIf { it in allowed }
        }.getOrNull()
    }

    private fun readAsset(assetPath: String): ByteArray? {
        return runCatching {
            appContext.assets.open(assetPath).use { it.readBytes() }
        }.onFailure {
            Timber.w(it, "Failed to read bundled asset %s", assetPath)
        }.getOrNull()
    }

    /**
     * 首次铺完内置布局后，把"布局文件"选择指向第一份内置布局，让用户开机即得完整布局；
     * 用户已选择过其它 profile 时保持其选择不动。改名迁移每次都会执行；
     * [allowDefaultProfileSelection] 为 false 时连显式选择 "default" 也保留，
     * 避免每次启动都把默认布局改回第一套内置布局。
     */
    private fun ensureLayoutProfile(allowDefaultProfileSelection: Boolean) {
        val keyboardPrefs = AppPrefs.getInstance().keyboard
        val current = keyboardPrefs.textKeyboardLayoutProfile.getValue()
        // 蓝狐狸改名为普蓝：只有旧文件确实不存在（原版已在本轮退役）时才迁移。
        // 旧文件还在说明用户改过它，那是用户自己的布局，不能把选择悄悄换到另一份。
        if (current == "蓝狐狸" || "蓝狐狸" in SchemaKeyboardBindings.profiles()) {
            val renamed = "普蓝"
            val oldFile = UserConfigFiles.textKeyboardLayoutJson("蓝狐狸")
            if (oldFile?.exists() != true &&
                UserConfigFiles.textKeyboardLayoutJson(renamed)?.exists() == true
            ) {
                SchemaKeyboardBindings.replaceProfile("蓝狐狸", renamed)
                if (current == "蓝狐狸") {
                    keyboardPrefs.textKeyboardLayoutProfile.setValue(renamed)
                    return
                }
            }
        }
        if (current != UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE) {
            // 用户已选择过：仅当指向的文件确实不存在时才回退
            val file = UserConfigFiles.textKeyboardLayoutJson(current)
            if (file?.exists() == true) return
        } else {
            // 显式选择 "default" 时保留其选择；首次铺内置布局时才自动落到第一套。
            // 同时不覆盖用户自己放在 config/TextKeyboardLayout.json 的默认布局。
            if (!allowDefaultProfileSelection) return
            if (UserConfigFiles.textKeyboardLayoutJson()?.exists() == true) return
        }
        val defaultProfile = layoutProfileOf(layoutAssets.first()) ?: return
        if (UserConfigFiles.textKeyboardLayoutJson(defaultProfile)?.exists() == true) {
            keyboardPrefs.textKeyboardLayoutProfile.setValue(defaultProfile)
        }
    }

    /**
     * 读取内置的 PopupPreset.json（默认弹出定义）。
     * 该文件不安装到用户目录：`config/PopupPreset.json` 一旦存在就会整体覆盖
     * 默认定义，因此内置定义只作为运行时 fallback 从 assets 直接读取。
     */
    fun readBundledPopupPreset(): Map<String, List<String>>? {
        val bytes = readAsset(POPUP_PRESET_ASSET) ?: return null
        return runCatching {
            val text = bytes.decodeToString()
            val stripped = org.fcitx.fcitx5.android.input.config.UserJsonConfigStore
                .stripLineComments(text)
            org.fcitx.fcitx5.android.input.config.UserJsonConfigStore.parser
                .decodeFromString<Map<String, List<String>>>(stripped)
        }.onFailure {
            Timber.w(it, "Failed to parse bundled popup preset")
        }.getOrNull()
    }
}
