/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.fcitx.fcitx5.android.utils.FileUtil
import org.fcitx.fcitx5.android.utils.LogTag
import org.fcitx.fcitx5.android.utils.Logx
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Native EVO build resources, not input methods or Wanxiang-specific dictionaries.
 * A build resource name identifies a shared compiled artifact in one Rime workspace.
 * Only the user's attachment paths are managed; source schemas remain untouched.
 */
internal object RimeResourceImports {
    const val DIRECTORY = "resource_imports"
    private const val MANIFEST = "$DIRECTORY/manifest.json"
    const val MAX_IMPORT_BYTES = 512L * 1024 * 1024
    const val MAX_IMPORT_FILES = 128
    private const val MAX_METADATA = 2 * 1024 * 1024
    private val symbolPattern = Regex("[A-Za-z0-9_-]+")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    enum class Kind(val type: String, val suffix: String, val field: String) {
        DICTIONARY("dictionary", ".dict.yaml", "packs"),
        REWRITE("rewrite", ".txt", "files"),
        AUXILIARY("auxiliary", ".yaml", "source");
    }

    @Serializable
    data class Resource(
        val symbol: String, val label: String, val kind: Kind,
        val importable: Boolean = true, val reason: String = "", val warning: String = "",
    )

    @Serializable data class Scheme(val id: String, val name: String, val resources: List<Resource>, val error: String = "")
    @Serializable data class Asset(val kind: Kind, val file: String, val name: String,
        // Official extras keep their existing dicts/ location; imported resources keep theirs.
        val downloaded: Boolean = false)
    @Serializable data class Binding(
        val kind: Kind, val symbol: String, val file: String, val enabled: Boolean = true,
        // Set only by legacy installations which replaced the local file on disk.
        val originalLocal: Boolean = false,
        // Auxiliary bindings created in patch mode keep this true, including while disabled.
        // Older manifests omit it and are migrated from their physical on-disk overrides.
        val sourcePatch: Boolean = false,
    )
    @Serializable data class Manifest(val assets: List<Asset> = emptyList(), val bindings: List<Binding> = emptyList())
    @Serializable data class Catalog(val profile: String, val path: String,
        val schemes: List<Scheme>, val manifest: Manifest, val missingAssets: List<Asset> = emptyList(), val revision: Long = 0,
        val orphanedBindings: List<Binding> = emptyList())
    @Serializable enum class Action { IMPORT, ATTACH, ENABLE, DISABLE, DELETE, DELETE_ASSET, DETACH_ORPHAN }
    @Serializable data class Target(val profile: String, val path: String, val scheme: String, val symbol: String, val kind: Kind, val revision: Long = 0)
    @Serializable data class Request(val target: Target, val action: Action, val file: String,
        // An empty list preserves the single-file request and its staging path.
        val files: List<String> = emptyList())

    fun validateSelection(kind: Kind, files: List<String>) {
        require(files.size in 1..MAX_IMPORT_FILES) { "一次最多导入 128 个文件" }
        require(kind != Kind.AUXILIARY || files.size == 1) { "辅助码只能选择一个数据文件" }
        files.forEach { validateFile(kind, it) }
        require(files.distinctBy { it.lowercase(Locale.ROOT) }.size == files.size) { "所选文件有重复名称" }
    }

    private fun requestFiles(request: Request): List<String> {
        require(request.files.isEmpty() || request.action == Action.IMPORT && request.files.first() == request.file) {
            "无效的批量资源请求"
        }
        return request.files.ifEmpty { listOf(request.file) }.also { validateSelection(request.target.kind, it) }
    }

    fun importInput(job: File, index: Int, batch: Boolean): File =
        WanxiangPayload.child(job, if (batch) "input-$index" else "input")

    private data class Document(
        val scheme: Scheme, val custom: String, val effective: MappingNode, val source: MappingNode, val sourceBacked: Boolean,
    )

