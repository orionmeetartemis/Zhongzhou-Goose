#!/usr/bin/env bash
# Run once per disposable emulator, either standalone or alongside the full frontend suite.
set -uo pipefail

classes=org.fcitx.fcitx5.android.ui.main.MaterialSettingsPagesTest
report_dir=app/build/reports/androidTests/material-settings-diagnostics
prefix=''
extra_args=()
if [[ $# -gt 0 ]]; then
  classes="$classes,${1:?Missing frontend test classes}"
  report_dir=app/build/reports/androidTests/frontend-diagnostics
  prefix=md3-
  # The cold-start probe needs a separate, pinned performance fixture.
  extra_args+=('-Pandroid.testInstrumentationRunnerArguments.notClass=org.fcitx.fcitx5.android.core.DirectRimeFrontendTest#diagnoseColdCandidateCore')
fi

adb shell setprop debug.hwui.drawing_enabled true
./gradlew -PbuildABI=x86_64 \
  "-Pandroid.testInstrumentationRunnerArguments.class=$classes" "${extra_args[@]}" \
  :app:connectedFxDebugAndroidTest
test_result=$?
if [[ "$test_result" -eq 0 ]]; then
  python3 tools/check-junit-results.py app/build/outputs/androidTest-results/connected
  test_result=$?
fi

mkdir -p "$report_dir"
adb logcat -d -v threadtime > "$report_dir/logcat.txt" 2>&1
bash tools/collect-material-screenshots.sh "$report_dir" "$prefix" || test_result=1
exit "$test_result"
