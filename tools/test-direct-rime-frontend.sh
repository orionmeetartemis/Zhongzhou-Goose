#!/usr/bin/env bash
# Run on a disposable emulator; preserve diagnostics before the runner shuts it down.
set -uo pipefail

# The shared runner includes MaterialSettingsPagesTest and collects its screenshots.
frontend_test_classes=(
  org.fcitx.fcitx5.android.core.DirectRimeFrontendTest
  org.fcitx.fcitx5.android.ui.main.log.LogExportTest
  org.fcitx.fcitx5.android.ui.main.settings.behavior.adapter.KeyboardLayoutAdapterViewTest
  org.fcitx.fcitx5.android.ui.main.settings.behavior.AuxBarT9SettingsUiTest
  'org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangSettingsUiTest#updaterShowsItsScopeAndOnlyRelevantOptionsInBothThemes'
  'org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangSettingsUiTest#advancedFileMenuOpensFromTheLabelAndArrow'
  org.fcitx.fcitx5.android.input.candidates.CandidateTypefaceTest
  org.fcitx.fcitx5.android.input.candidates.CandidateRenderingTest
  org.fcitx.fcitx5.android.input.candidates.CandidateIndexBadgeTest
  org.fcitx.fcitx5.android.input.candidates.CandidateOverflowTest
  org.fcitx.fcitx5.android.input.preedit.PreeditLayoutTest
  org.fcitx.fcitx5.android.input.keyboard.StrokeFilterBarTouchTest
)
printf -v frontend_test_filter '%s,' "${frontend_test_classes[@]}"
frontend_test_filter=${frontend_test_filter%,}
bash tools/test-material-settings.sh "$frontend_test_filter"
test_result=$?

if [ "$test_result" -eq 0 ]; then
  for apk in app/build/outputs/apk/fx/debug/*.apk; do
    python3 tools/verify-direct-rime-apk.py "$apk" || test_result=$?
    python3 tools/audit-direct-rime-link.py "$apk" --build-root "$PWD/app/.cxx" --prebuilt "$PWD/native/rime-sdk" || test_result=$?
  done
fi

report_dir=app/build/reports/androidTests/frontend-diagnostics
mkdir -p "$report_dir"
debug_package=io.github.sandyyur.zhongzhougoose.debug
adb shell run-as "$debug_package" cat files/direct-rime-replay.json > "$report_dir/replay.json" 2>/dev/null || true
adb shell run-as "$debug_package" cat files/direct-rime-rebind.json > "$report_dir/rebind.json" 2>/dev/null || true
if [ "$test_result" -ne 0 ]; then
  adb shell run-as "$debug_package" cat files/direct-rime-touch-failure.json > "$report_dir/rebind-failure.json" 2>/dev/null || true
  adb pull /data/local/tmp/direct-rime-touch-failure.png "$report_dir/rebind-failure.png" 2>/dev/null || true
fi
for name in settings rime-settings themes keyboard-settings layout-editor keyboard icon-return wanxiang-number commit failure; do
  adb pull "/data/local/tmp/direct-frontend-$name.png" "$report_dir/$name.png" 2>/dev/null || true
done
for name in updater-{light,dark}-{all,model}; do
  if ! adb pull "/data/local/tmp/direct-frontend-$name.png" "$report_dir/$name.png" || [[ ! -s "$report_dir/$name.png" ]]; then
    echo "Missing updater screenshot: $name" >&2
    test_result=1
  fi
done
exit "$test_result"
