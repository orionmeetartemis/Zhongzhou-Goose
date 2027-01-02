from pathlib import Path
import subprocess
import tempfile
import unittest

from ci_pr_checks import ALL, APP, ENGINE, SETTINGS, changed_checks, select_checks, shared_sdk_abis


class PrChecksTest(unittest.TestCase):
    def test_sdk_is_shared_only_between_consumers_of_the_same_abi(self):
        self.assertEqual(shared_sdk_abis({"jvm"}), [])
        self.assertEqual(shared_sdk_abis({"frontend_device", "prototype"}), [])
        self.assertEqual(shared_sdk_abis({"debug", "prototype"}), ["arm64-v8a"])
        self.assertEqual(shared_sdk_abis({"navigation"}), ["x86_64"])
        self.assertEqual(shared_sdk_abis(APP | {"navigation"}), ["arm64-v8a", "x86_64"])
        self.assertEqual(shared_sdk_abis(ALL), ["arm64-v8a", "x86_64"])
        self.assertNotIn("abi32", ALL)

    def test_documentation_paths(self):
        self.assertEqual(select_checks(["README.md", "DESIGN.md", ".gitignore", "docs/manual.md"]), set())

    def test_standalone_workflows_run_only_their_tool_checks(self):
        for path in (".github/workflows/direct-rime-cold-probe.yml", ".github/workflows/fcitx-direct-profile.yml",
                     ".github/workflows/rime-candidate-perf.yml", ".github/ISSUE_TEMPLATE/bug_report.yaml",
                     "tools/test_ci_pr_checks.py"):
            with self.subTest(path=path):
                self.assertEqual(select_checks([path]), {"tools"})
        for path in (".devcontainer/post-create.sh", ".github/workflows/codespaces.yml", ".vscode/tasks.json"):
            with self.subTest(path=path):
                self.assertEqual(select_checks([path]), {"tools", "container"})
        self.assertEqual(select_checks([".github/workflows/new-perf.yml"]), ALL)
        self.assertEqual(select_checks([".github/workflows/wanxiang-perf.yml", ".devcontainer/Dockerfile",
                                        "app/src/main/assets/bundled/layout.json"]), APP | {"tools", "container"})

    def test_job_selection_matches_the_consumers(self):
        cases = [
            ("app/src/test/resources/wanxiang/catalog.txt", {"jvm"}),
            ("app/src/androidTest/java/FrontendTest.kt", {"debug", "frontend_device"}),
            ("app/src/main/assets/assistants/rime/SKILL.md", APP),
            ("codegen/src/main/kotlin/Processor.kt", APP),
            ("direct-rime/src/main/java/Runtime.kt", ENGINE),
            ("direct-rime/src/test/java/SnapshotTest.kt", {"prototype"}),
            ("direct-rime/src/androidTest/java/SmokeTest.kt", {"engine_device"}),
            ("tools/test-rime-sdk-smoke.sh", {"engine_device"}),
            ("tools/test-direct-rime-frontend.sh", {"frontend_device"}),
            ("tools/input-perf/LevelDbOpenProbe.cpp", {"prototype"}),
            ("tools/input-perf/test-leveldb-open.py", {"prototype"}),
            ("tools/input-perf/CadenceCandidateTapTest.kt", {"debug"}),
            ("tools/input-perf/test_run_cadence.py", set()),
            ("tools/verify-direct-rime-apk.py", {"debug", "frontend_device"}),
        ]
        for path, android in cases:
            with self.subTest(path=path):
                self.assertEqual(select_checks([path]), android | {"tools"})

    def test_shared_and_unknown_inputs_require_all_checks(self):
        for path in ("direct-rime/src/main/cpp/engine.cpp", "direct-rime/src/engine/java/Snapshot.kt",
                     "direct-rime/src/main/assets/smoke/default.yaml", "native/rime-prelude",
                     "native/evo-release.lock.json", "tools/prepare-evo-sdk.py", "gradlew.bat",
                     "build-logic/convention/src/main/kotlin/Versions.kt",
                     ".github/actions/jvm-checks/action.yml", "a-new-module/file.kt"):
            with self.subTest(path=path):
                self.assertEqual(select_checks([path]), ALL)

    def test_push_exercises_external_engine_only_for_relevant_changes(self):
        for path in ("direct-rime/src/main/cpp/rime-extensions.h", "native/rime-sdk.lock.json",
                     "app/src/main/java/org/fcitx/fcitx5/android/core/engine/RimeEngineStore.kt",
                     "tools/test-external-evo.sh", ".github/workflows/direct-rime.yml"):
            with self.subTest(path=path):
                self.assertEqual(select_checks([path], push=True), {"frontend_device"})
        self.assertEqual(select_checks(["tools/test-external-evo.sh"]), {"tools", "frontend_device"})
        self.assertEqual(select_checks(["app/src/test/UnitTest.kt"], push=True), set())

    def test_mixed_paths_take_the_union(self):
        self.assertEqual(select_checks(["README.md", "app/src/test/Foo.kt", "tools/input-perf/Probe.kt"]),
                         {"tools", "jvm", "debug"})

    def test_settings_pages_remain_selected_with_the_frontend_for_api_37(self):
        src = "app/src/main/java/org/fcitx/fcitx5/android/"
        for path in (src + "ui/main/MainActivity.kt", src + "data/prefs/SettingsUiMotionPreferences.kt",
                     src + "ui/main/settings/SettingsRoute.kt", src + "ui/main/settings/theme/ThemeFragment.kt",
                     src + "utils/NavController.kt", "app/src/main/res/animator/settings_enter.xml",
                     "app/src/main/AndroidManifest.xml"):
            with self.subTest(path=path):
                self.assertEqual(select_checks([path]), APP | {"tools"} | SETTINGS)
                self.assertEqual(select_checks([path], push=True), SETTINGS)
        page = src + "ui/main/update/UpdateCheckActivity.kt"
        self.assertEqual(select_checks([page]), APP | {"tools", "pages"})
        self.assertEqual(select_checks([page], push=True), {"pages"})
        self.assertEqual(select_checks([src + "input/keyboard/KeyDef.kt"], push=True), set())
        self.assertEqual(select_checks(["tools/ci_pr_checks.py"]), ALL | SETTINGS)

    def test_settings_scripts_select_only_their_consumers(self):
        navigation = "app/src/androidTest/java/org/fcitx/fcitx5/android/ui/main/SettingsNavigationGesturesTest.kt"
        self.assertEqual(select_checks([navigation]), {"tools", "navigation", "debug"})
        self.assertEqual(select_checks(["tools/test-settings-navigation.sh"]), {"tools", "navigation"})
        self.assertEqual(select_checks(["tools/test-material-settings.sh"]), {"tools", "pages"})
        self.assertEqual(select_checks([".github/workflows/material-settings.yml"]), {"tools"} | SETTINGS)
        self.assertEqual(select_checks([".github/actions/update-android-cmdline-tools/action.yml"]), {"tools"} | SETTINGS)
        self.assertEqual(select_checks(["tools/collect-material-screenshots.sh", "tools/test-direct-rime-frontend.sh"]),
                         {"tools", "frontend_device", "pages"})

    def test_merge_diff_uses_both_sides_of_renames_and_ignores_base_only_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)

            def git(*args):
                return subprocess.check_output(["git", "-c", "user.name=CI", "-c", "user.email=ci@example.invalid",
                                                "-c", "commit.gpgSign=false", *args], cwd=root).decode().strip()

            git("init", "-q", "-b", "base")
            old = root / "app/src/test/有 空格.kt"
            old.parent.mkdir(parents=True)
            old.write_text("fixture\n", encoding="utf-8")
            git("add", "--", "app/src/test/有 空格.kt")
            git("commit", "-qm", "initial")
            git("switch", "-qc", "topic")
            new = root / "tools/input-perf/fixture.py"
            new.parent.mkdir(parents=True)
            git("mv", "--", old.relative_to(root).as_posix(), new.relative_to(root).as_posix())
            git("commit", "-qm", "rename")
            git("switch", "-q", "base")
            (root / "base-only-input").write_text("shared build input", encoding="utf-8")
            git("add", "--", "base-only-input")
            git("commit", "-qm", "base advances")
            base = git("rev-parse", "HEAD")
            git("merge", "-q", "--no-ff", "-m", "test merge", "topic")
            self.assertEqual(changed_checks(base, root), {"tools", "jvm"})
            self.assertEqual(changed_checks(git("rev-parse", "topic"), root), ALL | SETTINGS)

            before = git("rev-parse", "HEAD")
            git("mv", "--", new.relative_to(root).as_posix(), "tools/test-settings-navigation.sh")
            git("commit", "-qm", "add navigation script")
            git("commit", "-q", "--allow-empty", "-m", "another pushed commit")
            self.assertEqual(changed_checks(before, root, push=True), {"navigation"})
            self.assertEqual(changed_checks("0" * 40, root, push=True), SETTINGS | {"frontend_device"})
