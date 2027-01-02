/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.view.View
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.input.voice.js.JsPluginApp
import org.fcitx.fcitx5.android.input.voice.js.JsVoiceProviders
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyPosition
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [30], application = Application::class)
class LayoutAssistantWorkspaceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val mixedGridExample = "05-mixed-grid.json"

    /** Keep real Main/IO dispatching while the test thread pumps UI continuations. */
    private fun runWorkspaceTest(block: suspend CoroutineScope.() -> Unit) {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val done = CountDownLatch(1)
        val result = scope.async(block = block)
        result.invokeOnCompletion { done.countDown() }
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        try {
            while (done.count != 0L) {
                main.idle()
                if (done.await(1, TimeUnit.MILLISECONDS)) break
                assertTrue("Workspace coroutine did not complete", System.nanoTime() < deadline)
            }
            // Completion is already signalled: await only propagates the original failure.
            runBlocking { result.await() }
        } finally {
            scope.cancel()
            main.idle()
        }
    }
    private fun initial(): LayoutAssistantState {
        val key = mapOf<String, Any?>("type" to "MacroKey", "label" to "same label",
            "tap" to mapOf("macro" to listOf(mapOf("type" to "text", "text" to "old action"))))
        return LayoutAssistantState("profile", "rime", LayoutEditTarget("rime", null, false),
            EditorKeyPosition(0, 0), "portrait", false,
            LayoutDocument(mapOf("rime" to listOf(listOf(key))), emptyMap(), emptyMap(), emptyMap(), emptyMap()))
    }
    private fun newWorkspace(
        context: Context,
        finishEditing: () -> Boolean,
        currentState: () -> LayoutAssistantState?,
        renderPreview: (LayoutAssistantState, LayoutDocument) -> View,
        applyDocument: (LayoutAssistantState, LayoutDocument) -> Unit,
        currentJsApps: () -> LayoutAssistantJsAppCatalog = { LayoutAssistantJsAppCatalog(emptyList()) { true } },
    ) = LayoutAssistantWorkspace(context, finishEditing, currentState, renderPreview, applyDocument, currentJsApps)

    private fun appSpec() = JsVoiceProviders.Spec("js:formatter", "Text tools", "1", emptySet(), 16000,
        JsVoiceProviders.Source.Asset("formatter.js"), true, "formatter.js", hasVoice = false,
        apps = listOf(JsPluginApp("format", "Format text", emptySet())))
    private fun appResponse() = Json.parseToJsonElement("""{"message":"open App","operations":[{"type":"update_key","row":0,"column":0,"set":{"tap":{"macro":[{"type":"app","id":"js_app:js:formatter/format"}]}}}]}""").jsonObject

    private fun response() = Json.parseToJsonElement("""{"message":"update action","operations":[{"type":"update_key","row":0,"column":0,"set":{"tap":{"macro":[{"type":"text","text":"new action"}]}}}]}""").jsonObject

    @Test fun previewKeepsLiveDraftUntouchedAndExplicitApplyCreatesOneUndoStep() = runWorkspaceTest {
        val manager = LayoutDataManager(ContextWrapper(null))
        val baseline = initial()
        baseline.document.restore(manager)
        val history = LayoutEditHistory().apply { reset(baseline.document, baseline.target) }
        var current = baseline
        var renders = 0
        var applies = 0
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> renders++; View(context) }, { source, document ->
            applies++
            document.restore(manager)
            current = source.copy(document = LayoutDocument.capture(manager))
            history.record(current.document, current.target)
        })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(), snapshot)!!
        assertEquals(1, renders)
        assertEquals(0, applies)
        assertEquals(baseline.document, LayoutDocument.capture(manager))
        assertFalse(history.canUndo)
        assertEquals(context.getString(R.string.layout_assistant_proposal), proposal.summary)
        assertTrue(proposal.diff.startsWith("--- before.json\n+++ after.json\n@@ "))
        assertTrue(proposal.diff.lines().any { it.startsWith('-') && it.contains("old action") })
        assertTrue(proposal.diff.lines().any { it.startsWith('+') && it.contains("new action") })
        proposal.apply()
        assertEquals(1, applies)
        assertTrue(history.canUndo)
        assertEquals(baseline.document, history.undo()!!.document)
        assertFalse(history.canUndo)
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(1, applies)
    }

    private fun changedJsonLines(diff: String) = diff.lines().filter {
        (it.startsWith('-') && !it.startsWith("--- ")) || (it.startsWith('+') && !it.startsWith("+++ "))
    }

    @Test fun sparseReviewOnlyIncludesChangedJsonFieldsAndNearbyContext() = runWorkspaceTest {
        val initial = initial()
        val rows = (0 until 24).map { row ->
            listOf(initial.document.entries["rime"]!![0][0] + ("label" to "key-" + row))
        }
        val baseline = initial.copy(document = initial.document.copy(entries = mapOf("rime" to rows)))
        var preview: LayoutDocument? = null
        val nativeView = View(context)
        val workspace = newWorkspace(context, { true }, { baseline }, { source, document ->
            assertEquals(baseline, source)
            preview = document
            nativeView
        }, { _, _ -> fail("Review must not apply") })
        val snapshot = workspace.capture()
        val patch = Json.parseToJsonElement("""{"message":"two distant edits","operations":[{"type":"update_key","row":1,"column":0,"set":{"label":"changed-1"}},{"type":"update_key","row":21,"column":0,"set":{"label":"changed-21"}}]}""").jsonObject
        val proposal = workspace.propose(patch, snapshot)!!
        assertSame(nativeView, proposal.preview)
        assertEquals(context.getString(R.string.layout_assistant_proposal), proposal.summary)
        assertEquals(2, proposal.diff.lines().count { it.startsWith("@@ ") })
        val changes = changedJsonLines(proposal.diff)
        assertEquals(4, changes.size)
        assertTrue(changes.all { it.contains("\"label\":") })
        assertFalse(proposal.diff.contains("key-10"))
        assertEquals("key-1", baseline.document.entries["rime"]!![1][0]["label"])
        assertEquals("changed-1", preview!!.entries["rime"]!![1][0]["label"])
        assertTrue(workspace.isCurrent(snapshot))
    }

    @Test fun splitHeightReviewComparesTheSavedOwnerAndKeepsUnrelatedMetadataOut() = runWorkspaceTest {
        val initial = initial()
        val owner = "rime:__layer__:number"
        val entry = owner + ":__variant__:split"
        val baseline = initial.copy(
            entryKey = entry,
            target = LayoutEditTarget("rime", "number", true),
            document = initial.document.copy(
                entries = mapOf(entry to initial.document.entries["rime"]!!),
                heights = mapOf(owner to 32, "rime" to 61),
                landscapeHeights = mapOf(owner to 45, entry to 99, "unrelated" to 88),
            ),
        )
        var preview: LayoutDocument? = null
        val workspace = newWorkspace(context, { true }, { baseline }, { _, document -> preview = document; View(context) }, { _, _ -> fail("Review must not apply") })
        val patch = Json.parseToJsonElement("""{"message":"height only","operations":[{"type":"set_height","orientation":"landscape","value":35}]}""").jsonObject
        val proposal = workspace.propose(patch, workspace.capture())!!
        val changes = changedJsonLines(proposal.diff)
        assertEquals(2, changes.size)
        assertTrue(changes[0].startsWith('-') && changes[0].contains("\"landscapeHeight\": 45"))
        assertTrue(changes[1].startsWith('+') && changes[1].contains("\"landscapeHeight\": 35"))
        assertTrue(proposal.diff.contains("\"entryKey\": " + JsonPrimitive(entry)))
        assertTrue(proposal.diff.contains("\"heightOwner\": " + JsonPrimitive(owner)))
        assertFalse(proposal.diff.contains("unrelated"))
        assertFalse(proposal.diff.contains("99"))
        assertEquals(35, preview!!.landscapeHeights[owner])
        assertEquals(99, preview!!.landscapeHeights[entry])
        assertEquals(45, baseline.document.landscapeHeights[owner])
    }

    @Test fun escapedLabelsStayOnOneJsonDiffLineAndCannotCreateFakeHunks() = runWorkspaceTest {
        val baseline = initial()
        val label = "quote \" slash \\ newline\n@@ -1,1 +1,1 @@\n中😀"
        val patch = buildJsonObject {
            put("message", "escaped label")
            put("operations", buildJsonArray { add(buildJsonObject {
                put("type", "update_key"); put("row", 0); put("column", 0)
                put("set", buildJsonObject { put("label", label) })
            }) })
        }
        val workspace = newWorkspace(context, { true }, { baseline }, { _, _ -> View(context) }, { _, _ -> fail("Review must not apply") })
        val proposal = workspace.propose(patch, workspace.capture())!!
        val changes = changedJsonLines(proposal.diff)
        assertEquals(2, changes.size)
        assertTrue(changes[1].startsWith('+'))
        assertTrue(changes[1].contains("\"label\": " + JsonPrimitive(label)))
        assertEquals(1, proposal.diff.lines().count { it.startsWith("@@ ") })
    }

    @Test fun targetAndDocumentChangesRejectOldProposalsEvenIfTheSourceLaterReturns() = runWorkspaceTest {
        val baseline = initial()
        var current = baseline
        var applied = 0
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) }, { _, _ -> applied++ })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(), snapshot)!!
        current = current.copy(orientation = "landscape")
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(workspace.invalidateIfChanged())
        current = baseline
        assertFalse(workspace.isCurrent(snapshot))
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(0, applied)
        val fresh = workspace.capture()
        current = baseline.copy(document = baseline.document.copy(heights = mapOf("other" to 25)))
        assertFalse(workspace.isCurrent(fresh))
        assertTrue(runCatching { workspace.propose(response(), fresh) }.isFailure)
    }

    @Test fun exactUndoAllowsTheSameDetachedCandidateAgainAndRejectsConsecutiveApply() = runWorkspaceTest {
        val baseline = initial()
        var current = baseline
        var applies = 0
        var renders = 0
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> renders++; View(context) }, { source, document ->
            applies++
            current = source.copy(document = document)
        })
        val snapshot = workspace.capture()
        val proposal = workspace.propose(response(), snapshot)!!
        val preview = proposal.preview
        assertTrue(proposal.canReapply!!.invoke())
        proposal.apply()
        assertFalse(proposal.canReapply!!.invoke())
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(1, applies)
        assertTrue(workspace.invalidateIfChanged())
        assertTrue(workspace.hasCurrentTarget())
        val changed = current.document
        current = baseline // An actual draft undo restores the entire immutable source.
        assertTrue(proposal.canReapply!!.invoke())
        proposal.apply()
        assertEquals(2, applies)
        assertEquals(changed, current.document)
        assertSame(preview, proposal.preview)
        assertEquals(1, renders)
        assertFalse(proposal.canReapply!!.invoke())
    }

    @Test fun historyMayRestoreTheSelectionClearedByThisApplyOnlyAtTheCompleteSource() = runWorkspaceTest {
        val baseline = initial()
        var current = baseline
        var applied = 0
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) }, { source, document ->
            applied++
            current = source.copy(document = document, selectedKey = null)
        })
        val proposal = workspace.propose(response(), workspace.capture())!!
        assertNull(workspace.sourceForHistoryRestore())
        proposal.apply()
        assertTrue(workspace.invalidateIfChanged())
        assertTrue(workspace.hasCurrentTarget())
        assertNull(workspace.sourceForHistoryRestore())
        assertFalse(proposal.canReapply!!.invoke())
        current = baseline.copy(selectedKey = null, document = baseline.document.copy(heights = mapOf("other" to 25)))
        assertNull(workspace.sourceForHistoryRestore())
        current = baseline.copy(selectedKey = null)
        assertFalse(proposal.canReapply!!.invoke())
        val restored = workspace.sourceForHistoryRestore()!!
        assertEquals(baseline, restored)
        current = current.copy(selectedKey = restored.selectedKey)
        assertFalse(workspace.invalidateIfChanged(restoredHistory = true))
        assertTrue(proposal.canReapply!!.invoke())
        proposal.apply()
        assertEquals(2, applied)
    }

    @Test fun anExternalTargetOrSelectionChangeAfterApplyCannotBeAcknowledgedAsHistoryRestore() = runWorkspaceTest {
        val baseline = initial()
        val others = listOf(
            baseline.copy(selectedKey = EditorKeyPosition(1, 0)),
            baseline.copy(profile = "another-profile", selectedKey = null),
            baseline.copy(orientation = "landscape", selectedKey = null),
            baseline.copy(target = baseline.target.copy(split = true), selectedKey = null),
        )
        others.forEach { other ->
            var current = baseline
            var applied = 0
            val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) }, { source, document ->
                applied++
                current = source.copy(document = document, selectedKey = null)
            })
            val proposal = workspace.propose(response(), workspace.capture())!!
            proposal.apply()
            current = other
            assertNull(workspace.sourceForHistoryRestore())
            assertTrue(workspace.invalidateIfChanged())
            assertFalse(workspace.hasCurrentTarget())
            current = baseline
            assertNull(workspace.sourceForHistoryRestore())
            assertFalse(proposal.canReapply!!.invoke())
            assertTrue(runCatching { proposal.apply() }.isFailure)
            assertEquals(1, applied)
        }
    }

    @Test fun anotherDraftEditRejectsTheReviewedCandidateUntilTheEntireSourceReturns() = runWorkspaceTest {
        val baseline = initial()
        var current = baseline
        var applied = 0
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) }, { _, _ -> applied++ })
        val proposal = workspace.propose(response(), workspace.capture())!!
        current = baseline.copy(document = baseline.document.copy(heights = mapOf("other" to 25)))
        assertTrue(workspace.invalidateIfChanged())
        assertTrue(workspace.hasCurrentTarget())
        assertFalse(proposal.canReapply!!.invoke())
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(0, applied)
        current = baseline
        assertTrue(proposal.canReapply!!.invoke())
        // A subsequent request permanently supersedes this reviewed proposal even for identical bytes.
        workspace.capture()
        assertFalse(proposal.canReapply!!.invoke())
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(0, applied)
    }

    @Test fun switchingAnyTargetContextPermanentlyRevokesTheLastCandidate() = runWorkspaceTest {
        val baseline = initial()
        val changes = listOf(
            baseline.copy(profile = "another-profile"),
            baseline.copy(entryKey = "another-entry"),
            baseline.copy(target = baseline.target.copy(split = true)),
            baseline.copy(selectedKey = null),
            baseline.copy(orientation = "landscape"),
            baseline.copy(composing = true),
            baseline.copy(textEditing = true),
        )
        changes.forEach { other ->
            var current = baseline
            var applied = 0
            val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) }, { _, _ -> applied++ })
            val proposal = workspace.propose(response(), workspace.capture())!!
            current = other
            assertTrue(workspace.invalidateIfChanged())
            assertFalse(workspace.hasCurrentTarget())
            current = baseline
            assertFalse(proposal.canReapply!!.invoke())
            assertTrue(runCatching { proposal.apply() }.isFailure)
            assertEquals(0, applied)
        }
    }

    @Test fun restoringDoesNotFlushAnInspectorAndOnlyItsEphemeralSelectionIsExcludedFromTheRecoveryFingerprint() = runWorkspaceTest {
        val baseline = initial()
        var current = baseline
        var flushes = 0
        val workspace = newWorkspace(context, { flushes++; false }, { current },
            { _, _ -> View(context) }, { _, _ -> fail("Restore must not apply") })
        val selected = workspace.captureForRestore()
        assertEquals(0, flushes)
        current = baseline.copy(selectedKey = null)
        assertFalse(workspace.isCurrent(selected))
        val reopened = workspace.captureForRestore()
        assertEquals(0, flushes)
        assertNotEquals(selected.fingerprint, reopened.fingerprint)
        assertEquals(selected.recoveryFingerprint, reopened.recoveryFingerprint)
        for (changed in listOf(
            current.copy(profile = "different-profile"),
            current.copy(entryKey = "different-entry"),
            current.copy(orientation = "landscape"),
            current.copy(composing = true),
            current.copy(textEditing = true),
            current.copy(document = current.document.copy(heights = mapOf("rime" to 42))),
        )) {
            current = changed
            assertNotEquals(reopened.recoveryFingerprint, workspace.captureForRestore().recoveryFingerprint)
        }
        current = baseline
        assertTrue(runCatching { workspace.capture() }.isFailure)
        assertEquals(1, flushes)
    }

    @Test fun restoreTracksOtherOwnersT9EvenWhenDisabledWithoutSharingItInTheRequest() = runWorkspaceTest {
        val initial = initial()
        val owner = "rime:schema"
        val split = "$owner:__variant__:split"
        val document = initial.document.copy(entries = initial.document.entries +
            (split to initial.document.entries.getValue("rime")))
        val bar = AuxBarConfig(AuxBarPosition.Left, 15f, pinLastKey = false,
            t9 = AuxBarT9Config(symbols = listOf("+")))
        val bars = mapOf("rime" to bar, owner to bar)
        var current = initial.copy(document = document.copy(auxConfigs = bars))
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) },
            { _, _ -> fail("Restore must not apply") })
        val snapshot = workspace.capture()
        val changed = bar.copy(t9 = AuxBarT9Config(symbols = listOf("×")))
        for (target in listOf(owner, "rime")) {
            current = initial.copy(document = document.copy(auxConfigs = mapOf("rime" to bar, owner to bar) + (target to changed)))
            val reopened = workspace.captureForRestore()
            assertNotEquals(snapshot.fingerprint, reopened.fingerprint)
            assertNotEquals(snapshot.recoveryFingerprint, reopened.recoveryFingerprint)
            assertEquals(snapshot.context, reopened.context)
        }
    }

    @Test fun localFingerprintPreservesT9ListsColorsAndNestedMacrosButNotMapOrder() {
        val initial = initial()
        fun key(vararg steps: String) = mapOf("type" to "MacroKey", "tap" to mapOf(
            "macro" to steps.map { mapOf("type" to "text", "text" to it) }))
        val t9 = AuxBarT9Config(symbols = listOf("+", "×", "+"), keys = listOf(key("a", "b"), key("c")))
        val bar = AuxBarConfig(AuxBarPosition.Left, 15f, pinLastKey = true, t9 = t9)
        fun fingerprint(config: AuxBarConfig?) = initial.copy(document = initial.document.copy(
            auxConfigs = mapOf("rime" to config))).fingerprint()
        val baseline = fingerprint(bar)
        for (changed in listOf(
            t9.copy(symbols = listOf("+", "+", "×")), t9.copy(symbols = listOf("+", "×")),
            t9.copy(backgroundColor = 0), t9.copy(backgroundColorRef = "bg"),
            t9.copy(textColor = 0), t9.copy(textColorRef = "text"),
            t9.copy(shadowColor = 0), t9.copy(shadowColorRef = "shadow"),
            t9.copy(keys = t9.keys.reversed()), t9.copy(keys = listOf(key("b", "a"), key("c"))),
            t9.copy(keys = listOf(key("a", "B"), key("c"))),
        )) {
            assertNotEquals(changed.toString(), baseline, fingerprint(bar.copy(t9 = changed)))
        }
        val reordered = t9.keys.map { it.entries.reversed().associate { (k, v) -> k to v } }
        assertEquals(baseline, fingerprint(bar.copy(t9 = t9.copy(keys = reordered))))
        assertNotEquals(baseline, fingerprint(bar.copy(filterMode = CandidateFilterMode.STROKE)))
        assertNotEquals(fingerprint(bar.copy(t9 = null)), fingerprint(bar.copy(t9 = AuxBarT9Config())))
        assertNotEquals(initial.fingerprint(), fingerprint(null)) // Absent inherits; explicit null disables.
    }

    @Test fun invalidOrUnavailableInlineDraftCannotBeCapturedAndBadProposalNeverRenders() = runWorkspaceTest {
        var allow = false
        var renders = 0
        val workspace = newWorkspace(context, { allow }, { initial() }, { _, _ -> renders++; View(context) }, { _, _ -> fail("No apply expected") })
        assertTrue(runCatching { workspace.capture() }.isFailure)
        allow = true
        val snapshot = workspace.capture()
        val invalid = Json.parseToJsonElement("""{"message":"bad","operations":[{"type":"delete_key","row":0,"column":99}]}""").jsonObject
        assertTrue(runCatching { workspace.propose(invalid, snapshot) }.isFailure)
        assertEquals(0, renders)
        val absent = newWorkspace(context, { true }, { null }, { _, _ -> View(context) }, { _, _ -> fail("No apply") })
        assertTrue(runCatching { absent.capture() }.isFailure)
    }

    @Test fun currentAppActionsExposeOnlyStableIdsLabelsAndSourceHashesAndLoadOffMain() = runWorkspaceTest {
        val original = appSpec()
        val baseline = initial()
        var current = baseline
        var applied = 0
        var reads = 0
        val secretScript = "private script body that must never enter model context"
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) }, { source, document ->
            applied++
            current = source.copy(document = document)
        }, currentJsApps = {
            assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
            LayoutAssistantJsAppCatalog.capture({ listOf(original) }, {
                assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
                reads++
                secretScript
            })
        })
        val snapshot = workspace.capture()
        val app = snapshot.context.getValue("jsAppActions").jsonArray.single().jsonObject
        assertEquals(setOf("id", "pluginId", "appId", "label", "pluginLabel", "sourceFingerprint"), app.keys)
        assertEquals("js_app:js:formatter/format", app.getValue("id").jsonPrimitive.content)
        assertEquals("js:formatter", app.getValue("pluginId").jsonPrimitive.content)
        assertEquals("format", app.getValue("appId").jsonPrimitive.content)
        assertEquals("Format text", app.getValue("label").jsonPrimitive.content)
        assertEquals("Text tools", app.getValue("pluginLabel").jsonPrimitive.content)
        assertTrue(Regex("[a-f0-9]{64}").matches(app.getValue("sourceFingerprint").jsonPrimitive.content))
        assertFalse(snapshot.context.toString().contains(secretScript))
        assertFalse(snapshot.context.toString().contains("formatter.js"))
        val proposal = workspace.propose(appResponse(), snapshot)!!
        assertTrue(proposal.canReapply!!.invoke())
        proposal.apply()
        assertEquals(1, applied)
        assertTrue(reads >= 4)
        assertFalse(proposal.canReapply!!.invoke())
        current = baseline
        assertTrue(proposal.canReapply!!.invoke())
    }

    @Test fun removalAppRemovalSourceSwitchAndSameIdScriptOrMetadataChangesRejectReviewedApplyPermanently() = runWorkspaceTest {
        val original = appSpec()
        val originalScript = "original script"
        val changes = listOf(
            null to originalScript,
            original.copy(apps = emptyList()) to originalScript,
            original.copy(source = JsVoiceProviders.Source.Imported(File("replacement.js")), builtIn = false) to originalScript,
            original to "changed script without changing stable IDs",
            original.copy(label = "New plugin label") to originalScript,
            original.copy(apps = listOf(original.apps.single().copy(permissions = setOf("editor.commit")))) to originalScript,
        )
        changes.forEach { (replacement, changedScript) ->
            var specs = listOf(original)
            var script = originalScript
            val baseline = initial()
            var applied = 0
            val workspace = newWorkspace(context, { true }, { baseline }, { _, _ -> View(context) }, { _, _ -> applied++ },
                currentJsApps = { LayoutAssistantJsAppCatalog.capture({ specs }, { script }) })
            val snapshot = workspace.capture()
            val proposal = workspace.propose(appResponse(), snapshot)!!
            specs = replacement?.let { listOf(it) }.orEmpty()
            script = changedScript
            assertTrue(runCatching { proposal.apply() }.isFailure)
            assertEquals(0, applied)
            assertFalse(workspace.hasCurrentTarget())
            specs = listOf(original)
            script = originalScript
            assertFalse(workspace.isCurrent(snapshot))
            assertFalse(proposal.canReapply!!.invoke())
            assertTrue(runCatching { proposal.apply() }.isFailure)
            assertEquals(0, applied)
            assertEquals(baseline.document, initial().document)
        }
    }

    @Test fun appCatalogChangesRejectContextReadsAndNewProposalsBeforeRendering() = runWorkspaceTest {
        val original = appSpec()
        listOf(false, true).forEach { read ->
            var specs = listOf(original)
            var renders = 0
            val workspace = newWorkspace(context, { true }, { initial() }, { _, _ -> renders++; View(context) }, { _, _ -> fail("No apply") },
                currentJsApps = { LayoutAssistantJsAppCatalog.capture({ specs }, { "script" }) })
            val snapshot = workspace.capture()
            specs = emptyList()
            if (read) {
                assertTrue(runCatching { workspace.read(Json.parseToJsonElement("""[{"type":"context"}]""").jsonArray, snapshot) }.isFailure)
            } else {
                assertTrue(runCatching { workspace.propose(appResponse(), snapshot) }.isFailure)
            }
            assertEquals(0, renders)
            specs = listOf(original)
            assertFalse(workspace.isCurrent(snapshot))
        }
    }

    @Test fun earlierSlowCatalogCaptureCannotReplaceANewerSnapshot() = runWorkspaceTest {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val captures = AtomicInteger()
        val workspace = newWorkspace(context, { true }, { initial() }, { _, _ -> View(context) }, { _, _ -> fail("No apply") },
            currentJsApps = {
                if (captures.incrementAndGet() == 1) {
                    started.complete(Unit)
                    check(release.await(5, TimeUnit.SECONDS)) { "Catalog capture was not released" }
                }
                LayoutAssistantJsAppCatalog(emptyList()) { true }
            })
        val earlier = async(start = CoroutineStart.UNDISPATCHED) { runCatching { workspace.capture() } }
        try {
            started.await()
            val latest = workspace.capture()
            release.countDown()
            assertTrue(earlier.await().isFailure)
            assertTrue(workspace.isCurrent(latest))
        } finally {
            release.countDown()
        }
    }

    @Test fun sourceSwitchDuringTheFinalEditorFlushCannotApplyOrReviveTheCandidate() = runWorkspaceTest {
        val original = appSpec()
        var specs = listOf(original)
        var finishes = 0
        var applied = 0
        val workspace = newWorkspace(context, {
            finishes++
            if (finishes == 2) specs = listOf(original.copy(source = JsVoiceProviders.Source.Imported(File("new.js"))))
            true
        }, { initial() }, { _, _ -> View(context) }, { _, _ -> applied++ },
            currentJsApps = { LayoutAssistantJsAppCatalog.capture({ specs }, { "script" }) })
        val proposal = workspace.propose(appResponse(), workspace.capture())!!
        assertTrue(runCatching { proposal.apply() }.isFailure)
        assertEquals(0, applied)
        specs = listOf(original)
        assertFalse(proposal.canReapply!!.invoke())
        assertTrue(runCatching { proposal.apply() }.isFailure)
    }

    @Test fun auxBarEditsReviewTheConfiguredBarAndItsKeys() = runWorkspaceTest {
        val initial = initial()
        val bar = AuxBarConfig(AuxBarPosition.Top, 15f)
        val document = initial.document.copy(
            heights = mapOf("other" to 40), landscapeHeights = mapOf("other" to 30),
            auxConfigs = mapOf("rime" to bar))
        var current = initial.copy(document = document)
        var preview: LayoutDocument? = null
        val workspace = newWorkspace(context, { true }, { current }, { _, next -> preview = next; View(context) }, { _, _ -> fail("Review must not apply") })
        val patch = Json.parseToJsonElement("""{"message":"keys","operations":[{"type":"set_aux_keys","keys":[{"type":"SpaceKey","displayText":"aux"}]},{"type":"set_aux_bar","sizePercent":22}]}""").jsonObject
        val proposal = workspace.propose(patch, workspace.capture())!!
        val changes = changedJsonLines(proposal.diff)
        assertTrue(changes.any { it.startsWith('+') && it.contains("\"auxKeys\": [") })
        assertTrue(changes.any { it.startsWith('+') && it.contains("\"sizePercent\": 22.0") })
        assertTrue(proposal.diff.contains("\"auxConfig\": {"))
        assertEquals("aux", preview!!.auxKeys.getValue("rime")[0]["displayText"])
        assertEquals(22f, preview!!.auxConfigs.getValue("rime")!!.sizePercent)
        assertEquals(40, preview!!.heights["other"])
        assertEquals(bar, current.document.auxConfigs.getValue("rime"))
        assertTrue(current.document.auxKeys.isEmpty())
    }

    @Test fun auxBarContextExposesTheEditableBarAndLocalFingerprintTracksItsKeys() = runWorkspaceTest {
        val bar = AuxBarConfig(AuxBarPosition.Left, 18f, pinLastKey = true)
        val key = mapOf<String, Any?>("type" to "SpaceKey", "displayText" to "aux")
        val document = initial().document.copy(auxConfigs = mapOf("rime" to bar), auxKeys = mapOf("rime" to listOf(key)))
        val state = initial().copy(document = document)
        val metadata = state.context().getValue("metadata").jsonObject
        assertEquals("rime", metadata.getValue("auxOwner").jsonPrimitive.content)
        assertEquals(18f, metadata.getValue("auxConfig").jsonObject.getValue("sizePercent").jsonPrimitive.float)
        assertEquals(1, metadata.getValue("auxKeys").jsonArray.size)
        assertNotEquals(state.fingerprint(), state.copy(document = document.copy(auxKeys = emptyMap())).fingerprint())
    }

    @Test fun splitCandidateReviewShowsExplicitOverrideEvenIfTheEffectiveModeIsUnchanged() = runWorkspaceTest {
        val owner = "rime:fx_t9"
        val entry = "$owner:__variant__:split"
        val initial = initial()
        val document = initial.document.copy(entries = initial.document.entries +
            (entry to initial.document.entries.getValue("rime")), filterModes = mapOf("rime" to CandidateFilterMode.STROKE))
        var current = initial.copy(entryKey = entry, target = LayoutEditTarget("rime", "九键", true), document = document)
        val workspace = newWorkspace(context, { true }, { current }, { _, _ -> View(context) },
            { source, result -> current = source.copy(document = result) })
        val snapshot = workspace.capture()
        val metadata = snapshot.context.getValue("metadata").jsonObject
        assertEquals("fx_t9", snapshot.context.getValue("storageLabel").jsonPrimitive.content)
        assertEquals("stroke", metadata.getValue("candidateFilterMode").jsonPrimitive.content)
        assertEquals(JsonNull, metadata.getValue("candidateFilterModeOverride"))
        val patch = Json.parseToJsonElement("""{"message":"filter","operations":[{"type":"set_candidate_filter_mode","value":"stroke"}]}""").jsonObject
        val proposal = workspace.propose(patch, snapshot)!!
        assertTrue(proposal.diff.contains("\"candidateFilterModeOverride\": \"stroke\""))
        assertEquals(document, current.document)
        proposal.apply()
        assertEquals(CandidateFilterMode.STROKE, current.document.filterModes[owner])
        assertNotEquals(snapshot.fingerprint, current.fingerprint())
    }

    @Config(sdk = [30], application = org.fcitx.fcitx5.android.FcitxApplication::class,
        shadows = [org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow::class])
    @Test fun bundledExamplesRoundTripThroughTransferAndTheAssistant() {
        val path = "assistants/layout/examples"
        val examples = context.assets.list(path).orEmpty().filter { it.endsWith(".json") }
        assertTrue(examples.containsAll(listOf(
            "00-minimal.json", "01-qwerty.json", "02-layers-split.json",
            "03-key-features.json", "04-editing-grid.json", mixedGridExample
        )))
        for (file in examples) {
            val manager = LayoutDataManager(context)
            val text = context.assets.open("$path/$file").bufferedReader().use { it.readText() }
            assertTrue(file, manager.loadSharedLayout(text))
            assertEquals(file, emptyList<String>(), manager.validateEntries())
            val original = LayoutDocument.capture(manager)
            for ((entry, rows) in original.entries) {
                val seed = original.copy(entries = original.entries +
                    (entry to listOf(listOf(mapOf("type" to "SpaceKey")))))
                if (file == mixedGridExample) {
                    assertMixedGridPatch(original, seed)
                } else {
                    // Validate every action as new rather than using unchanged-action exemptions.
                    val replacement = buildJsonArray { add(buildJsonObject {
                        put("type", "replace_rows")
                        put("rows", LayoutAssistantPatch.toJson(rows))
                    }) }
                    val result = LayoutAssistantPatch.apply(seed, entry, replacement).document
                    assertEquals("$file / $entry", LayoutAssistantPatch.toJson(rows), LayoutAssistantPatch.toJson(result.entries[entry]))
                    result.restore(manager)
                }
                val reader = LayoutDataManager(context)
                assertTrue(file, reader.loadSharedLayout(manager.exportCurrentJsonCompact()))
                assertEquals("$file / $entry", original, LayoutDocument.capture(reader))
            }
        }
    }

    private fun assertMixedGridPatch(original: LayoutDocument, seed: LayoutDocument) {
        // The first key in the second section occupies the fourth column of both grid rows.
        val grid = original.entries.getValue("rime")[1]
        val enter = grid.first()
        assertEquals("ReturnKey", enter["type"])
        assertEquals(3, enter["column"])
        assertEquals(2, enter["rowSpan"])
        assertEquals(listOf(1f, 2f), enter["gridRowHeights"])
        val update = Json.parseToJsonElement(
            """[{"type":"update_key","row":1,"column":0,"set":{"backgroundColor":-16711936}}]"""
        ).jsonArray
        val edited = LayoutAssistantPatch.apply(original, "rime", update).document
        assertEquals(listOf(enter + ("backgroundColor" to -16711936)) + grid.drop(1), edited.entries.getValue("rime")[1])

        // Isolate geometry from the other keys' blank label, app action and object-row weights.
        val create = buildJsonArray { add(buildJsonObject {
            put("type", "replace_rows")
            put("rows", LayoutAssistantPatch.toJson(listOf(listOf(enter))))
        }) }
        val error = assertThrows(IllegalArgumentException::class.java) {
            LayoutAssistantPatch.apply(seed, "rime", create)
        }
        assertEquals("Unknown key field", error.message)
    }

    @Test fun bundledGrammarAlwaysIncludesTheSkillAndReadRequestsCannotTraverseTheFilesystem() = runWorkspaceTest {
        val workspace = newWorkspace(context, { true }, { initial() }, { _, _ -> View(context) }, { _, _ -> fail("No apply") })
        val prompt = workspace.systemPrompt()
        listOf("system.md", "SKILL.md", "references/format.md", "references/keys.md", "references/actions.md").forEach {
            assertTrue(prompt.contains("[Bundled document: "+it+"; chars="))
        }
        assertTrue(prompt.length < 96 * 1024)
        val snapshot = workspace.capture()
        val good = Json.parseToJsonElement(
            """[{"type":"document","name":"keys"},{"type":"context"},{"type":"example","name":"$mixedGridExample"}]"""
        ).jsonArray
        val result = workspace.read(good, snapshot).getValue("results").jsonArray
        assertTrue(result[0].jsonObject.getValue("totalChars").jsonPrimitive.int > 0)
        assertEquals(snapshot.context, result[1].jsonObject.getValue("context"))
        val example = context.assets.open("assistants/layout/examples/$mixedGridExample").bufferedReader().use { it.readText() }
        assertEquals(example, result[2].jsonObject.getValue("text").jsonPrimitive.content)
        listOf("""[{"type":"document","name":"../../outside"}]""", """[{"type":"example","name":"../outside.json"}]""",
            """[{"type":"context","path":"/private"}]""", """[]""").forEach {
            assertTrue(runCatching { workspace.read(Json.parseToJsonElement(it).jsonArray, snapshot) }.isFailure)
        }
    }
}
