/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import android.app.Application
import org.fcitx.fcitx5.android.data.RimeResourceImports.Action
import org.fcitx.fcitx5.android.data.RimeResourceImports.Kind
import org.fcitx.fcitx5.android.data.RimeResourceImports.Request
import org.fcitx.fcitx5.android.data.RimeResourceImports.Resource
import org.fcitx.fcitx5.android.data.RimeResourceImports.Target
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RimeResourceImportsTest {
    @get:Rule val temp = TemporaryFolder()
    private val yaml = WanxiangYaml()

    private fun put(root: File, path: String, text: String) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private fun schema(user: File, id: String, symbol: String, kind: String = "dictionary", label: String? = null) {
        val source = put(user, "$id.schema.yaml", buildString {
            append("schema:\n  schema_id: $id\n  name: $id\nbuild:\n  $symbol:\n    type: $kind\n")
            if (label != null) append("    label: $label\n")
            when (kind) {
                "dictionary" -> append("    prism: []\n")
                "rewrite" -> append("    files: [data/original.txt]\n")
                "auxiliary" -> append("    aux: {}\n")
            }
        })
        // This fixture stands in for the native compiled configuration.
        put(user, "build/$id.schema.yaml", source.readText())
    }

    private fun apply(user: File, shared: File, scheme: String, symbol: String, kind: Kind,
                      action: Action, file: String, input: String? = null, activate: () -> Unit = {}) {
        val job = temp.newFolder()
        if (input != null) put(job, "input", input)
        val request = Request(Target("test", user.canonicalPath, scheme, symbol, kind), action, file)
        val plan = requireNotNull(RimeResourceImports.prepare(user, shared, job, request))
        RimeProfileUpdateInstaller.install(plan, stop = {}, restart = { compileFixture(user) }) {
            activate()
            RimeResourceImports.verifyDeployment(user, shared, request, plan.resourceReference)
        }
    }

    // A fixture for simple native append directives, never used in production.
    private fun compileFixture(user: File) {
        user.listFiles().orEmpty().filter { it.name.endsWith(".schema.yaml") }.forEach { source ->
            val root = yaml.rimeDocument(source.readText())
            val custom = File(user, source.name.removeSuffix(".schema.yaml") + ".custom.yaml")
            if (custom.isFile) {
                val patch = yaml.member(yaml.document(custom.readText()), "patch") as? MappingNode
                patch?.value?.forEach { entry ->
                    val field = yaml.key(entry.keyNode)
                    if (field.endsWith("/+") && entry.valueNode is SequenceNode) {
                        val path = field.removeSuffix("/+")
                        val before = (yaml.get(root, path) as? SequenceNode)?.value.orEmpty()
                        yaml.set(root, path, yaml.sequence(before + (entry.valueNode as SequenceNode).value))
                    }
                }
            }
            put(user, "build/${source.name}", yaml.dump(root))
        }
    }

    private fun list(text: String, key: String): List<String> {
        val root = yaml.document(text)
        val patch = yaml.member(root, "patch") as? MappingNode ?: return emptyList()
        return (yaml.member(patch, key) as? SequenceNode)?.value.orEmpty().map { (it as ScalarNode).value }
    }

    @Test fun nativeFilesAreSharedByResourceNameAndDifferentResourcesCanReuseTheSameAsset() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon", label = "扩展词库")
        schema(user, "beta", "\$lexicon", label = "共享词库")
        schema(user, "gamma", "\$shortcuts")
        val original = "---\nname: Personal vocabulary\nversion: '1'\n...\n测试\tce shi\t5\n"
        val file = "example.dict.yaml"
        val ref = RimeResourceImports.reference(Kind.DICTIONARY, file)
        val asset = File(user, "$ref.dict.yaml")
        val key = "build/\$lexicon/packs/+"
        val thirdKey = "build/\$shortcuts/packs/+"
        fun values(id: String, field: String) = File(user, "$id.custom.yaml")
            .takeIf(File::isFile)?.let { list(it.readText(), field) }.orEmpty()

        apply(user, shared, "alpha", "\$lexicon", Kind.DICTIONARY, Action.IMPORT, file, original)
        assertEquals(original, asset.readText())
        assertEquals(listOf(ref), values("alpha", key))
        assertEquals(listOf(ref), values("beta", key))
        assertTrue(values("gamma", thirdKey).isEmpty())
        val catalog = RimeResourceImports.catalog("test", user, shared)
        assertEquals("Personal vocabulary", catalog.manifest.assets.single().name)
        assertEquals("\$shortcuts", catalog.schemes.single { it.id == "gamma" }.resources.single().label)
        assertEquals("扩展词库", catalog.schemes.single { it.id == "alpha" }.resources.single().label)

        apply(user, shared, "gamma", "\$shortcuts", Kind.DICTIONARY, Action.ATTACH, file)
        assertEquals(listOf(ref), values("gamma", thirdKey))
        apply(user, shared, "beta", "\$lexicon", Kind.DICTIONARY, Action.DISABLE, file)
        assertTrue(values("alpha", key).isEmpty())
        assertTrue(values("beta", key).isEmpty())
        assertEquals(listOf(ref), values("gamma", thirdKey))
        assertTrue(asset.isFile)

        val replacement = original.replace("Personal vocabulary", "New vocabulary")
        apply(user, shared, "alpha", "\$lexicon", Kind.DICTIONARY, Action.IMPORT, file, replacement)
        assertEquals(replacement, asset.readText())
        assertEquals(listOf(ref), values("alpha", key))
        assertEquals(listOf(ref), values("beta", key))
        assertEquals(1, RimeResourceImports.catalog("test", user, shared).manifest.assets.size)
        apply(user, shared, "alpha", "\$lexicon", Kind.DICTIONARY, Action.DELETE, file)
        assertTrue(asset.isFile)
        apply(user, shared, "gamma", "\$shortcuts", Kind.DICTIONARY, Action.DELETE, file)
        assertTrue(asset.isFile)
        assertTrue(RimeResourceImports.catalog("test", user, shared).manifest.bindings.isEmpty())
        assertEquals(file, RimeResourceImports.catalog("test", user, shared).manifest.assets.single().file)
        apply(user, shared, "", "", Kind.DICTIONARY, Action.DELETE_ASSET, file)
        assertFalse(asset.exists())
    }

    @Test fun removingADisabledAttachmentCommitsOnlyTheCatalog() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        val symbol = "\$lexicon"
        schema(user, "alpha", symbol)
        val file = "extra.dict.yaml"
        val content = "---\nname: extra\n...\n测试\tce shi\t5\n"
        apply(user, shared, "alpha", symbol, Kind.DICTIONARY, Action.IMPORT, file, content)
        val request = Request(Target("test", user.canonicalPath, "alpha", symbol, Kind.DICTIONARY),
            Action.DELETE, file)
        val enabled = requireNotNull(RimeResourceImports.prepare(user, shared, temp.newFolder(), request))
        assertFalse(RimeResourceImports.commitCatalogOnly(enabled) { fail("Enabled mount needs deployment") })

        apply(user, shared, "alpha", symbol, Kind.DICTIONARY, Action.DISABLE, file)
        val before = File(user, "build/alpha.schema.yaml").lastModified()
        val disabled = requireNotNull(RimeResourceImports.prepare(user, shared, temp.newFolder(), request))
        assertFalse(RimeResourceImports.commitCatalogOnly(disabled) {
            throw IllegalArgumentException("Compiled attachment is stale")
        })
        assertFalse(RimeResourceImports.catalog("test", user, shared).manifest.bindings.single().enabled)
        val pending = File(user, ".wanxiang-update").apply { check(mkdirs()) }
        assertFalse(RimeResourceImports.commitCatalogOnly(disabled) { fail("Pending transaction needs recovery") })
        assertTrue(pending.delete())
        assertTrue(RimeResourceImports.commitCatalogOnly(disabled) {
            RimeResourceImports.verifyDeployment(user, shared, request, disabled.resourceReference)
        })
        assertEquals(before, File(user, "build/alpha.schema.yaml").lastModified())
        val catalog = RimeResourceImports.catalog("test", user, shared)
        assertTrue(catalog.manifest.bindings.isEmpty())
        assertEquals(file, catalog.manifest.assets.single().file)
        assertEquals(content, File(user, "resource_imports/dictionary/$file").readText())
    }

    @Test fun batchImportStagesAllFilesAndSharedAttachmentsInOneInstall() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon")
        schema(user, "beta", "\$lexicon")
        schema(user, "gamma", "\$other")
        val job = temp.newFolder()
        val files = listOf("first.dict.yaml", "second.dict.yaml")
        val contents = files.mapIndexed { index, file ->
            "---\nname: ${file.removeSuffix(".dict.yaml")}\n...\n测试\tce shi\t${index + 1}\n"
        }
        files.indices.forEach { put(job, "input-$it", contents[it]) }
        val request = Request(Target("test", user.canonicalPath, "alpha", "\$lexicon", Kind.DICTIONARY),
            Action.IMPORT, files.first(), files)
        val plan = requireNotNull(RimeResourceImports.prepare(user, shared, job, request))
        assertFalse(File(user, "resource_imports/manifest.json").exists())
        assertFalse(File(user, "alpha.custom.yaml").exists())
        var activations = 0
        RimeProfileUpdateInstaller.install(plan, stop = {}, restart = {
            activations++
            compileFixture(user)
            RimeResourceImports.verifyDeployment(user, shared, request, plan.resourceReference)
        })
        assertEquals(1, activations)
        val refs = files.map { RimeResourceImports.reference(Kind.DICTIONARY, it) }
        for (id in listOf("alpha", "beta"))
            assertEquals(refs, list(File(user, "$id.custom.yaml").readText(), "build/\$lexicon/packs/+"))
        assertFalse(File(user, "gamma.custom.yaml").exists())
        files.indices.forEach {
            assertEquals(contents[it], File(user, "resource_imports/dictionary/${files[it]}").readText())
        }
        val catalog = RimeResourceImports.catalog("test", user, shared)
        assertEquals(files, catalog.manifest.assets.map { it.file })
        assertEquals(files, catalog.manifest.bindings.map { it.file })
    }

    @Test fun failedBatchDeploymentRestoresAllExistingFilesAndPatches() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon")
        schema(user, "beta", "\$lexicon")
        val previous = "---\nname: first\n...\n旧词\tjiu ci\t1\n"
        apply(user, shared, "alpha", "\$lexicon", Kind.DICTIONARY, Action.IMPORT, "first.dict.yaml", previous)
        val originalManifest = File(user, "resource_imports/manifest.json").readBytes()
        val originalAlpha = File(user, "alpha.custom.yaml").readBytes()
        val originalBeta = File(user, "beta.custom.yaml").readBytes()
        val job = temp.newFolder()
        val files = listOf("first.dict.yaml", "second.dict.yaml")
        put(job, "input-0", previous.replace("旧词", "新词"))
        put(job, "input-1", "---\nname: second\n...\n新词\txin ci\t1\n")
        val request = Request(Target("test", user.canonicalPath, "alpha", "\$lexicon", Kind.DICTIONARY),
            Action.IMPORT, files.first(), files)
        val plan = requireNotNull(RimeResourceImports.prepare(user, shared, job, request))
        assertTrue(runCatching {
            RimeProfileUpdateInstaller.install(plan, stop = {}, restart = {
                error("simulated deployment failure")
            })
        }.isFailure)
        assertArrayEquals(originalManifest, File(user, "resource_imports/manifest.json").readBytes())
        assertArrayEquals(originalAlpha, File(user, "alpha.custom.yaml").readBytes())
        assertArrayEquals(originalBeta, File(user, "beta.custom.yaml").readBytes())
        assertEquals(previous, File(user, "resource_imports/dictionary/first.dict.yaml").readText())
        assertFalse(File(user, "resource_imports/dictionary/second.dict.yaml").exists())
    }

    @Test fun invalidBatchNeverPublishesAnyFilesOrBindings() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon")
        val files = listOf("first.dict.yaml", "second.dict.yaml")
        val job = temp.newFolder()
        put(job, "input-0", "---\nname: first\n...\n")
        put(job, "input-1", "")
        val request = Request(Target("test", user.canonicalPath, "alpha", "\$lexicon", Kind.DICTIONARY),
            Action.IMPORT, files.first(), files)
        assertTrue(runCatching { RimeResourceImports.prepare(user, shared, job, request) }.isFailure)
        assertFalse(File(user, "resource_imports/manifest.json").exists())
        assertFalse(File(user, "resource_imports/dictionary/first.dict.yaml").exists())
        assertFalse(File(user, "alpha.custom.yaml").exists())
        assertTrue(runCatching {
            RimeResourceImports.validateSelection(Kind.DICTIONARY, listOf("same.dict.yaml", "Same.dict.yaml"))
        }.isFailure)
        assertTrue(runCatching {
            RimeResourceImports.validateSelection(Kind.AUXILIARY, listOf("first.yaml", "second.yaml"))
        }.isFailure)
        assertTrue(runCatching {
            RimeResourceImports.validateSelection(Kind.DICTIONARY, listOf("first.dict.yaml", "invalid.txt"))
        }.isFailure)
    }

    @Test fun listPatchesPreserveUserEntriesAndDoNotDependOnResourceLabels() {
        val resource = Resource("\$arbitrary", "任何用途", Kind.DICTIONARY)
        val field = "build/\$arbitrary/packs/+"
        val base = "patch:\n  menu/page_size: 7\n  $field: [personal, resource_imports/dictionary/old]\n"
        val old = "resource_imports/dictionary/old"
        val next = "resource_imports/dictionary/new"
        val patched = RimeResourceImports.editPatch(base, resource, setOf(old), listOf(next))
        assertEquals(listOf("personal", next), list(patched, field))
        val disabled = RimeResourceImports.editPatch(patched, resource, setOf(next), emptyList())
        assertEquals(listOf("personal"), list(disabled, field))
        val patch = yaml.member(yaml.document(disabled), "patch") as MappingNode
        assertEquals("7", (yaml.member(patch, "menu/page_size") as ScalarNode).value)
        assertTrue(runCatching {
            RimeResourceImports.editPatch("patch:\n  build/\$arbitrary/packs/@0: other\n",
                resource, emptySet(), listOf(next))
        }.isFailure)
        assertTrue(runCatching {
            RimeResourceImports.editPatch("patch:\n  build/\$arbitrary: {type: dictionary}\n",
                resource, emptySet(), listOf(next))
        }.isFailure)
    }

    @Test fun rewriteUsesOriginalFilesAndAppendsAPlainTextSource() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "convert", "\$mapping", "rewrite")
        val source = "甲\t乙\n"
        put(user, "data/original.txt", "丙\t丁\n")
        apply(user, shared, "convert", "\$mapping", Kind.REWRITE, Action.IMPORT, "more.txt", source)
        val path = RimeResourceImports.reference(Kind.REWRITE, "more.txt")
        assertEquals(source, File(user, path).readText())
        assertEquals("丙\t丁\n", File(user, "data/original.txt").readText())
        assertEquals(listOf(path), list(File(user, "convert.custom.yaml").readText(), "build/\$mapping/files/+"))
        assertTrue(File(user, "convert.schema.yaml").readText().contains("files: [data/original.txt]"))
    }

    @Test fun auxiliaryReplacementRestoresOriginalAndDeletionRollsBackIfDeploymentFails() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        val live = put(user, "codes.yaml", "字\told\n")
        val replacement = "字\tnew\n"
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "alternative.yaml", replacement)
        assertEquals(replacement, live.readText())
        assertEquals(setOf("codes.yaml"), RimeResourceImports.protectedPaths(user))
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DISABLE, "alternative.yaml")
        assertEquals("字\told\n", live.readText())
        assertTrue(RimeResourceImports.protectedPaths(user).isEmpty())
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.ENABLE, "alternative.yaml")
        assertEquals(replacement, live.readText())
        assertTrue(runCatching {
            apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DELETE, "alternative.yaml") {
                assertEquals("字\told\n", live.readText())
                error("deploy failed")
            }
        }.isFailure)
        assertEquals(replacement, live.readText())
        assertTrue(File(user, RimeResourceImports.reference(Kind.AUXILIARY, "alternative.yaml")).isFile)
        assertTrue(RimeResourceImports.catalog("test", user, shared).manifest.bindings.single().enabled)
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DELETE, "alternative.yaml")
        assertEquals("字\told\n", live.readText())
        assertTrue(File(user, RimeResourceImports.reference(Kind.AUXILIARY, "alternative.yaml")).isFile)
        apply(user, shared, "", "", Kind.AUXILIARY, Action.DELETE_ASSET, "alternative.yaml")
        assertFalse(File(user, RimeResourceImports.reference(Kind.AUXILIARY, "alternative.yaml")).exists())
    }

    @Test fun incompatibleFileExtensionsAreRejectedWithoutEncodingConversion() {
        assertTrue(runCatching { RimeResourceImports.validateFile(Kind.DICTIONARY, "words.tsv") }.isFailure)
        assertTrue(runCatching { RimeResourceImports.validateFile(Kind.REWRITE, "words.dict.yaml") }.isFailure)
        assertTrue(runCatching { RimeResourceImports.validateFile(Kind.AUXILIARY, "../aux.yaml") }.isFailure)
        RimeResourceImports.validateFile(Kind.DICTIONARY, "我的词库.dict.yaml")
        RimeResourceImports.validateFile(Kind.REWRITE, "转换.txt")
        RimeResourceImports.validateFile(Kind.AUXILIARY, "辅助码.yaml")
    }

    @Test fun explicitReplacementPatchDoesNotDiscardManagedPacks() {
        val resource = Resource("\$lexicon", "Lexicon", Kind.DICTIONARY)
        val field = "build/\$lexicon/packs/="
        val append = "build/\$lexicon/packs/+"
        val added = "resource_imports/dictionary/extra"
        val conflicting = "patch:\n  $field: [base_pack]\n  $append: [unrelated]\n"
        assertTrue(runCatching {
            RimeResourceImports.editPatch(conflicting, resource, emptySet(), listOf(added))
        }.isFailure)
        val base = "patch:\n  $field: [base_pack]\n"
        val updated = RimeResourceImports.editPatch(base, resource, emptySet(), listOf(added))
        assertEquals(listOf("base_pack", added), list(updated, field))
        assertTrue(list(updated, append).isEmpty())
        val disabled = RimeResourceImports.editPatch(updated, resource, setOf(added), emptyList())
        assertEquals(listOf("base_pack"), list(disabled, field))
        assertTrue(list(disabled, append).isEmpty())
    }

    @Test fun repeatedAuxiliaryReplacementKeepsTheOriginalAndReenableSnapshotsCurrentSource() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        val live = put(user, "codes.yaml", "字\toriginal\n")
        val backup = File(user, "resource_imports/original/codes.yaml")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "first.yaml", "字\tfirst\n")
        assertEquals("字\toriginal\n", backup.readText())
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "second.yaml", "字\tsecond\n")
        assertEquals("字\toriginal\n", backup.readText())
        assertEquals("字\tsecond\n", live.readText())
        apply(user, shared, "", "", Kind.AUXILIARY, Action.DELETE_ASSET, "first.yaml")
        assertFalse(File(user, "resource_imports/auxiliary/first.yaml").exists())
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DISABLE, "second.yaml")
        assertEquals("字\toriginal\n", live.readText())
        assertFalse(backup.exists())
        live.writeText("字\tupdated-original\n")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.ENABLE, "second.yaml")
        assertEquals("字\tupdated-original\n", backup.readText())
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DELETE, "second.yaml")
        assertEquals("字\tupdated-original\n", live.readText())
        assertFalse(backup.exists())
    }

    @Test fun auxiliaryWithSharedOriginalRestoresByRemovingOnlyTheUserOverride() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        val original = put(shared, "codes.yaml", "字\tshared\n")
        val live = File(user, "codes.yaml")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "extra.yaml", "字\textra\n")
        assertEquals("字\textra\n", live.readText())
        assertFalse(File(user, "resource_imports/original/codes.yaml").exists())
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DISABLE, "extra.yaml")
        assertFalse(live.exists())
        assertEquals("字\tshared\n", original.readText())
    }

    @Test fun missingAuxiliaryBackupRejectsDestructiveOperationsAndKeepsLiveData() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        val live = put(user, "codes.yaml", "字\toriginal\n")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "extra.yaml", "字\textra\n")
        assertTrue(File(user, "resource_imports/original/codes.yaml").delete())
        assertTrue(runCatching {
            apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DELETE, "extra.yaml")
        }.isFailure)
        assertTrue(runCatching {
            apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "extra.yaml", "字\tother\n")
        }.isFailure)
        assertEquals("字\textra\n", live.readText())
        val catalog = RimeResourceImports.catalog("test", user, shared)
        assertTrue(catalog.manifest.bindings.single().enabled)
        assertTrue(catalog.schemes.single().resources.single().warning.isNotBlank())
    }

    @Test fun unusedLibraryDeletionRejectsAttachmentsAndManualReferences() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        put(user, "codes.yaml", "字\toriginal\n")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "old.yaml", "字\told\n")
        assertTrue(runCatching {
            apply(user, shared, "", "", Kind.AUXILIARY, Action.DELETE_ASSET, "old.yaml")
        }.isFailure)
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "new.yaml", "字\tnew\n")
        assertTrue(File(user, "resource_imports/auxiliary/old.yaml").isFile)
        apply(user, shared, "", "", Kind.AUXILIARY, Action.DELETE_ASSET, "old.yaml")
        assertFalse(File(user, "resource_imports/auxiliary/old.yaml").exists())
        assertEquals("字\tnew\n", File(user, "codes.yaml").readText())
    }

    @Test fun removedDeclarationCanBeDetachedWithoutTouchingOtherBindingsOrFiles() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$old")
        schema(user, "beta", "\$retained")
        val file = "example.dict.yaml"
        val ref = RimeResourceImports.reference(Kind.DICTIONARY, file)
        val key = "build/\$old/packs/+"
        val custom = put(user, "alpha.custom.yaml", "patch:\n  menu/page_size: 7\n  $key: [personal]\n")
        compileFixture(user)
        apply(user, shared, "alpha", "\$old", Kind.DICTIONARY, Action.IMPORT, file, "字\tzi\n")
        apply(user, shared, "beta", "\$retained", Kind.DICTIONARY, Action.ATTACH, file)
        schema(user, "alpha", "\$renamed")
        compileFixture(user)
        val before = RimeResourceImports.catalog("test", user, shared)
        assertEquals("\$old", before.orphanedBindings.single().symbol)
        assertEquals(listOf("personal", ref), list(custom.readText(), key))

        fun detach(validate: () -> Unit = {}) =
            apply(user, shared, "", "\$old", Kind.DICTIONARY, Action.DETACH_ORPHAN, file, activate = validate)
        assertEquals("deploy failed", runCatching { detach { error("deploy failed") } }.exceptionOrNull()?.message)
        assertEquals(listOf("personal", ref), list(custom.readText(), key))
        assertEquals(before.manifest, RimeResourceImports.catalog("test", user, shared).manifest)

        detach()
        val after = RimeResourceImports.catalog("test", user, shared)
        assertTrue(after.orphanedBindings.isEmpty())
        assertEquals("\$retained", after.manifest.bindings.single().symbol)
        assertEquals(before.manifest.assets, after.manifest.assets)
        assertEquals(listOf("personal"), list(custom.readText(), key))
        assertTrue(custom.readText().contains("menu/page_size: 7"))
        assertEquals("字\tzi\n", File(user, "$ref.dict.yaml").readText())
        assertTrue(runCatching { apply(user, shared, "", "", Kind.DICTIONARY, Action.DELETE_ASSET, file) }.isFailure)
    }

    @Test fun compiledOnlyOrUnresolvedSchemasProtectBindingsAndRemovedSchemasLeaveCleanPatches() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$old")
        val file = "example.dict.yaml"
        apply(user, shared, "alpha", "\$old", Kind.DICTIONARY, Action.IMPORT, file, "字\tzi\n")
        assertTrue(File(user, "alpha.schema.yaml").delete())
        fun catalog() = RimeResourceImports.catalog("test", user, shared)
        fun detach() = apply(user, shared, "", "\$old", Kind.DICTIONARY, Action.DETACH_ORPHAN, file)
        assertTrue(catalog().orphanedBindings.isEmpty())
        assertTrue(runCatching { detach() }.isFailure)

        assertTrue(File(user, "build/alpha.schema.yaml").delete())
        val pending = put(user, "pending.schema.yaml", "schema: {schema_id: pending}\n")
        assertTrue(catalog().orphanedBindings.isEmpty())
        assertTrue(runCatching { detach() }.isFailure)

        assertTrue(pending.delete())
        assertEquals(file, catalog().orphanedBindings.single().file)
        detach()
        assertTrue(list(File(user, "alpha.custom.yaml").readText(), "build/\$old/packs/+").isEmpty())
        assertTrue(catalog().manifest.bindings.isEmpty())
        val reference = RimeResourceImports.reference(Kind.DICTIONARY, file)
        val manual = put(user, "another.custom.yaml", "patch: {'build/\$retained/packs/+': ['$reference']}\n")
        fun deleteAsset() = apply(user, shared, "", "", Kind.DICTIONARY, Action.DELETE_ASSET, file)
        assertEquals("资源仍被方案配置引用，请先移除引用", runCatching { deleteAsset() }.exceptionOrNull()?.message)
        assertTrue(File(user, "$reference.dict.yaml").isFile)
        assertTrue(manual.delete())
        deleteAsset()
        assertFalse(File(user, "$reference.dict.yaml").exists())
    }

    @Test fun orphanedAuxiliaryRestoresTheOriginalAndProtectsChangesMadeOutsideTheApp() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        val file = "replacement.yaml"
        val live = put(user, "codes.yaml", "字\toriginal\n")
        val original = File(user, "resource_imports/original/codes.yaml")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, file, "字\treplacement\n")
        schema(user, "alpha", "\$new_codes", "auxiliary")
        fun detach() = apply(user, shared, "", "\$codes", Kind.AUXILIARY, Action.DETACH_ORPHAN, file)
        live.writeText("字\tlocal edit\n")
        assertTrue(runCatching { detach() }.isFailure)
        assertEquals("字\tlocal edit\n", live.readText())
        assertEquals("字\toriginal\n", original.readText())

        live.writeText("字\treplacement\n")
        detach()
        assertEquals("字\toriginal\n", live.readText())
        assertFalse(original.exists())
        assertTrue(RimeResourceImports.catalog("test", user, shared).manifest.bindings.isEmpty())
        assertTrue(File(user, RimeResourceImports.reference(Kind.AUXILIARY, file)).isFile)
    }

    @Test fun multipleOrphanedBindingsCanBeDetachedSequentiallyWhenBuildStaysOlderThanCustomPatch() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$old")
        val first = "first.dict.yaml"
        val second = "second.dict.yaml"
        apply(user, shared, "alpha", "\$old", Kind.DICTIONARY, Action.IMPORT, first, "甲\tjia\n")
        apply(user, shared, "alpha", "\$old", Kind.DICTIONARY, Action.IMPORT, second, "乙\tyi\n")
        schema(user, "alpha", "\$renamed")
        val built = File(user, "build/alpha.schema.yaml")
        val custom = File(user, "alpha.custom.yaml")
        // Simulate librime skipping recompilation while another orphaned entry remains in the patch.
        assertTrue(built.setLastModified(custom.lastModified() - 5_000L))
        fun detachWithoutRecompile(file: String) {
            val job = temp.newFolder()
            val request = Request(Target("test", user.canonicalPath, "", "\$old", Kind.DICTIONARY), Action.DETACH_ORPHAN, file)
            val plan = requireNotNull(RimeResourceImports.prepare(user, shared, job, request))
            RimeProfileUpdateInstaller.install(plan, stop = {}, restart = {}) {
                RimeResourceImports.verifyDeployment(user, shared, request, plan.resourceReference)
            }
        }
        detachWithoutRecompile(first)
        assertEquals(listOf(second), RimeResourceImports.catalog("test", user, shared).orphanedBindings.map { it.file })
        detachWithoutRecompile(second)
        assertTrue(RimeResourceImports.catalog("test", user, shared).orphanedBindings.isEmpty())
        assertTrue(list(custom.readText(), "build/\$old/packs/+").isEmpty())
    }

    @Test fun schemeUpdatePreservesActiveAuxiliaryOverridesAndLibraryFiles() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        val payload = temp.newFolder()
        schema(user, "alpha", "\$codes", "auxiliary")
        val live = put(user, "codes.yaml", "字\toriginal\n")
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.IMPORT, "extra.yaml", "字\textra\n")
        val incoming = put(payload, "codes.yaml", "字\tupstream\n")
        val manifest = put(payload, "resource_imports/manifest.json", "{}")
        val unrelated = put(payload, "alpha.schema.yaml", "schema: {schema_id: alpha}\n")
        RimeResourceImports.protectUpdate(payload, user)
        assertFalse(incoming.exists())
        assertFalse(manifest.exists())
        assertTrue(unrelated.isFile)
        assertEquals("字\textra\n", live.readText())
        assertEquals("字\toriginal\n", File(user, "resource_imports/original/codes.yaml").readText())
        apply(user, shared, "alpha", "\$codes", Kind.AUXILIARY, Action.DISABLE, "extra.yaml")
        val next = put(payload, "codes.yaml", "字\tupstream\n")
        RimeResourceImports.protectUpdate(payload, user)
        assertTrue(next.isFile)
    }

    @Test fun malformedSchemaDoesNotHideOtherResourcesFromTheCatalog() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon")
        put(user, "broken.schema.yaml", "schema: [unterminated")
        val catalog = RimeResourceImports.catalog("test", user, shared)
        assertEquals(listOf("alpha", "broken"), catalog.schemes.map { it.id })
        assertEquals("\$lexicon", catalog.schemes.first().resources.single().symbol)
        assertTrue(catalog.schemes.last().error.isNotBlank())
    }

    @Test fun cancellingCatalogTraversalDoesNotBecomeASchemaLoadWarning() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon")
        schema(user, "beta", "\$lexicon")
        val cancelled = kotlinx.coroutines.CancellationException("superseded")
        var checks = 0
        val failure = runCatching {
            RimeResourceImports.catalog("test", user, shared) {
                if (++checks == 5) throw cancelled
            }
        }.exceptionOrNull()
        assertSame(cancelled, failure)
        assertEquals(5, checks)
    }

    @Test fun sourceInspectionUsesRimeLastValueWithoutRelaxingPatchValidation() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon", label = "扩展词库")
        val source = File(user, "alpha.schema.yaml")
        source.appendText("emoji: {opencc_config: old.json}\nemoji: {data: extra}\n")
        val original = source.readText()
        put(user, "build/alpha.schema.yaml", original)
        val document = yaml.rimeDocument(original)
        assertEquals("extra", (yaml.get(document, "emoji/data") as ScalarNode).value)
        assertNull(yaml.get(document, "emoji/opencc_config"))
        assertTrue(runCatching { yaml.document(original) }.isFailure)
        val scheme = RimeResourceImports.catalog("test", user, shared).schemes.single()
        assertEquals("", scheme.error)
        assertEquals("扩展词库", scheme.resources.single().label)
        apply(user, shared, "alpha", "\$lexicon", Kind.DICTIONARY, Action.IMPORT,
            "words.dict.yaml", "---\nname: words\n...\n测试\tce shi\t1\n")
        assertEquals(original, source.readText())
        assertEquals(listOf(RimeResourceImports.reference(Kind.DICTIONARY, "words.dict.yaml")),
            list(File(user, "alpha.custom.yaml").readText(), "build/\$lexicon/packs/+"))
        val duplicatePatch = "patch:\n  menu/page_size: 5\n  menu/page_size: 6\n"
        assertTrue(runCatching {
            RimeResourceImports.editPatch(duplicatePatch, scheme.resources.single(), emptySet(), emptyList())
        }.isFailure)
    }

    @Test fun freshDeployedSchemaIsReadWithoutReparsingSourceOrCustomPatch() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        val source = put(user, "alpha.schema.yaml", "schema: [unterminated")
        val custom = put(user, "alpha.custom.yaml", "patch: [unterminated")
        val compiled = put(user, "build/alpha.schema.yaml",
            "schema: {schema_id: alpha, name: Compiled}\nbuild:\n  \$lexicon: {type: dictionary, label: Compiled resource}\n")
        val now = System.currentTimeMillis()
        assertTrue(source.setLastModified(now - 20_000))
        assertTrue(custom.setLastModified(now - 20_000))
        assertTrue(compiled.setLastModified(now - 10_000))
        val scheme = RimeResourceImports.catalog("test", user, shared).schemes.single()
        assertEquals("Compiled", scheme.name)
        assertEquals("Compiled resource", scheme.resources.single().label)
        assertEquals("", scheme.error)
        // A source edit does not alter the displayed native snapshot until redeployment.
        assertTrue(source.setLastModified(now))
        assertEquals("Compiled resource", RimeResourceImports.catalog("test", user, shared).schemes.single().resources.single().label)
        assertTrue(runCatching {
            apply(user, shared, "alpha", "\$lexicon", Kind.DICTIONARY, Action.IMPORT, "extra.dict.yaml", "---\nname: extra\n...\n")
        }.isFailure)
    }

    @Test fun undeployedSourceAndCustomPatchAreNeverTreatedAsEffectiveConfiguration() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "alpha", "\$lexicon")
        assertTrue(File(user, "build/alpha.schema.yaml").delete())
        put(user, "alpha.custom.yaml", "patch: {'build/\$lexicon/label': Changed}")
        val scheme = RimeResourceImports.catalog("test", user, shared).schemes.single()
        assertTrue(scheme.resources.isEmpty())
        assertTrue(scheme.error.isNotBlank())
    }

    @Test fun officialExtrasMountInEverySharedDictionaryAndRemainManageable() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "wanxiang", "\$wanxiang")
        schema(user, "wanxiang_9key", "\$wanxiang")
        schema(user, "wanxiang_english", "\$wanxiang_english")
        val key = "build/\$wanxiang/packs/+"
        put(user, "wanxiang.custom.yaml", "patch:\n  menu/page_size: 7\n  $key: [personal]\n")
        val source = "---\r\nname: yixue\r\n...\r\n女儿\tnǚ ér\t100\r\n"
        repeat(2) {
            val payload = temp.newFolder()
            put(payload, "dicts/yixue.dict.yaml", source)
            // Selected but not downloaded (404) must not be mounted.
            val mount = requireNotNull(RimeResourceImports.prepareWanxiangExtras(user, shared, payload, listOf("yixue", "missing")))
            assertEquals(setOf("wanxiang", "wanxiang_9key"), mount.owners)
            assertEquals(listOf("dicts/yixue"), mount.references)
            WanxiangUpdateTransaction.install(user, payload, {
                compileFixture(user)
                RimeResourceImports.verifyWanxiangExtras(user, shared, mount)
            }, {}, generic = true)
            assertArrayEquals(source.toByteArray(), File(user, "dicts/yixue.dict.yaml").readBytes())
            assertEquals(listOf("personal", "dicts/yixue"), list(File(user, "wanxiang.custom.yaml").readText(), key))
            assertEquals(listOf("dicts/yixue"), list(File(user, "wanxiang_9key.custom.yaml").readText(), key))
            assertFalse(File(user, "wanxiang_english.custom.yaml").exists())
            assertTrue(File(user, "wanxiang.custom.yaml").readText().contains("menu/page_size: 7"))
        }
        val asset = RimeResourceImports.catalog("test", user, shared).manifest.assets.single()
        assertTrue(asset.downloaded)
        assertTrue(RimeResourceImports.catalog("test", user, shared).missingAssets.isEmpty())
        apply(user, shared, "wanxiang", "\$wanxiang", Kind.DICTIONARY, Action.DISABLE, "yixue.dict.yaml")
        assertEquals(listOf("personal"), list(File(user, "wanxiang.custom.yaml").readText(), key))
        assertTrue(File(user, "dicts/yixue.dict.yaml").isFile)
        apply(user, shared, "wanxiang_9key", "\$wanxiang", Kind.DICTIONARY, Action.ENABLE, "yixue.dict.yaml")
        assertEquals(listOf("dicts/yixue"), list(File(user, "wanxiang_9key.custom.yaml").readText(), key))
        apply(user, shared, "wanxiang", "\$wanxiang", Kind.DICTIONARY, Action.DELETE, "yixue.dict.yaml")
        assertTrue(File(user, "dicts/yixue.dict.yaml").isFile)
        assertEquals("yixue.dict.yaml", RimeResourceImports.catalog("test", user, shared).manifest.assets.single().file)
        apply(user, shared, "", "", Kind.DICTIONARY, Action.DELETE_ASSET, "yixue.dict.yaml")
        assertFalse(File(user, "dicts/yixue.dict.yaml").exists())
        assertTrue(RimeResourceImports.catalog("test", user, shared).manifest.assets.isEmpty())
    }

    @Test fun sameNamedImportedExtraReusesItsExistingPackInsteadOfCreatingADuplicate() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "wanxiang", "\$wanxiang")
        val file = "yixue.dict.yaml"
        val original = "---\nname: yixue\n...\n旧\tjiù\t1\n"
        apply(user, shared, "wanxiang", "\$wanxiang", Kind.DICTIONARY, Action.IMPORT, file, original)
        val payload = temp.newFolder()
        val updated = original.replace("旧\tjiù", "新\txīn")
        put(payload, "dicts/$file", updated)
        val mount = requireNotNull(RimeResourceImports.prepareWanxiangExtras(user, shared, payload, listOf("yixue")))
        assertEquals(listOf("resource_imports/dictionary/yixue"), mount.references)
        WanxiangUpdateTransaction.install(user, payload, {
            compileFixture(user)
            RimeResourceImports.verifyWanxiangExtras(user, shared, mount)
        }, {}, generic = true)
        assertFalse(File(user, "dicts/$file").exists())
        assertEquals(updated, File(user, "resource_imports/dictionary/$file").readText())
        assertEquals(1, RimeResourceImports.catalog("test", user, shared).manifest.assets.size)
    }

    @Test fun failedNativeMountVerificationRollsBackBothDownloadAndPatch() {
        val user = temp.newFolder()
        val shared = temp.newFolder()
        schema(user, "wanxiang", "\$wanxiang")
        val payload = temp.newFolder()
        val before = "patch: {'menu/page_size': 7}\n"
        put(user, "wanxiang.custom.yaml", before)
        put(payload, "dicts/yixue.dict.yaml", "---\nname: yixue\n...\n字\tzì\t1\n")
        val mount = requireNotNull(RimeResourceImports.prepareWanxiangExtras(user, shared, payload, listOf("yixue")))
        assertTrue(runCatching {
            WanxiangUpdateTransaction.install(user, payload, {
                // Do not publish the requested pack in the native output.
                RimeResourceImports.verifyWanxiangExtras(user, shared, mount)
            }, {}, generic = true)
        }.isFailure)
        assertEquals(before, File(user, "wanxiang.custom.yaml").readText())
        assertFalse(File(user, "dicts/yixue.dict.yaml").exists())
        assertFalse(File(user, "resource_imports/manifest.json").exists())
    }

}
