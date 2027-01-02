#!/usr/bin/env bash
# Disposable x86_64 CI emulator only. Test the same external engine with both built-in SDKs.
set -euo pipefail

asset=librime-evo-ae848cc9-x86_64.so
sha=891a02aa0a03a162154b9026a4b563d9802ae1823e56bee9f82577f270fb6f1f
source_url="https://github.com/SandyYuR/rime-plugin-template/releases/download/v2027.01.01.12/$asset"
engine=$(mktemp)
device_path="/data/local/tmp/$asset"
trap 'rm -f "$engine"; adb shell rm -f "$device_path" || true' EXIT
curl --fail --show-error --silent --location --retry 3 "$source_url" -o "$engine"
printf '%s  %s\n' "$sha" "$engine" | sha256sum --check
adb push "$engine" "$device_path"
adb shell chmod 644 "$device_path"

# Start a separate instrumentation process before the IME attaches to the editor.
test_class=org.fcitx.fcitx5.android.core.engine.RimeEngineVariantDeviceTest
results=app/build/outputs/androidTest-results/connected
report=app/build/reports/androidTests/external-evo
status=0
./gradlew -PbuildABI=x86_64 \
  "-Pandroid.testInstrumentationRunnerArguments.class=$test_class#externalEvoSupportsSettingsAuxiliaryAndSpelling" \
  "-Pandroid.testInstrumentationRunnerArguments.enginePath=$device_path" \
  "-Pandroid.testInstrumentationRunnerArguments.engineSha256=$sha" \
  :app:connectedFxDebugAndroidTest || status=$?
mkdir -p "$report"
if [[ -d "$results" ]]; then
  cp -a "$results/." "$report/"
fi
if [[ $status -ne 0 ]]; then
  adb logcat -d -v threadtime > "$report/logcat.txt" 2>&1 || true
  exit "$status"
fi
python3 tools/check-junit-results.py "$report"
