"""Select PR checks and the affected device suites for default-branch pushes."""

import json
import os
from pathlib import Path
import subprocess


APP = {"jvm", "debug", "frontend_device"}
ENGINE = {"prototype", "engine_device"}
SETTINGS = {"pages", "navigation"}
ALL = APP | ENGINE | {"tools", "container"}
ANDROID = "app/src/main/java/org/fcitx/fcitx5/android/"
UI_TESTS = "app/src/androidTest/java/org/fcitx/fcitx5/android/ui/main/"
# These manual studies consume existing products or use their own pinned builds.
# New workflows and shared build inputs still take the conservative full path.
STUDY_WORKFLOWS = {
    ".github/workflows/direct-rime-cold-probe.yml",
    ".github/workflows/fcitx-direct-perf.yml",
    ".github/workflows/fcitx-direct-profile.yml",
    ".github/workflows/foxy-release-perf.yml",
    ".github/workflows/rime-candidate-perf.yml",
    ".github/workflows/rime-rebind-perf.yml",
    ".github/workflows/wanxiang-perf.yml",
    ".github/workflows/wanxiang-screen-perf.yml",
}


def settings_checks(path):
    # Keep page coverage even when the frontend suite runs. PR CI reuses its API 35
    # results and schedules the additional API 37 page tests separately.
    if path in {"tools/test-settings-navigation.sh", UI_TESTS + "SettingsNavigationGesturesTest.kt"}:
        return {"navigation"}
    if path in {".github/actions/update-android-cmdline-tools/action.yml",
                ".github/workflows/material-settings.yml", ".github/workflows/pr.yml", ".github/workflows/ci.yml",
                "tools/check-junit-results.py", "tools/ci_pr_checks.py", "app/src/main/AndroidManifest.xml",
                "app/src/fx/AndroidManifest.xml"}:
        return SETTINGS
    if path.startswith(("app/src/main/res/", "app/src/fx/res/")):
        return SETTINGS
    if path in {"tools/test-material-settings.sh", "tools/collect-material-screenshots.sh"} or path.startswith(UI_TESTS):
        return {"pages"}
    if not path.startswith(ANDROID):
        return set()
    source = path.removeprefix(ANDROID)
    if source.startswith(("ui/common/", "ui/main/Main", "ui/main/SettingsPage", "ui/main/settings/group/",
                          "ui/main/settings/search/", "ui/main/settings/theme/", "data/prefs/SettingsUi",
                          "data/theme/", "utils/NavController", "utils/Fragment", "utils/Settings")):
        return SETTINGS
    if source.rpartition("/")[0] == "ui/main/settings":
        return SETTINGS
    if source.startswith(("ui/", "input/dialog/", "clipboardsync/ui/", "utils/", "input/FcitxInputMethodService.kt")):
        return {"pages"}
    return set()


def android_checks(path):
    if path in STUDY_WORKFLOWS or path.startswith(".github/ISSUE_TEMPLATE/"):
        return set()
    if path.startswith(".devcontainer/") or path in {".vscode/tasks.json", ".github/workflows/codespaces.yml"}:
        return {"container"}
    if path == "tools/test_ci_pr_checks.py":
        return set()
    if path in {"tools/test-settings-navigation.sh", "tools/test-material-settings.sh",
                "tools/collect-material-screenshots.sh", ".github/workflows/material-settings.yml",
                ".github/actions/update-android-cmdline-tools/action.yml"}:
        return set()  # Handled by settings_checks on both events.
    if path == UI_TESTS + "SettingsNavigationGesturesTest.kt":
        return {"debug"}
    if path.startswith(("app/src/test/", "build-logic/convention/src/test/")):
        return {"jvm"}
    if path.startswith("app/src/androidTest/"):
        return {"debug", "frontend_device"}
    if path.startswith(("app/src/", "lib/common/", "codegen/")):
        return APP
    if path.startswith("direct-rime/src/test/"):
        return {"prototype"}
    if path.startswith("direct-rime/src/androidTest/") or path == "tools/test-rime-sdk-smoke.sh":
        return {"engine_device"}
    if path.startswith(("direct-rime/src/main/java/", "direct-rime/src/main/res/")):
        return ENGINE
    if path in {"tools/test-direct-rime-frontend.sh", "tools/test-external-evo.sh"}:
        return {"frontend_device"}
    if path in {"tools/verify-direct-rime-apk.py", "tools/audit-direct-rime-link.py"}:
        return {"debug", "frontend_device"}
    if path in {"tools/input-perf/test-leveldb-open.py", "tools/input-perf/LevelDbOpenProbe.cpp"}:
        return {"prototype"}
    if path.startswith("tools/input-perf/"):
        if path.endswith(".kt"):
            return {"debug"}
        if path.endswith((".py", ".sh", ".lua", ".json", ".gradle")):
            return set()
    # Run all core gates for shared inputs and unknown paths. Navigation is selected separately.
    return ALL


