#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Non-compiling source/asset checks. This does NOT validate Kotlin, C++ or Android behavior."""
import ast
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]

def read(path):
    return (ROOT / path).read_text(encoding='utf-8')

def check(condition, message):
    if not condition:
        raise AssertionError(message)


def check_snapshot_boundary():
    # Source-level descriptor comparison only; no compiler or JNI runtime is invoked.
    kotlin = read('direct-rime/src/engine/java/org/fcitx/directrime/Snapshot.kt')
    constructor = kotlin.split('class Snapshot(', 1)[1].split(') {', 1)[0]
    fields = re.findall(r'val\s+(\w+)\s*:\s*(Long|Int|Boolean|String|Array<String>)', constructor)
    descriptors = {'Long': 'J', 'Int': 'I', 'Boolean': 'Z', 'String': 'Ljava/lang/String;',
                   'Array<String>': '[Ljava/lang/String;'}
    expected = '(' + ''.join(descriptors[kind] for _, kind in fields) + ')V'
    bridge = read('direct-rime/src/main/cpp/bridge.cpp')
    actual = re.search(r'constexpr auto snapshotSignature\s*=\s*"([^"]+)"', bridge)
    check(actual is not None and actual.group(1) == expected, 'Snapshot/JNI constructor signature mismatch')
    tail = ['strokeSequence', 'strokeAvailable', 'strokeTruncated', 'strokeEpoch', 'selStartBytes', 'selEndBytes',
            'panelRevision', 'panelTips', 'auxiliaryCandidates']
    check([name for name, _ in fields[-len(tail):]] == tail, 'stroke, preedit and auxiliary snapshot tail differs')
    for name in tail:
        check(f'previous.{name}' in kotlin, f'reused snapshot drops {name}')
        check(f's.{name.removesuffix("Bytes")}' in bridge, f'JNI serialization drops {name}')


def main():
    subprocess.run(['git', 'diff', '--check'], cwd=ROOT, check=True)
    check_snapshot_boundary()
    ast.parse(read('tools/verify-direct-rime-apk.py'), filename='tools/verify-direct-rime-apk.py')
    files = [path.relative_to(ROOT) for folder in ('app/src/main/res', 'tools/stroke-data')
             for path in (ROOT / folder).rglob('*') if path.is_file()]
    xml_count = 0
    for name in files:
        if name.suffix == '.xml':
            ET.fromstring(read(name))
            xml_count += 1
        elif name.suffix == '.py':
            ast.parse(read(name), filename=str(name))
        elif name.suffix == '.json':
            json.loads(read(name))
    # Resource duplicate checks apply to each values configuration, not across languages.
    seen = {}
    for path in files:
        if path.suffix != '.xml' or not path.parent.name.startswith('values'):
            continue
        for node in ET.fromstring(read(path)):
            resource_name = node.attrib.get('name')
            if resource_name and node.tag not in ('public', 'item'):
                key = (str(path.parent), node.tag, resource_name)
                check(key not in seen, f'duplicate resource {key}: {seen.get(key)} / {path}')
                seen[key] = path
    gradle = read('app/build.gradle.kts')
    # Application identity, SDK and update channel belong to the consuming app.
    # This feature check deliberately makes no test-package or fork assumptions.
    check('namespace = packageBase' in gradle, 'JNI namespace accidentally renamed')
    lab = read('direct-rime/build.gradle.kts')
    check('"stroke-filter.tsv"' in lab, 'diagnostic stroke data not packaged')
    ET.fromstring(read('direct-rime/src/main/AndroidManifest.xml'))
    manifest = ET.fromstring(read('app/src/main/AndroidManifest.xml'))
    android = '{http://schemas.android.com/apk/res/android}'
    check(android + 'sharedUserId' not in manifest.attrib, 'shared UID is not isolated')
    authorities = [node.attrib[android + 'authorities'] for node in manifest.iter() if android + 'authorities' in node.attrib]
    check(authorities and all(value.startswith('${applicationId}.') for value in authorities), 'provider authority not isolated')
    check(len(set(authorities)) == len(authorities), 'duplicate provider authorities')
    for node in manifest:
        if node.tag == 'permission':
            check(node.attrib.get(android + 'name', '').startswith('${applicationId}.'), 'custom permission not isolated')
    labels = read('app/src/main/res/values/direct_rime.xml')
    ET.fromstring(labels)
    device_tests = read('tools/test-direct-rime-frontend.sh')
    check(re.search(r'^debug_package=[A-Za-z0-9_.]+$', device_tests, re.MULTILINE),
          'device diagnostics package missing')
    check('org.fcitx.fcitx5.android.input.keyboard.StrokeFilterBarTouchTest' in device_tests,
          'device stroke tests not included')
    workflow = read('.github/workflows/direct-rime.yml')
    cmake = read('direct-rime/src/main/cpp/CMakeLists.txt')
    check('cmake -S direct-rime/src/main/cpp' in workflow and 'ctest --test-dir' in workflow,
          'native contract build or test is missing from the workflow')
    target = re.search(r'add_executable\(engine-test\s+([^)]+)\)', cmake)
    check(target is not None, 'native contract target missing')
    for source in ('engine-stroke.cpp', 'stroke-filter.cpp', 'stroke-filter-test.cpp'):
        check(source in target.group(1).split(), f'native source missing from build entry: {source}')
    check('add_test(NAME stroke-filter-contract COMMAND engine-test --stroke)' in cmake,
          'native stroke test entry missing')
    # Verify only names introduced for this feature, not all preexisting Android references.
    new_strings = {node.attrib['name'] for resource in (
        'strings_stroke_ui.xml', 'strings_stroke_config.xml'
    ) for node in ET.fromstring(read('app/src/main/res/values/' + resource)) if node.tag == 'string'}
    for filename in (ROOT / 'app/src').rglob('*.kt'):
        for name in re.findall(r'R\.string\.((?:stroke_|text_keyboard_layout_candidate_filter)\w+)', read(filename)):
            check(name in new_strings, f'missing new string {name} in {filename}')
    subprocess.run([sys.executable, 'tools/stroke-data/generate.py', '--check'], cwd=ROOT, check=True)
    print(f'PASS: {xml_count} XML parsed; Python AST/JSON/resources; package/authorities; git whitespace; reproducible data')
    print('NOT RUN: Gradle/Kotlin/C++ compilation, JVM/native/Android tests, APK manifest/signature/install verification')


if __name__ == '__main__':
    main()
