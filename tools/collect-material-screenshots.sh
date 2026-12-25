#!/usr/bin/env bash
# Both device suites run MaterialSettingsPagesTest. Keep their artifact names.
set -uo pipefail
report_dir=${1:?Missing report directory}
prefix=${2:-}
result=0
for mode in light dark; do
  for page in UpdateCheckActivity UpdateHostsSettingsActivity UpdateMirrorEditActivity UpdateMirrorListActivity \
      LogActivity RimeImportActivity RimeEngineManagerActivity CropImageActivity ClipboardSyncSettingsActivity \
      ClipboardEditActivity TextKeyboardLayoutProfilePickerActivity UpdateMirrorListActivity-controls; do
    target="$report_dir/$prefix$page-$mode.png"
    adb pull "/data/local/tmp/direct-frontend-md3-$page-$mode.png" "$target" 2>/dev/null || \
      adb pull "/data/local/tmp/md3-settings-$page-$mode.png" "$target" 2>/dev/null || true
  done
  for page in UpdateMirrorListActivity-brand-icons SetupActivity MainActivity MainActivity-about \
      MainActivity-rime-data-updates MainActivity-keyboard-layout-actions; do
    target="$report_dir/$prefix${page#UpdateMirrorListActivity-}-$mode.png"
    if ! adb pull "/data/local/tmp/direct-frontend-md3-$page-$mode.png" "$target" || [[ ! -s "$target" ]]; then
      echo "Missing required $page rendering evidence ($mode)" >&2
      result=1
    fi
  done
done
exit "$result"