def needs_frontend_on_push(path):
    # Exercise the external ABI against the stock built-in SDK even after a direct push.
    return path.startswith(("direct-rime/src/main/cpp/", "direct-rime/src/engine/",
                            ANDROID + "core/engine/", ANDROID + "core/DirectRime",
                            "app/src/androidTest/java/org/fcitx/fcitx5/android/core/")) or path in {
        "native/rime-sdk.lock.json", "tools/test-external-evo.sh", "tools/test-direct-rime-frontend.sh",
        ".github/workflows/direct-rime.yml",
    }


def select_checks(paths, *, push=False):
    checks = set()
    for path in paths:
        if path.startswith("docs/") or path == ".gitignore" or ("/" not in path and path.endswith(".md")):
            continue
        checks.update(settings_checks(path))
        if push:
            if needs_frontend_on_push(path):
                checks.add("frontend_device")
            continue
        checks.add("tools")
        checks.update(android_checks(path))
    return checks


def changed_checks(base, repo=".", *, push=False):
    # actions/checkout checks out GitHub's test merge commit. Its first parent is
    # the base tested by this run, including for fork and stacked PRs.
    try:
        # A push can contain multiple commits or rewrite history. Compare the
        # two event endpoints, including removed paths, even across a rebase.
        if not push:
            parent = subprocess.check_output(["git", "rev-parse", "--verify", "HEAD^1"], cwd=repo).decode().strip()
            if parent != base:
                print("Unexpected PR base. Running all checks.")
                return ALL | SETTINGS
        names = subprocess.check_output(
            ["git", "diff", "--no-renames", "--name-only", "-z", base, "HEAD", "--"], cwd=repo
        )
        paths = (os.fsdecode(name) for name in names.split(b"\0") if name)
        return select_checks(paths, push=push)
    except subprocess.CalledProcessError:
        print("Could not verify the change range. Running all applicable checks.")
        return SETTINGS | {"frontend_device"} if push else ALL | SETTINGS


def shared_sdk_abis(checks):
    abis = []
    if len(checks & {"jvm", "debug", "prototype"}) > 1:
        abis.append("arm64-v8a")
    if SETTINGS & checks or {"engine_device", "frontend_device"} <= checks:
        abis.append("x86_64")
    return abis


def main():
    event = os.environ["GITHUB_EVENT_NAME"]
    if event == "workflow_dispatch":
        checks = {"tools", "jvm", "debug"}  # Direct Rime CI has its own manual scope.
    elif event == "push":
        checks = changed_checks(os.environ["PUSH_BEFORE"], push=True)
    else:
        checks = changed_checks(os.environ["PR_BASE_SHA"])
    with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
        print("shared_abis=" + json.dumps(shared_sdk_abis(checks)), file=output)
        for name in sorted(ALL | SETTINGS):
            print(f"{name}={'true' if name in checks else 'false'}", file=output)
    print("Selected checks:", ", ".join(sorted(checks)) or "none")


if __name__ == "__main__":
    main()