    fun validSymbol(symbol: String) = symbol.startsWith('$') && symbolPattern.matches(symbol.drop(1))
    fun validateFile(kind: Kind, name: String) {
        require(name.isNotBlank() && name.toByteArray().size <= 200 &&
            !name.startsWith('.') && name.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() } &&
            name.endsWith(kind.suffix, ignoreCase = false) && name.length > kind.suffix.length) {
            "请选择 ${kind.suffix} 文件，且文件名不能包含路径"
        }
        // Prevent a case-folded alias on shared Android/desktop workspaces.
        require(kind != Kind.AUXILIARY || !name.endsWith(".dict.yaml")) { "辅助码请选择原生 .yaml 数据文件" }
    }

    private fun relative(kind: Kind, file: String): String {
        validateFile(kind, file)
        return "$DIRECTORY/${kind.type}/$file"
    }
    internal fun reference(kind: Kind, file: String): String =
        relative(kind, file).let { if (kind == Kind.DICTIONARY) it.removeSuffix(kind.suffix) else it }

    private fun assetPath(asset: Asset): String {
        validateFile(asset.kind, asset.file)
        if (!asset.downloaded) return relative(asset.kind, asset.file)
        require(asset.kind == Kind.DICTIONARY &&
            asset.file.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}\\.dict\\.yaml"))) { "无效的下载词库路径" }
        return "dicts/${asset.file}"
    }
    private fun assetReference(asset: Asset): String = assetPath(asset).let {
        if (asset.kind == Kind.DICTIONARY) it.removeSuffix(asset.kind.suffix) else it
    }
    private fun assetReference(assets: List<Asset>, kind: Kind, file: String): String =
        assetReference(assets.first { it.kind == kind && it.file == file })

    private fun auxiliaryPath(symbol: String): String {
        require(validSymbol(symbol) && symbol.drop(1).lowercase(Locale.ROOT) !in setOf("default", "user", "installation")) {
            "不能覆盖中州韵的系统配置文件"
        }
        return "${symbol.drop(1)}.yaml"
    }
    private fun auxiliaryBackup(symbol: String) = "$DIRECTORY/original/${auxiliaryPath(symbol)}"

    private fun text(node: org.yaml.snakeyaml.nodes.Node?) = (node as? ScalarNode)?.value.orEmpty()

    /** Resource declarations come exclusively from Rime's compiled configurations.
     * Source/custom files are read only to edit literal patch nodes and protect user files. */
    private fun documents(
        user: File, shared: File, yaml: WanxiangYaml, strict: Boolean = true, includeCompiledOnly: Boolean = false,
        checkFreshBuild: Boolean = strict,
        checkCancelled: () -> Unit = {},
    ): List<Document> {
        checkCancelled()
        fun schemaNames(files: List<File>) = files
            .filter { it.isFile && it.name.endsWith(".schema.yaml") && !it.name.startsWith('.') }
            .mapTo(linkedSetOf()) { it.name }
        val sources = schemaNames(user.listFiles().orEmpty().asList() + shared.listFiles().orEmpty().asList())
        val compiled = if (includeCompiledOnly) {
            val build = WanxiangPayload.child(user, "build")
            if (build.exists()) schemaNames(requireNotNull(build.listFiles()) { "无法读取编译目录" }.asList()) else emptySet()
        } else emptySet()
        return (sources + compiled).sorted().map { name ->
            checkCancelled()
            val id = name.removeSuffix(".schema.yaml")
            val sourceBacked = name in sources
            try {
                val source = if (sourceBacked) {
                    WanxiangPayload.child(user, name).takeIf(File::isFile) ?: WanxiangPayload.child(shared, name)
                } else null
                require(id.isNotBlank() && id.none { it.isISOControl() || it == ':' || it == '/' || it == '\\' })
                val customFile = WanxiangPayload.child(user, "$id.custom.yaml")
                val built = WanxiangPayload.child(user, "build/$name")
                require(built.isFile) { "方案 $id 尚无已部署配置，请重新部署" }
                if (checkFreshBuild && source != null) require(built.lastModified() >= source.lastModified() &&
                    (!customFile.isFile || built.lastModified() >= customFile.lastModified())) {
                    "方案 $id 已修改但尚未部署，请先重新部署"
                }
                val customText = if (strict)
                    customFile.takeIf(File::isFile)?.let(WanxiangAdvancedFiles::read).orEmpty() else ""
                val sourceNode = if (strict && source != null) yaml.rimeDocument(WanxiangAdvancedFiles.read(source)) else yaml.mapping()
                val effective = yaml.rimeDocument(WanxiangAdvancedFiles.read(built))
                checkCancelled()
                val build = yaml.member(effective, "build")
                val map = build as? MappingNode
                val incomplete = map?.value?.any {
                    val key = yaml.key(it.keyNode)
                    key.startsWith("__") || (it.valueNode is MappingNode &&
                        text(yaml.member(it.valueNode as MappingNode, "type")).isEmpty() &&
                        (it.valueNode as MappingNode).value.any { field -> yaml.key(field.keyNode).startsWith("__") })
                } == true
                require(!incomplete) { "方案 $id 的 build 包含尚未解析的引用，请先部署方案" }
                val resources = map?.value.orEmpty().mapNotNull { entry ->
                    checkCancelled()
                    val symbol = yaml.key(entry.keyNode)
                    val node = entry.valueNode as? MappingNode ?: return@mapNotNull null
                    val kind = Kind.entries.firstOrNull { it.type == text(yaml.member(node, "type")) }
                        ?: return@mapNotNull null
                    if (!validSymbol(symbol)) return@mapNotNull null
                    val files = yaml.member(node, "files")
                    val reason = when {
                        kind == Kind.REWRITE && yaml.member(node, "preset") != null -> "预设滤镜不能直接追加 files；请先在方案中改用文件列表"
                        kind == Kind.REWRITE && files !is SequenceNode -> "此滤镜需要使用 files 列表才能追加导入文件"
                        kind == Kind.AUXILIARY && symbol.drop(1).lowercase(Locale.ROOT) in setOf("default", "user", "installation") -> "系统配置不可作为辅助码覆盖"
                        else -> ""
                    }
                    Resource(symbol, text(yaml.member(node, "label")).ifBlank { symbol }, kind,
                        importable = reason.isEmpty(), reason = reason)
                }
                val display = text(yaml.get(effective, "schema/name")).ifBlank { id }
                Document(Scheme(id, display, resources), customText, effective, sourceNode, sourceBacked)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val reason = "$id：${error.message ?: "无法读取构建资源"}"
                if (strict) throw IllegalStateException(reason, error)
                Logx.e(LogTag.Settings, "resource_scheme_load_failed schema=$id file=$name", error)
                Document(Scheme(id, id, emptyList(), reason), "", yaml.mapping(), yaml.mapping(), sourceBacked)
            }
        }
    }

    private fun manifest(user: File): Manifest {
        val file = WanxiangPayload.child(user, MANIFEST)
        if (!file.exists()) return Manifest()
        require(file.isFile && file.length() <= MAX_METADATA) { "词库管理清单损坏" }
        return json.decodeFromString<Manifest>(file.readText()).also { data ->
            require(data.assets.size <= 2000 && data.bindings.size <= 8000)
            data.assets.forEach { assetPath(it) }
            require(data.assets.distinctBy { it.kind to it.file.lowercase(Locale.ROOT) }.size == data.assets.size)
            val assetKeys = data.assets.mapTo(hashSetOf()) { it.kind to it.file }
            data.bindings.forEach { b ->
                require(validSymbol(b.symbol) && (b.kind to b.file) in assetKeys)
                if (b.kind == Kind.AUXILIARY) auxiliaryPath(b.symbol)
            }
            require(data.bindings.distinctBy { Triple(it.kind, it.symbol, it.file) }.size == data.bindings.size)
            val aux = data.bindings.filter { it.kind == Kind.AUXILIARY }
            require(aux.distinctBy { it.symbol }.size == aux.size)
        }
    }

    /** Legacy on-disk overrides stay protected until migration moves them to a source patch. */
    fun protectedPaths(user: File): Set<String> = manifest(user.canonicalFile).bindings
        .filter { it.kind == Kind.AUXILIARY && it.enabled && !it.sourcePatch }
        .mapTo(linkedSetOf()) { auxiliaryPath(it.symbol) }

    private fun refs(yaml: WanxiangYaml, root: MappingNode, resource: Resource): List<String> {
        return when (val node = yaml.get(root, "build/${resource.symbol}/${resource.kind.field}")) {
            is SequenceNode -> node.value.map(::text)
            is ScalarNode -> listOf(node.value)
            else -> emptyList()
        }
    }

    private fun containsReference(node: org.yaml.snakeyaml.nodes.Node?, ref: String): Boolean = when (node) {
        is ScalarNode -> node.value == ref
        is SequenceNode -> node.value.any { containsReference(it, ref) }
        is MappingNode -> node.value.any { containsReference(it.valueNode, ref) }
        else -> false
    }

    private fun customFiles(user: File): List<File> = requireNotNull(user.listFiles()) { "无法读取 Rime 工作目录" }
        .filter { it.isFile && it.name.endsWith(".custom.yaml") && !it.name.startsWith('.') }
        .sortedBy { it.name }.map { WanxiangPayload.child(user, it.name) }

    /** New source overrides are patches. Only legacy on-disk overrides are protected. */
    fun protectUpdate(payload: File, user: File) {
        val protected = protectedPaths(user)
        payload.walkTopDown().filter(File::isFile).forEach { file ->
            val path = file.relativeTo(payload).invariantSeparatorsPath
            if (path in protected || path.startsWith("$DIRECTORY/"))
                check(file.delete()) { "无法保留用户导入数据：$path" }
        }
    }

    fun catalog(
        profile: String, user: File, shared: File, checkCancelled: () -> Unit = {},
    ): Catalog {
        checkCancelled()
        val root = user.canonicalFile
        val data = manifest(root)
        checkCancelled()
        val yaml = WanxiangYaml()
        val missing = data.assets.filterNot { WanxiangPayload.child(root, assetPath(it)).isFile }
        val byGroup = data.bindings.groupBy { it.kind to it.symbol }
        val docs = documents(root, shared.canonicalFile, yaml, strict = false,
            includeCompiledOnly = data.bindings.isNotEmpty(), checkCancelled = checkCancelled)
        val declared = docs.flatMap { it.scheme.resources }.mapTo(hashSetOf()) { it.kind to it.symbol }
        val orphaned = if (docs.any { it.scheme.error.isNotBlank() }) emptyList()
            else data.bindings.filter { (it.kind to it.symbol) !in declared }
        val schemes = docs.filter { it.sourceBacked }.map { doc ->
            checkCancelled()
            doc.scheme.copy(resources = doc.scheme.resources.map { resource ->
                checkCancelled()
                val bound = byGroup[resource.kind to resource.symbol].orEmpty()
                val warning = when {
                    resource.kind == Kind.AUXILIARY && bound.any { it.enabled && it.originalLocal } &&
                        !WanxiangPayload.child(root, auxiliaryBackup(resource.symbol)).isFile ->
                        "原始辅助码备份缺失，请先恢复备份文件"
                    bound.any {
                        (assetReference(data.assets, it.kind, it.file) in refs(yaml, doc.effective, resource)) != it.enabled
                    } -> "挂载配置与资源清单不一致，可重新启用修复"
                    else -> ""
                }
                resource.copy(warning = warning)
            })
        }
        checkCancelled()
        return Catalog(profile, root.path, schemes, data, missing, orphanedBindings = orphaned)
    }

    private fun assetName(kind: Kind, file: String, input: File): String {
        val fallback = file.removeSuffix(kind.suffix)
        if (kind != Kind.DICTIONARY) return fallback
        // Read only the optional YAML header; do not parse or transcode dictionary rows.
        val bytes = ByteArray(64 * 1024)
        var count = 0
        input.inputStream().use { stream ->
            while (count < bytes.size) {
                val n = stream.read(bytes, count, bytes.size - count)
                if (n <= 0) break
                count += n
            }
        }
        val lines = String(bytes, 0, count, Charsets.UTF_8).removePrefix("\uFEFF").lines()
        val start = lines.indexOfFirst { it.trim() == "---" || it.startsWith("name:") }
        val end = lines.indexOfFirst { it.trim() == "..." }
        if (start < 0 || end <= start) return fallback
        return runCatching {
            val yaml = WanxiangYaml()
            text(yaml.member(yaml.document(lines.subList(start, end).joinToString("\n")), "name")).trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() && it.length <= 240 && it.none(Char::isISOControl) } ?: fallback
    }

    /** Append at the real resource field, preserving all non-managed entries. A conflicting
     * indexed/structured override is an error, never an excuse to replace the user's patch. */
    internal fun editPatch(original: String, resource: Resource, before: Set<String>, after: List<String>): String {
        val yaml = WanxiangYaml()
        val root = yaml.document(original)
        val existing = yaml.member(root, "patch")
        require(existing == null || existing is MappingNode) { "方案 patch 不是映射，无法安全追加资源" }
        val patch: MappingNode = existing ?: yaml.mapping().also { yaml.put(root, "patch", it) }
        val field = "build/${resource.symbol}/${resource.kind.field}"
        val append = "$field/+"
        val replace = "$field/="
        val supported = setOf(field, append, replace)
        require(patch.value.none { entry ->
            val key = yaml.key(entry.keyNode)
            val path = yaml.patchPath(key)
            (key.startsWith("$field/") && key !in supported) ||
                (path != field && field.startsWith("$path/"))
        }) {
            "${resource.label} 已有重叠或索引补丁，请先整理该字段后再导入"
        }
        // An existing explicit replacement stays a replacement. Do not manufacture one from
        // the compiled base list: future scheme updates must still supply their own base files.
        val oldKeys = listOf(field, replace, append).filter { yaml.member(patch, it) != null }
        require(oldKeys.count { it != append } <= 1) { "资源存在重复的替换补丁" }
        val remove = before + after
        // Edit an existing literal list in place, or create a native append directive.
        // Do not infer the outcome of competing append/replacement operators.
        require(oldKeys.size <= 1) { "资源同时存在追加和替换补丁，请先整理该字段" }
        require(patch.value.none { yaml.key(it.keyNode).startsWith("__") }) {
            "资源补丁包含外部调和指令，请先整理该字段"
        }
        if (resource.kind == Kind.AUXILIARY) {
            require(after.size <= 1) { "辅助码只允许一个源文件" }
            val value = yaml.member(patch, field)
            require(oldKeys.all { it == field } && (value == null || (value is ScalarNode && value.value in before))) {
                "辅助码来源已有手动补丁，请先移除该项"
            }
            yaml.put(patch, field, after.singleOrNull()?.let(yaml::string))
        } else {
            val destination = oldKeys.singleOrNull() ?: append
            for (key in oldKeys) {
                val node = yaml.member(patch, key) as? SequenceNode
                    ?: error("${resource.label} 的资源补丁不是列表")
                require(node.value.all { it is ScalarNode }) { "资源补丁包含非标量项目" }
                val kept = node.value.filter { text(it) !in remove }
                if (key == append && kept.isEmpty()) yaml.put(patch, key, null)
                else if (kept.size != node.value.size) yaml.put(patch, key, yaml.sequence(kept))
            }
            if (after.isNotEmpty()) {
                val old = (yaml.member(patch, destination) as? SequenceNode)?.value.orEmpty()
                yaml.put(patch, destination, yaml.sequence(old + after.distinct().map(yaml::string)))
            }
        }
        if (patch.value.isEmpty()) yaml.put(root, "patch", null)
        if (yaml.equivalent(root, yaml.document(original))) return original
        return yaml.dump(root).also {
            require(yaml.equivalent(root, yaml.document(it))) { "补丁序列化前后节点不一致，已取消写入" }
        }
    }

    /** Check actual native output while the installation can still be rolled back. */
    fun verifyDeployment(user: File, shared: File, request: Request, previousReference: String? = null) {
        val detaching = request.action == Action.DETACH_ORPHAN
        if (request.action == Action.DELETE_ASSET) return
        val yaml = WanxiangYaml()
        val target = request.target
        val docs = documents(user.canonicalFile, shared.canonicalFile, yaml,
            includeCompiledOnly = detaching, checkFreshBuild = !detaching)
        val owners = docs.filter { doc -> doc.scheme.resources.any { it.kind == target.kind && it.symbol == target.symbol } }
        if (detaching) {
            require(owners.isEmpty()) { "重新部署后仍有方案使用此构建资源，已取消解除挂载" }
            return
        }
        require(owners.any { it.scheme.id == target.scheme }) { "部署后构建资源已不存在" }
        val data = manifest(user.canonicalFile)
        val files = requestFiles(request)
        val expected = request.action in setOf(Action.IMPORT, Action.ATTACH, Action.ENABLE)
        val references = files.map { file ->
            val asset = data.assets.firstOrNull { it.kind == target.kind && it.file == file }
            if (expected) require(asset != null && WanxiangPayload.child(user.canonicalFile, assetPath(asset)).isFile) {
                "导入资源缺失：$file"
            }
            (if (files.size == 1) previousReference else null) ?: asset?.let(::assetReference)
                ?: reference(target.kind, file)
        }
        for (owner in owners) {
            val resource = owner.scheme.resources.first { it.kind == target.kind && it.symbol == target.symbol }
            val actual = refs(yaml, owner.effective, resource).toSet()
            require(references.all { if (expected) it in actual else it !in actual }) {
                "${owner.scheme.name} 的资源挂载未按预期生效，已取消操作"
            }
        }
        if (target.kind == Kind.AUXILIARY && request.action == Action.IMPORT && files.size == 1) {
            val affected = data.bindings.filter {
                it.kind == Kind.AUXILIARY && it.enabled && it.file == files.single() && it.symbol != target.symbol
            }
            for (binding in affected) {
                val ref = assetReference(data.assets, binding.kind, binding.file)
                val affectedOwners = docs.filter { doc ->
                    doc.scheme.resources.any { it.kind == Kind.AUXILIARY && it.symbol == binding.symbol }
                }
                for (owner in affectedOwners) {
                    val resource = owner.scheme.resources.first {
                        it.kind == Kind.AUXILIARY && it.symbol == binding.symbol
                    }
                    val actual = refs(yaml, owner.effective, resource).toSet()
                    require(ref in actual) {
                        "${owner.scheme.name} 的 ${resource.label} 挂载未按预期生效，已取消操作"
                    }
                }
            }
        }
    }

    internal data class ExtraMount(val owners: Set<String>, val references: List<String>)

    /** Only stage explicit patch nodes. Existing declarations are read from the
     * deployed view; a newly downloaded source can declare a new owner literally.
     * The actual compiled result is verified before committing the transaction. */
    fun prepareWanxiangExtras(user: File, shared: File, payload: File, selected: List<String>,
                              protection: WanxiangProtection = WanxiangProtection(WanxiangProtection.DEFAULT)): ExtraMount? {
        val root = user.canonicalFile
        val staged = payload.canonicalFile
        val files = selected.distinct().map { id ->
            require(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}")))
            "$id.dict.yaml"
        }.filter { WanxiangPayload.child(staged, "dicts/$it").isFile }
        if (files.isEmpty()) return null

        val yaml = WanxiangYaml()
        val resource = Resource("\$wanxiang", "固定词库", Kind.DICTIONARY)
        val old = manifest(root)
        val assets = old.assets.toMutableList()
        val bindings = old.bindings.toMutableList()
        val previous = old.bindings.filter { it.kind == resource.kind && it.symbol == resource.symbol }
            .map { assetReference(old.assets, it.kind, it.file) }.toSet()
        for (file in files) {
            val existing = assets.firstOrNull { it.kind == resource.kind && it.file.equals(file, ignoreCase = true) }
            require(existing == null || existing.file == file) { "已存在大小写不同的同名词库：$file" }
            val input = WanxiangPayload.child(staged, "dicts/$file")
            val asset = Asset(resource.kind, file, assetName(resource.kind, file, input),
                downloaded = existing?.downloaded ?: true)
            if (!asset.downloaded) {
                // An explicitly selected official download updates the same library asset,
                // not a duplicate pack. Keep the user's previously chosen storage path.
                val path = assetPath(asset)
                require(!protection.protects(root, path)) { "$file 已被保护规则保留，请关闭自动挂载或调整保护规则" }
                val destination = WanxiangPayload.child(staged, path)
                FileUtil.writeAtomically(destination) { out -> input.inputStream().use { it.copyTo(out) } }
                check(input.delete()) { "无法移除重复暂存的词库：$file" }
            }
            if (existing != null) assets.remove(existing)
            assets += asset
            bindings.removeAll { it.kind == resource.kind && it.symbol == resource.symbol && it.file == file }
            bindings += Binding(resource.kind, resource.symbol, file)
        }
        val next = bindings.filter { it.kind == resource.kind && it.symbol == resource.symbol && it.enabled }
            .map { assetReference(assets, it.kind, it.file) }.distinct()
        val names = (root.listFiles().orEmpty().asList() + shared.listFiles().orEmpty().asList() +
            staged.listFiles().orEmpty().asList()).filter { it.isFile && it.name.endsWith(".schema.yaml") }
            .map { it.name }.distinct().sorted()
        val owners = linkedSetOf<String>()
        for (name in names) {
            val incoming = WanxiangPayload.child(staged, name)
            val source = incoming.takeIf(File::isFile) ?: WanxiangPayload.child(root, name).takeIf(File::isFile)
                ?: WanxiangPayload.child(shared.canonicalFile, name)
            val built = WanxiangPayload.child(root, "build/$name")
            val sourceNode = yaml.rimeDocument(WanxiangAdvancedFiles.read(source))
            val sourceDeclares = text(yaml.get(sourceNode, "build/${resource.symbol}/type")) == resource.kind.type
            val compiledDeclares = built.isFile &&
                text(yaml.get(yaml.rimeDocument(WanxiangAdvancedFiles.read(built)), "build/${resource.symbol}/type")) == resource.kind.type
            if (!compiledDeclares && !sourceDeclares) continue
            // Do not create a second pack reference for a manually edited base schema.
            require(refs(yaml, sourceNode, resource).none { it in previous || it in next }) {
                "$name 已在原方案中直接引用附加词库，请保留手动挂载或关闭自动挂载"
            }
            val id = name.removeSuffix(".schema.yaml")
            val patchPath = "$id.custom.yaml"
            val custom = WanxiangPayload.child(staged, patchPath).takeIf(File::isFile)
                ?: WanxiangPayload.child(root, patchPath)
            val original = custom.takeIf(File::isFile)?.let(WanxiangAdvancedFiles::read).orEmpty()
            val patched = editPatch(original, resource, previous, next)
            if (patched != original) FileUtil.writeAtomically(WanxiangPayload.child(staged, patchPath), patched)
            owners += id
        }
        require(owners.isNotEmpty()) { "当前工作目录没有万象 EVO 固定词库，请先更新万象方案或关闭自动挂载" }
        val updated = Manifest(assets, bindings)
        require(updated.assets.size <= 2000 && updated.bindings.size <= 8000) { "导入资源过多" }
        val metadata = json.encodeToString(Manifest.serializer(), updated)
        require(metadata.toByteArray().size <= MAX_METADATA)
        FileUtil.writeAtomically(WanxiangPayload.child(staged, MANIFEST), metadata)
        return ExtraMount(owners, next)
    }

    fun verifyWanxiangExtras(user: File, shared: File, mount: ExtraMount) {
        val yaml = WanxiangYaml()
        val resource = Resource("\$wanxiang", "固定词库", Kind.DICTIONARY)
        val docs = documents(user.canonicalFile, shared.canonicalFile, yaml, strict = false)
        val owners = docs.filter { doc -> doc.scheme.resources.any { it.kind == resource.kind && it.symbol == resource.symbol } }
        require(owners.map { it.scheme.id }.containsAll(mount.owners)) { "部署后万象固定词库声明不完整" }
        for (owner in owners) {
            val actual = refs(yaml, owner.effective, resource)
            require(mount.references.all { ref -> actual.count { it == ref } == 1 }) {
                "${owner.scheme.name} 附加词库挂载失败或重复，已回滚"
            }
        }
    }

    /** A manifest-only edit has no native inputs to replace. Verify the current
     * deployment before publishing the single file atomically on the native owner. */
    fun commitCatalogOnly(plan: PreparedRimeInstall, verify: () -> Unit): Boolean {
        if (plan.deletions.isNotEmpty() || WanxiangUpdateTransaction.hasPending(plan.user)) return false
        val manifest = WanxiangPayload.child(plan.payload, MANIFEST)
        val changed = plan.payload.walkTopDown().filter(File::isFile).singleOrNull()
        if (changed != manifest || !manifest.isFile) return false
        try {
            verify()
        } catch (_: IllegalArgumentException) {
            // A stale compiled attachment needs the ordinary deployment and verification.
            return false
        }
        FileUtil.writeAtomically(WanxiangPayload.child(plan.user, MANIFEST), manifest.readText())
        return true
    }

    fun job(root: File, id: UUID) = WanxiangPayload.child(root.canonicalFile, id.toString())

    fun readRequest(job: File): Request {
        val file = WanxiangPayload.child(job, "request.json")
        require(file.isFile && file.length() <= 64 * 1024)
        return json.decodeFromString<Request>(file.readText())
    }

    /**
     * Called by the native maintenance owner after confirming the active workspace. Prepare
     * one transaction for every affected schema, the resource library, and legacy auxiliary cleanup.
     * A deployment failure rolls back the files and the manifest together.
     */
    fun prepare(user: File, shared: File, job: File, request: Request): PreparedRimeInstall? {
        val root = user.canonicalFile
        val yaml = WanxiangYaml()
        val target = request.target
        val files = requestFiles(request)
        val detaching = request.action == Action.DETACH_ORPHAN
        val docs = documents(root, shared.canonicalFile, yaml,
            includeCompiledOnly = detaching || request.action == Action.DELETE_ASSET,
            checkFreshBuild = !detaching)
        val old = manifest(root)
        if (request.action == Action.DELETE_ASSET) {
            require(old.assets.any { it.kind == target.kind && it.file == request.file }) { "资源已不存在" }
            require(old.bindings.none { it.kind == target.kind && it.file == request.file }) { "请先移除所有挂载" }
            val asset = old.assets.first { it.kind == target.kind && it.file == request.file }
            val ref = assetReference(asset)
            require(docs.none { containsReference(it.effective, ref) || containsReference(it.source, ref) } &&
                customFiles(root).none { containsReference(yaml.document(WanxiangAdvancedFiles.read(it)), ref) }
            ) { "资源仍被方案配置引用，请先移除引用" }
            val payload = WanxiangPayload.child(job, "payload")
            require(!payload.exists() && payload.mkdirs())
            val updated = old.copy(assets = old.assets.filterNot { it.kind == target.kind && it.file == request.file })
            FileUtil.writeAtomically(WanxiangPayload.child(payload, MANIFEST), json.encodeToString(Manifest.serializer(), updated))
            val path = assetPath(asset)
            val deletes = listOf(path).filter { WanxiangPayload.child(root, it).isFile }
            return PreparedRimeInstall(root, payload, RimeInstallPolicy.RESOURCE_IMPORT, deletions = deletes)
        }
        require(validSymbol(target.symbol))
        val owners = docs.filter { doc -> doc.scheme.resources.any { it.kind == target.kind && it.symbol == target.symbol } }
        val resource = if (detaching) {
            require(target.scheme.isEmpty() && owners.isEmpty()) { "仍有方案使用此构建资源，请刷新资源列表" }
            Resource(target.symbol, target.symbol, target.kind)
        } else {
            require(docs.any { it.scheme.id == target.scheme }) { "输入方案已不存在" }
            val owner = owners.firstOrNull { it.scheme.id == target.scheme } ?: error("构建资源已改变，请重新选择")
            owner.scheme.resources.first { it.kind == target.kind && it.symbol == target.symbol }
        }
        val assets = old.assets.toMutableList()
        val bindings = old.bindings.toMutableList()
        val kind = resource.kind
        val file = request.file
        val action = request.action
        val payload = WanxiangPayload.child(job, "payload")
        require(!payload.exists() && payload.mkdirs())
        val deletes = linkedSetOf<String>()
        fun stage(path: String, input: File) {
            require(input.isFile && input.length() <= MAX_IMPORT_BYTES) { "资源文件不存在或过大：${input.name}" }
            val dest = WanxiangPayload.child(payload, path)
            FileUtil.writeAtomically(dest) { out -> input.inputStream().use { it.copyTo(out) } }
            deletes.remove(path)
        }
        fun remove(path: String) {
            val staged = WanxiangPayload.child(payload, path)
            if (staged.isFile) check(staged.delete())
            if (WanxiangPayload.child(root, path).isFile) deletes += path
        }
        fun customSource(owner: Document): String {
            val staged = WanxiangPayload.child(payload, "${owner.scheme.id}.custom.yaml")
            return if (staged.isFile) WanxiangAdvancedFiles.read(staged) else owner.custom
        }
        fun sameGroup(b: Binding) = b.kind == kind && b.symbol == resource.symbol
        val current = bindings.firstOrNull { sameGroup(it) && (kind == Kind.AUXILIARY || it.file == file) }
        val currentSourcePatch = current?.sourcePatch == true && current.enabled
        val existing = assets.firstOrNull { it.kind == kind && it.file == file }
        val imported = action == Action.IMPORT
        val attaching = imported || action == Action.ATTACH || action == Action.ENABLE
        if (attaching) {
            require(owners.all { doc -> doc.scheme.resources.first { it.kind == kind && it.symbol == resource.symbol }.importable }) {
                resource.reason.ifBlank { "同名共享资源的配置不支持导入" }
            }
        }
        if (imported) {
            // Validate the entire selection before staging, then create one
            // payload and one manifest for the maintenance owner's transaction.
            for ((index, name) in files.withIndex()) {
                require(assets.none { it.kind == kind && it.file != name && it.file.equals(name, true) }) {
                    "已有仅大小写不同的同名资源：$name"
                }
                val source = importInput(job, index, request.files.isNotEmpty())
                require(source.isFile && source.length() in 1..MAX_IMPORT_BYTES) { "导入文件为空或超过 512 MiB：$name" }
                val prior = assets.firstOrNull { it.kind == kind && it.file == name }
                val asset = Asset(kind, name, assetName(kind, name, source), downloaded = prior?.downloaded == true)
                require(prior != null || !WanxiangPayload.child(root, assetPath(asset)).exists()) {
                    "存在未受管理的同名文件：$name"
                }
                stage(assetPath(asset), source)
                assets.removeAll { it.kind == kind && it.file == name }
                assets += asset
            }
        } else if (attaching) {
            require(existing != null && WanxiangPayload.child(root, assetPath(existing)).isFile) { "资源文件已不存在，请重新导入" }
        }

        if (kind == Kind.AUXILIARY) {
            if (attaching && current != null && !current.enabled && !current.sourcePatch) {
                val path = auxiliaryPath(current.symbol)
                val live = WanxiangPayload.child(root, path)
                val sharedFile = WanxiangPayload.child(shared.canonicalFile, path)
                require(live.isFile || sharedFile.isFile) { "无法迁移 $path：原始辅助码文件缺失" }
            }
            val toMigrate = linkedMapOf<String, Binding>()
            if (current != null && current.enabled && !current.sourcePatch) {
                toMigrate[current.symbol] = current
            }
            if (imported) {
                // Overwriting one library file changes every legacy binding that physically overrides it.
                old.bindings.filter {
                    it.kind == Kind.AUXILIARY && it.enabled && !it.sourcePatch && it.file == file
                }.forEach { if (it.symbol !in toMigrate) toMigrate[it.symbol] = it }
            }
            val migratedOthers = mutableListOf<Pair<Binding, List<Document>>>()
            for (binding in toMigrate.values) {
                val sourcePath = auxiliaryPath(binding.symbol)
                val priorFile = old.assets.firstOrNull { it.kind == Kind.AUXILIARY && it.file == binding.file }
                    ?.let { WanxiangPayload.child(root, assetPath(it)) }?.takeIf(File::isFile)
                val live = WanxiangPayload.child(root, sourcePath)
                val matches = live.isFile && priorFile != null && live.length() <= MAX_IMPORT_BYTES &&
                    live.length() == priorFile.length() &&
                    WanxiangAdvancedFiles.hash(live, MAX_IMPORT_BYTES) == WanxiangAdvancedFiles.hash(priorFile, MAX_IMPORT_BYTES)
                if (binding.originalLocal) {
                    require(matches) { "旧版的辅助码文件已在外部修改，请先检查" }
                    val backup = auxiliaryBackup(binding.symbol)
                    val originalFile = WanxiangPayload.child(root, backup)
                    require(originalFile.isFile) { "无法恢复 $sourcePath：原始辅助码备份缺失" }
                    stage(sourcePath, originalFile)
                    remove(backup)
                } else {
                    val sharedFile = WanxiangPayload.child(shared.canonicalFile, sourcePath)
                    require(sharedFile.isFile) { "无法迁移 $sourcePath：原始共享辅助码文件缺失" }
                    if (live.exists()) {
                        require(matches) { "旧版的共享辅助码文件已被修改，请先检查" }
                        remove(sourcePath)
                    }
                }
                if (binding.symbol != resource.symbol) {
                    val bindingOwners = docs.filter { doc ->
                        doc.scheme.resources.any { it.kind == Kind.AUXILIARY && it.symbol == binding.symbol }
                    }
                    require(bindingOwners.isNotEmpty()) {
                        "无法迁移辅助码 $sourcePath：没有可写入来源补丁的方案，请先解除失效挂载"
                    }
                    val index = bindings.indexOfFirst { it.kind == Kind.AUXILIARY && it.symbol == binding.symbol }
                    require(index >= 0) { "辅助码绑定已改变" }
                    bindings[index] = bindings[index].copy(originalLocal = false, sourcePatch = true)
                    migratedOthers += binding to bindingOwners
                }
            }
            for ((binding, bindingOwners) in migratedOthers) {
                val ref = assetReference(assets, Kind.AUXILIARY, binding.file)
                for (owner in bindingOwners) {
                    val ownerResource = owner.scheme.resources.first {
                        it.kind == Kind.AUXILIARY && it.symbol == binding.symbol
                    }
                    require(refs(yaml, owner.source, ownerResource).none { it == ref }) {
                        "${owner.scheme.name} 已在原方案中直接引用该资源，请先移除原声明"
                    }
                    val original = customSource(owner)
                    val patched = editPatch(original, ownerResource, emptySet(), listOf(ref))
                    if (patched != original) {
                        FileUtil.writeAtomically(WanxiangPayload.child(payload, "${owner.scheme.id}.custom.yaml"), patched)
                    }
                }
            }
            if (!attaching || action == Action.ENABLE) require(current?.file == file) { "挂载已变化" }
            if (current != null) bindings.remove(current)
            if (attaching || action == Action.DISABLE) {
                bindings += Binding(kind, resource.symbol, file, enabled = attaching, sourcePatch = true)
            }
        } else {
            when (action) {
                Action.IMPORT -> {
                    for (name in files) {
                        val index = bindings.indexOfFirst { sameGroup(it) && it.file == name }
                        if (index >= 0) bindings[index] = bindings[index].copy(enabled = true)
                        else bindings += Binding(kind, resource.symbol, name)
                    }
                }
                Action.ATTACH -> {
                    if (current != null) bindings[bindings.indexOf(current)] = current.copy(enabled = true)
                    else bindings += Binding(kind, resource.symbol, file)
                }
                Action.ENABLE, Action.DISABLE -> {
                    require(current != null) { "资源绑定已改变" }
                    bindings[bindings.indexOf(current)] = current.copy(enabled = action == Action.ENABLE)
                }
                Action.DELETE, Action.DETACH_ORPHAN -> {
                    require(current != null) { "资源绑定已改变" }
                    bindings.remove(current)
                }
                Action.DELETE_ASSET -> error("资源库操作已单独处理")
            }
        }
        if (detaching && (kind != Kind.AUXILIARY || currentSourcePatch)) {
            val ref = assetReference(requireNotNull(existing))
            val field = "build/${resource.symbol}/${kind.field}"
            val keys = listOf(field, "$field/+", "$field/=")
            // A removed schema can leave its custom patch behind. Remove this binding's
            // exact entries so reinstalling that schema cannot reactivate the attachment.
            for (custom in customFiles(root)) {
                val original = WanxiangAdvancedFiles.read(custom)
                val patch = yaml.member(yaml.rimeDocument(original), "patch") as? MappingNode ?: continue
                val hasManagedEntry = keys.any { key ->
                    val node = yaml.member(patch, key)
                    if (kind == Kind.AUXILIARY && key == field) node is ScalarNode && node.value == ref
                    else (node as? SequenceNode)?.value.orEmpty().any { it is ScalarNode && it.value == ref }
                }
                if (hasManagedEntry) {
                    val patched = editPatch(original, resource, setOf(ref), emptyList())
                    FileUtil.writeAtomically(WanxiangPayload.child(payload, custom.name), patched)
                }
            }
        }
        // A legacy physical override or a disabled binding owns no source patch, even
        // when a user has written exactly the same path in the meantime.
        val before = old.bindings.filter {
            sameGroup(it) && (kind != Kind.AUXILIARY || (it.enabled && it.sourcePatch))
        }.map { assetReference(old.assets, kind, it.file) }.toSet()
        val after = bindings.filter { sameGroup(it) && it.enabled }.map { assetReference(assets, kind, it.file) }
        // EVO compiles one packs/rewrite artifact per resource name. Every installed
        // declaration of that resource must receive the same managed list, including
        // currently inactive schemas. Different resource names stay independent.
        for (owner in owners) {
            require(refs(yaml, owner.source, resource).none { it in before || it in after }) {
                "${owner.scheme.name} 已在原方案中直接引用该资源，请先移除原声明"
            }
            val original = customSource(owner)
            val patched = editPatch(original, resource, before, after)
            if (patched != original) {
                FileUtil.writeAtomically(WanxiangPayload.child(payload, "${owner.scheme.id}.custom.yaml"), patched)
            }
        }

        // Removing a binding only edits the scheme attachment list. The library asset and
        // file remain reusable; permanent removal is an explicit DELETE_ASSET operation.
        val updated = Manifest(assets, bindings)
        require(updated.assets.size <= 2000 && updated.bindings.size <= 8000) { "导入资源过多" }
        val manifestText = json.encodeToString(Manifest.serializer(), updated)
        require(manifestText.toByteArray().size <= MAX_METADATA)
        FileUtil.writeAtomically(WanxiangPayload.child(payload, MANIFEST), manifestText)
        val resourceReference = (assets.firstOrNull { it.kind == kind && it.file == file } ?: existing)?.let(::assetReference)
        return PreparedRimeInstall(root, payload, RimeInstallPolicy.RESOURCE_IMPORT, deletions = deletes.toList(),
            resourceReference = resourceReference)
    }
}
