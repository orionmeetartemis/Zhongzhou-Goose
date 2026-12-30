/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.rime

import android.app.Application
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.data.RimeAssistantFiles
import org.fcitx.fcitx5.android.data.PreparedRimeInstall
import org.fcitx.fcitx5.android.data.RimeInstallPolicy
import org.fcitx.fcitx5.android.data.RimeProfileUpdateInstaller
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSnapshot
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSyntaxHighlighter
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RimeAssistantWorkspaceTest {
    @get:Rule val temp = TemporaryFolder()
    private fun read(path: String, first: JsonElement = JsonPrimitive(1), last: JsonElement = JsonPrimitive(200)) =
        buildJsonArray { add(buildJsonObject {
            put("type", "read_file"); put("path", path); put("startLine", first); put("endLine", last)
        }) }
    private fun knowledge(path: String = "foxy/knowledge/rime-gears/references/full-reference.md", offset: Int = 0, limit: Int = 16384) =
        buildJsonObject { put("type", "read_knowledge"); put("path", path); put("offset", offset); put("limit", limit) }
    private fun write(path: String, hash: JsonElement, content: String) = buildJsonObject {
        put("type", "write_file"); put("path", path); put("expectedSha256", hash); put("content", content)
    }
    private fun response(vararg writes: JsonObject) = buildJsonObject {
        put("message", "提案"); put("operations", JsonArray(writes.toList()))
    }
    private fun hash(snapshot: AssistantSnapshot, path: String) = snapshot.context.getValue("files").jsonArray
        .map { it.jsonObject }.single { it.getValue("path").jsonPrimitive.content == path }.getValue("expectedSha256")

    private fun save(source: RimeAssistantFiles.Snapshot, changes: Map<String, String>): RimeAssistantFiles.UndoRecord {
        val staging = temp.newFolder()
        val id = RimeAssistantFiles.stage(staging, source, changes)
        val receipt = RimeAssistantFiles.expectSave(id)
        try {
            val job = File(staging, id.toString())
            val plan = RimeAssistantFiles.readPlan(job)
            val user = File(source.target.path)
            val payload = RimeAssistantFiles.validatedPayload(job, user, plan)
            RimeProfileUpdateInstaller.install(PreparedRimeInstall(
                user, payload, RimeInstallPolicy.CUSTOM_UPDATE,
                validateAfterRecovery = { RimeAssistantFiles.validatedPayload(job, user, plan) },
                onInstalled = RimeAssistantFiles.saveCompletion(id, source, plan),
            ), {}, {})
            return receipt.undoRecord()
        } finally {
            RimeAssistantFiles.forgetSave(id)
        }
    }

    private fun undo(record: RimeAssistantFiles.UndoRecord, restart: () -> Unit = {}) {
        val user = File(record.target.path)
        val payload = RimeAssistantFiles.stageUndo(File(temp.newFolder(), "payload"), record, user)
        RimeProfileUpdateInstaller.install(PreparedRimeInstall(
            user, payload, RimeInstallPolicy.CUSTOM_UPDATE,
            validateAfterRecovery = { RimeAssistantFiles.validateUndo(payload, record, user) },
            assistantUndo = record, onInstalled = record::completed,
        ), {}, restart)
    }

    @Test fun existingFileRequiresFullReadAndOnlyExplicitApplyInvokesTheSaver() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.custom.yaml").writeText("# keep\r\npatch: {menu/page_size: 6}\r\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var applied: Map<String, String>? = null
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, files -> applied = files; null })
        val snapshot = workspace.capture()
        val proposal = response(write("test.custom.yaml", hash(snapshot, "test.custom.yaml"), "# keep\r\npatch: {menu/page_size: 8}\r\n"))
        assertTrue(runCatching { workspace.propose(proposal, snapshot) }.isFailure)
        workspace.read(read("test.custom.yaml", JsonPrimitive(1), JsonPrimitive(1)), snapshot)
        assertTrue(runCatching { workspace.propose(proposal, snapshot) }.isFailure)
        val failedBatch = JsonArray(read("test.custom.yaml").toList() + read("../outside.yaml").toList())
        assertTrue(runCatching { workspace.read(failedBatch, snapshot) }.isFailure)
        assertTrue(runCatching { workspace.propose(proposal, snapshot) }.isFailure)
        workspace.read(read("test.custom.yaml"), snapshot)
        val preview = workspace.propose(proposal, snapshot)!!
        assertNull(applied)
        assertTrue(preview.diff.contains("-patch: {menu/page_size: 6}"))
        assertTrue(preview.diff.contains("+patch: {menu/page_size: 8}"))
        preview.apply()
        assertEquals(setOf("test.custom.yaml"), applied!!.keys)
        assertFalse(workspace.isCurrent(snapshot))
        // This test saver only records the confirmed payload; preview never touches live files.
        assertEquals("# keep\r\npatch: {menu/page_size: 6}\r\n", File(user, "test.custom.yaml").readText())
    }

    @Test fun productionMultiFileDiffKeepsEveryFileHeaderSeparateFromYamlChanges() = runBlocking {
        val user = temp.newFolder()
        File(user, "a.yaml").writeText("enabled: false\n")
        File(user, "b.yaml").writeText("limit: 5\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        workspace.read(JsonArray(read("a.yaml").toList() + read("b.yaml").toList()), snapshot)
        val proposal = workspace.propose(response(
            write("a.yaml", hash(snapshot, "a.yaml"), "enabled: true\n"),
            write("b.yaml", hash(snapshot, "b.yaml"), "limit: 9\n"),
        ), snapshot)!!
        val hunks = proposal.diff.lines().filter { it.startsWith("@@") }
        assertEquals(2, hunks.size)
        assertTrue(hunks.all { it.startsWith("@@ -") && " +" in it })
        val plan = AssistantSyntaxHighlighter.scan(proposal.diff, "yaml", diff = true)
        assertFalse(plan.budgetExceeded)
        assertEquals(listOf("--- a.yaml", "+++ a.yaml", "--- b.yaml", "+++ b.yaml"),
            plan.tokens.filter { it.kind == AssistantSyntaxHighlighter.Kind.FILE_HEADER }
                .map { proposal.diff.substring(it.start, it.end) })
        val changedLines = plan.tokens.filter { it.kind == AssistantSyntaxHighlighter.Kind.ADDED_LINE || it.kind == AssistantSyntaxHighlighter.Kind.REMOVED_LINE }
            .map { proposal.diff.substring(it.start, it.end) }
        assertTrue(changedLines.any { it.startsWith("-enabled: false") })
        assertTrue(changedLines.any { it.startsWith("+limit: 9") })
        assertFalse(changedLines.any { it.startsWith("--- ") || it.startsWith("+++ ") })
    }

    @Test fun emptyNewYamlStillShowsAnExplicitCreationHeader() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("empty.yaml", JsonNull, "")), snapshot)!!
        assertEquals("--- /dev/null\n+++ empty.yaml\n@@ -0,0 +0,0 @@\n", proposal.diff)
        assertFalse(File(user, "empty.yaml").exists())
    }

    @Test fun readsPreserveBomAndCrLfAndPreviewShowsNewlineOnlyChanges() = runBlocking {
        val user = temp.newFolder()
        val original = "\uFEFFone: 1\r\ntwo: 2\r\n"
        File(user, "test.yaml").writeText(original)
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        val partial = workspace.read(read("test.yaml", JsonPrimitive(1), JsonPrimitive(1)), snapshot).getValue("files").jsonArray.single().jsonObject
        assertEquals("\uFEFFone: 1\r\n", partial.getValue("content").jsonPrimitive.content)
        assertEquals("CRLF", partial.getValue("lineEnding").jsonPrimitive.content)
        val complete = workspace.read(read("test.yaml"), snapshot).getValue("files").jsonArray.single().jsonObject
        assertEquals(original, complete.getValue("content").jsonPrimitive.content)
        val preview = workspace.propose(response(write("test.yaml", hash(snapshot, "test.yaml"), original.replace("\r\n", "\n"))), snapshot)!!
        val endingChange = RuntimeEnvironment.getApplication().getString(
            org.fcitx.fcitx5.android.R.string.rime_assistant_line_endings, "CRLF", "LF"
        )
        assertTrue(preview.diff.contains(endingChange))
    }

    @Test fun profileDirectoryContentAndExplicitInvalidationAllRejectPendingProposals() = runBlocking {
        val user = temp.newFolder()
        val file = File(user, "test.yaml").apply { writeText("value: old\n") }
        val original = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var current = original
        var saves = 0
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), original, { current }, { _, _ -> saves++; null })
        val snapshot = workspace.capture()
        val response = response(write("new.yaml", JsonNull, "value: new\n"))
        val preview = workspace.propose(response, snapshot)!!
        current = original.copy(evo = true)
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { preview.apply() }.isFailure)
        current = original.copy(profile = "other")
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { preview.apply() }.isFailure)
        current = original.copy(path = temp.newFolder().canonicalPath)
        assertFalse(workspace.isCurrent(snapshot))
        current = original
        file.writeText("value: changed\n")
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { preview.apply() }.isFailure)
        file.writeText("value: old\n")
        workspace.invalidate()
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { preview.apply() }.isFailure)
        assertEquals(0, saves)
        assertFalse(File(user, "new.yaml").exists())
    }

    @Test fun sameFamilyEngineSwitchRejectsReadsApplyUndoAndPersistedTargetReuse() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var engine = "RimeEngineSelection(kind=IMPORTED, id=first)"
        var saves = 0
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { _, _ -> saves++; null }, engineIdentity = engine, currentEngineIdentity = { engine })
        val snapshot = workspace.capture()
        assertEquals("rime", snapshot.context.getValue("engineFamily").jsonPrimitive.content)
        assertEquals(engine, snapshot.context.getValue("engineIdentity").jsonPrimitive.content)
        val proposal = workspace.propose(response(write("new.yaml", JsonNull, "value: new\n")), snapshot)!!
        engine = "RimeEngineSelection(kind=IMPORTED, id=second)"
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { workspace.read(read("new.yaml"), snapshot) }.isFailure)
        assertFalse(proposal.canReapply!!())
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        val replacement = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { _, _ -> fail("No apply"); null }, engineIdentity = engine, currentEngineIdentity = { engine })
        assertNotEquals(snapshot.target, replacement.capture().target)
        engine = "RimeEngineSelection(kind=IMPORTED, id=first)"
        // Once a mismatch is observed, switching back cannot revive the in-memory capability.
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(0, saves)
        assertFalse(File(user, "new.yaml").exists())
    }

    @Test fun failedEngineIdentityReadInvalidatesTheOldProposalPermanently() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var available = true
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { _, _ -> fail("No apply"); null }, engineIdentity = "same-engine",
            currentEngineIdentity = { check(available); "same-engine" })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("new.yaml", JsonNull, "value: new\n")), snapshot)!!
        available = false
        assertFalse(workspace.isCurrent(snapshot))
        available = true
        assertFalse(workspace.isCurrent(snapshot))
        assertFalse(proposal.canReapply!!())
        assertTrue(runCatching { proposal.apply() }.isFailure)
    }

    @Test fun engineSwitchDiscardsAnActualUndoRecord() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var engine = "first"
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes) }, { fail("No undo on another engine") },
            engineIdentity = engine, currentEngineIdentity = { engine })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: saved\n")), snapshot)!!
        proposal.apply()
        assertTrue(workspace.canUndo())
        engine = "second"
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        assertFalse(workspace.canUndo())
        assertEquals("value: saved\n", File(user, "created.yaml").readText())
    }

    @Test fun committedSaveKeepsItsReceiptWithoutAFalliblePostCommitIdentityRead() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var identityAvailable = true
        var identityReads = 0
        var undos = 0
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes).also { identityAvailable = false } },
            { record -> undos++; undo(record) }, engineIdentity = "original",
            currentEngineIdentity = { identityReads++; check(identityAvailable); "original" })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: saved\n")), snapshot)!!
        val result = proposal.apply()
        assertEquals(RuntimeEnvironment.getApplication().getString(
            org.fcitx.fcitx5.android.R.string.rime_assistant_saved, 1), result)
        assertEquals("value: saved\n", File(user, "created.yaml").readText())
        assertTrue(workspace.canUndo())
        val readsAfterCommit = identityReads
        // A completed save is consumed as success; the retained receipt is not permission to
        // write after identity becomes unavailable. The next operation must still fail closed.
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        assertTrue(identityReads > readsAfterCommit)
        assertEquals(0, undos)
        assertFalse(workspace.canUndo())
        identityAvailable = true
        assertFalse(proposal.canReapply!!())
        assertEquals("value: saved\n", File(user, "created.yaml").readText())
    }

    @Test fun committedUndoDoesNotBecomeAFailureIfTheTargetChangesDuringItsCallback() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var engine = "original"
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes) },
            { record -> undo(record); engine = "replacement" },
            engineIdentity = engine, currentEngineIdentity = { engine })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: saved\n")), snapshot)!!
        proposal.apply()
        assertTrue(workspace.canUndo())
        assertEquals(RuntimeEnvironment.getApplication().getString(
            org.fcitx.fcitx5.android.R.string.rime_assistant_undone), workspace.undoLastSave())
        assertFalse(File(user, "created.yaml").exists())
        assertFalse(workspace.canUndo())
        assertFalse(proposal.canReapply!!())
    }

    @Test fun invalidationDuringACommittedSaveDoesNotReportAnUncommittedFailure() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        lateinit var workspace: RimeAssistantWorkspace
        workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes).also { workspace.invalidate() } })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: saved\n")), snapshot)!!
        assertEquals(RuntimeEnvironment.getApplication().getString(
            org.fcitx.fcitx5.android.R.string.rime_assistant_saved, 1), proposal.apply())
        assertEquals("value: saved\n", File(user, "created.yaml").readText())
        assertFalse(workspace.canUndo())
        assertFalse(proposal.canReapply!!())
    }

    @Test fun sameFamilyDirectorySwitchRejectsAnUnchangedFileInventory() = runBlocking {
        val user = temp.newFolder()
        val other = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var current = target
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { current },
            { _, _ -> fail("No apply"); null }, engineIdentity = "same-engine")
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("new.yaml", JsonNull, "value: new\n")), snapshot)!!
        current = target.copy(path = other.canonicalPath)
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { proposal.apply() }.isFailure)
        current = target
        assertFalse(proposal.canReapply!!())
        assertFalse(File(user, "new.yaml").exists())
        assertFalse(File(other, "new.yaml").exists())
    }

    @Test fun readLineNumbersMustBeActualIntegersAndPathsCannotEscape() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.yaml").writeText("one: 1\ntwo: 2\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        listOf(JsonPrimitive("1"), JsonPrimitive(1.5), JsonPrimitive(true), JsonNull, JsonPrimitive(0), JsonPrimitive(-1), JsonPrimitive(2147483648L))
            .forEach { number -> assertTrue(runCatching { workspace.read(read("test.yaml", number), snapshot) }.isFailure) }
        assertTrue(runCatching { workspace.read(read("../test.yaml"), snapshot) }.isFailure)
        assertTrue(runCatching { workspace.read(read("test.yaml", JsonPrimitive(1), JsonPrimitive(1001)), snapshot) }.isFailure)
        val read = workspace.read(read("test.yaml"), snapshot).getValue("files").jsonArray.single().jsonObject
        assertFalse(read.getValue("truncated").jsonPrimitive.boolean)
        assertEquals("one: 1\ntwo: 2\n", read.getValue("content").jsonPrimitive.content)
    }

    @Test fun successfulSaveUndoAndExplicitReapplyUseTheImmutableOriginalBase() = runBlocking {
        val user = temp.newFolder()
        val original = "\uFEFFvalue: old\r\n".toByteArray(Charsets.UTF_8)
        File(user, "test.yaml").writeBytes(original)
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes) }, { undo(it) })
        val snapshot = workspace.capture()
        workspace.read(read("test.yaml"), snapshot)
        val proposal = workspace.propose(response(
            write("test.yaml", hash(snapshot, "test.yaml"), "value: saved\n"),
            write("created.yaml", JsonNull, "value: created\n"),
        ), snapshot)!!
        proposal.apply()
        assertTrue(workspace.canUndo())
        assertFalse(workspace.isCurrent(snapshot))
        assertFalse(proposal.canReapply!!())
        workspace.undoLastSave()
        assertArrayEquals(original, File(user, "test.yaml").readBytes())
        assertFalse(File(user, "created.yaml").exists())
        assertFalse(workspace.canUndo())
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        assertTrue(proposal.canReapply!!())
        proposal.apply()
        assertEquals("value: saved\n", File(user, "test.yaml").readText())
        assertTrue(File(user, "created.yaml").exists())
        assertTrue(workspace.canUndo())
        assertFalse(proposal.canReapply!!())
    }

    @Test fun undoFailureKeepsTheSavedStateAndReceiptUntilASuccessfulRetry() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.yaml").writeText("value: old\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var failDeploy = true
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes) }, { record ->
                var starts = 0
                undo(record) { if (failDeploy && ++starts == 1) error("undo deploy failed") }
            })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: created\n")), snapshot)!!
        proposal.apply()
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        assertTrue(workspace.canUndo())
        assertEquals("value: created\n", File(user, "created.yaml").readText())
        assertFalse(proposal.canReapply!!())
        failDeploy = false
        workspace.undoLastSave()
        assertTrue(proposal.canReapply!!())
    }

    @Test fun reapplyRejectsChangedInventoryDirectoryConflictsAndAnOlderConversation() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.yaml").writeText("value: old\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target },
            { source, changes -> save(source, changes) }, { undo(it) })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: created\n")), snapshot)!!
        proposal.apply()
        workspace.undoLastSave()
        val conflict = File(user, "created.yaml").apply { mkdir() }
        assertFalse(proposal.canReapply!!())
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertTrue(conflict.delete())
        val external = File(user, "external.yaml").apply { writeText("value: external\n") }
        assertFalse(proposal.canReapply!!())
        assertTrue(external.delete())
        assertTrue(proposal.canReapply!!())
        workspace.capture()
        assertFalse(proposal.canReapply!!())
        assertTrue(runCatching { proposal.apply() }.isFailure)
    }

    @Test fun undoRejectsExternalChangesAndTargetSwitchInvalidatesThePageRecord() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.yaml").writeText("value: old\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var current = target
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { current },
            { source, changes -> save(source, changes) }, { undo(it) })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(write("created.yaml", JsonNull, "value: created\n")), snapshot)!!
        proposal.apply()
        File(user, "test.yaml").writeText("value: external\n")
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        assertEquals("value: external\n", File(user, "test.yaml").readText())
        assertTrue(File(user, "created.yaml").exists())
        current = target.copy(profile = "other")
        assertTrue(runCatching { workspace.undoLastSave() }.isFailure)
        assertFalse(workspace.canUndo())
        current = target
        assertFalse(proposal.canReapply!!())
        workspace.invalidate()
        assertFalse(workspace.canUndo())
    }

    @Test fun knowledgeNeverGrantsUserFileCoverageAndFailedMixedBatchesGrantNothing() = runBlocking {
        val user = temp.newFolder()
        File(user, "default.yaml").writeText("menu: {page_size: 5}\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        var saves = 0
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> saves++; null })
        val snapshot = workspace.capture()
        val change = response(write("default.yaml", hash(snapshot, "default.yaml"), "menu: {page_size: 8}\n"))
        val reference = knowledge("foxy/schema-test/fixtures/default.yaml")
        workspace.read(JsonArray(listOf(reference)), snapshot)
        assertTrue(runCatching { workspace.propose(change, snapshot) }.isFailure)
        assertTrue(runCatching { workspace.read(JsonArray(read("default.yaml").toList() + knowledge("foxy/unknown.md")), snapshot) }.isFailure)
        assertTrue(runCatching { workspace.propose(change, snapshot) }.isFailure)
        val result = workspace.read(JsonArray(read("default.yaml").toList() + reference), snapshot)
        assertEquals("default.yaml", result.getValue("files").jsonArray.single().jsonObject.getValue("path").jsonPrimitive.content)
        assertEquals("foxy/schema-test/fixtures/default.yaml", result.getValue("knowledge").jsonArray.single().jsonObject.getValue("path").jsonPrimitive.content)
        assertNotNull(workspace.propose(change, snapshot))
        assertEquals(0, saves)
        assertEquals("menu: {page_size: 5}\n", File(user, "default.yaml").readText())
    }

    @Test fun mixedReadsShareTheCharacterBudgetAndPreserveTheEightFileFourKnowledgeLimits() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.yaml").writeText("text: " + "中".repeat(1000) + "\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        val limits = snapshot.context.getValue("limits").jsonObject
        assertEquals(8, limits.getValue("readRequests").jsonPrimitive.int)
        assertEquals(4, limits.getValue("knowledgeRequests").jsonPrimitive.int)
        assertEquals(65536, limits.getValue("readCharacters").jsonPrimitive.int)
        assertEquals(1000, limits.getValue("readLines").jsonPrimitive.int)
        val pages = List(4) { knowledge() }
        val allKnowledge = workspace.read(JsonArray(pages), snapshot)
        assertEquals(4, allKnowledge.getValue("knowledge").jsonArray.size)
        assertTrue(runCatching { workspace.read(JsonArray(pages + read("test.yaml").toList()), snapshot) }.isFailure)
        assertTrue(runCatching { workspace.read(JsonArray(List(5) { knowledge(limit = 1) }), snapshot) }.isFailure)
        val fileRead = read("test.yaml").single()
        assertEquals(8, workspace.read(JsonArray(List(8) { fileRead }), snapshot).getValue("files").jsonArray.size)
        assertTrue(runCatching { workspace.read(JsonArray(List(9) { fileRead }), snapshot) }.isFailure)
        val mixed = workspace.read(JsonArray(pages.take(3) + fileRead), snapshot)
        val budget = limits.getValue("readResultBytes").jsonPrimitive.int
        assertTrue(mixed.toString().toByteArray(Charsets.UTF_8).size <= budget)
        assertTrue(workspace.isCurrent(snapshot))
    }

    @Test fun escapedMultibyteYamlKeepsItsExactContentAndFitsTheSerializedByteBudget() = runBlocking {
        val user = temp.newFolder()
        val original = "value: \"" + "\\\"中𠮷".repeat(8000) + "\"\r\n"
        File(user, "test.yaml").writeText(original)
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        val result = workspace.read(read("test.yaml"), snapshot)
        assertEquals(original, result.getValue("files").jsonArray.single().jsonObject.getValue("content").jsonPrimitive.content)
        assertTrue(result.toString().toByteArray(Charsets.UTF_8).size <= snapshot.context.getValue("limits").jsonObject.getValue("readResultBytes").jsonPrimitive.int)
        assertNotNull(workspace.propose(response(write("test.yaml", hash(snapshot, "test.yaml"), original + "# preserve formatting\n")), snapshot))
    }

    @Test fun systemKeepsTheFullReferenceIndexResidentWithoutEmbeddingReferenceBodies() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val system = workspace.systemPrompt()
        assertTrue(system.contains("foxy/knowledge/rime-lua/assets/librime.lua"))
        assertTrue(system.contains("foxy/knowledge/rime-spelling-algebra/references/full-reference.md"))
        assertTrue(system.contains("foxy/skills/schema-tester-config/SKILL.md"))
        assertTrue(system.contains("read_knowledge"))
        assertFalse(system.contains("function LevelDb(db_name) end"))
    }

    @Test fun evoSkillHasItsOwnHistoryNamespaceAndReadsRootSkillKnowledge() = runBlocking {
        val user = temp.newFolder()
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath, evo = true)
        val workspace = RimeAssistantWorkspace(
            RuntimeEnvironment.getApplication(),
            target,
            { target },
            { _, _ -> fail("No apply"); null },
            skillRoot = RimeAssistantKnowledge.EVO_ROOT,
        )
        assertEquals("rime-evo", workspace.kind)
        assertEquals("yaml", workspace.diffLanguage)
        val system = workspace.systemPrompt()
        assertTrue(system.contains("librime-evo"))
        assertTrue(system.contains("references/configuration.md"))
        val snapshot = workspace.capture()
        val page = workspace.read(JsonArray(listOf(knowledge("SKILL.md"))), snapshot)
            .getValue("knowledge").jsonArray.single().jsonObject
        assertEquals("SKILL.md", page.getValue("path").jsonPrimitive.content)
        assertTrue(page.getValue("content").jsonPrimitive.content.contains("# librime-evo"))
    }

    @Test fun exactHashesNewFileAbsenceOperationKeysAndBatchUniquenessAreEnforced() = runBlocking {
        val user = temp.newFolder()
        File(user, "test.yaml").writeText("value: old\n")
        val target = RimeAssistantFiles.Target("rime", user.canonicalPath)
        val workspace = RimeAssistantWorkspace(RuntimeEnvironment.getApplication(), target, { target }, { _, _ -> fail("No apply"); null })
        val snapshot = workspace.capture()
        workspace.read(read("test.yaml"), snapshot)
        listOf(
            response(write("test.yaml", JsonNull, "value: new\n")),
            response(write("test.yaml", JsonPrimitive("0".repeat(64)), "value: new\n")),
            response(write("new.yaml", hash(snapshot, "test.yaml"), "value: new\n")),
            response(write("new.yaml", JsonNull, "value: one\n"), write("new.yaml", JsonNull, "value: two\n")),
            response(JsonObject(write("new.yaml", JsonNull, "value: new\n") + ("execute" to JsonPrimitive("anything")))),
            response(JsonObject(write("new.yaml", JsonNull, "value: new\n") + ("type" to JsonPrimitive("delete_file")))),
        ).forEach { response -> assertTrue(runCatching { workspace.propose(response, snapshot) }.isFailure) }
        val pending = workspace.propose(response(write("new.yaml", JsonNull, "value: new\n")), snapshot)
        assertNotNull(pending)
        File(user, "new.yaml").writeText("value: externally-created\n")
        assertTrue(runCatching { pending!!.apply() }.isFailure)
        assertEquals("value: externally-created\n", File(user, "new.yaml").readText())
    }
}
