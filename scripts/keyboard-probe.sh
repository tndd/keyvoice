#!/usr/bin/env bash
set -euo pipefail
# 試用版をインストール済みのエミュレーターで実行。終了時に既定IMEを戻す。
serial=$(adb get-serialno 2>/dev/null || true)
if [[ $serial != emulator-* ]]; then
    echo "エミュレーターが1台だけ接続されている必要があります（複数接続時は ANDROID_SERIAL=emulator-XXXX を指定してください）" >&2
    exit 2
fi
package=com.keyvoice.ime.trial
ime=$package/com.keyvoice.ime.ime.KeyVoiceImeService
previous=$(adb shell settings get secure default_input_method | tr -d '\r')
enabled=$(adb shell ime list -s)
restore() {
    if [[ -n "$previous" && "$previous" != "null" ]]; then
        adb shell ime set "$previous" || true
    fi
    if ! grep -Fqx "$ime" <<< "$enabled"; then adb shell ime disable "$ime" || true; fi
}
trap restore EXIT
adb shell ime enable "$ime"
capture=false
if [[ ${1:-gestures} == gestures ]]; then capture=true; fi
set +e
result=$(adb shell am instrument -w -e probe true -e capture "$capture" -e class "com.keyvoice.ime.KeyboardProbeTest#${1:-gestures}" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" 2>&1)
status=$?
set -e
echo "$result"
if [[ $status -ne 0 ]] || ! grep -q 'OK (1 test)' <<< "$result"; then
    if [[ $capture == true ]]; then
        adb exec-out run-as "$package" cat cache/keyboard-probe.png > "${TMPDIR:-/tmp}/keyboard-probe.png" 2>/dev/null || rm -f "${TMPDIR:-/tmp}/keyboard-probe.png"
    fi
    exit 1
fi
