#!/usr/bin/env bash
set -euo pipefail
# 試用版アプリのデータ（zenz モデル等）を保持したままエミュレーター上で計装テストを実行する。
# 使い方: scripts/keyboard-probe.sh [--install] [gestures|latency|integration|all]
# all は integration と gestures。latency は試用版のモデル管理から zenz を一度導入後、--install latency で個別に計測する。

usage() {
    echo "使い方: $0 [--install] [gestures|latency|integration|all]" >&2
    exit 2
}

install_apks=false
mode=""
for arg in "$@"; do
    case "$arg" in
        --install) install_apks=true ;;
        gestures|latency|integration|all)
            [[ -z "$mode" ]] || usage
            mode="$arg"
            ;;
        -h|--help) usage ;;
        *) usage ;;
    esac
done
mode="${mode:-gestures}"

if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
    export ANDROID_HOME="$HOME/Library/Android/sdk"
fi
if ! command -v adb >/dev/null 2>&1 && [[ -n "${ANDROID_HOME:-}" && -x "$ANDROID_HOME/platform-tools/adb" ]]; then
    export PATH="$ANDROID_HOME/platform-tools:$PATH"
fi

serial=$(adb get-serialno 2>/dev/null || true)
if [[ $serial != emulator-* ]]; then
    echo "エミュレーターが1台だけ接続されている必要があります（複数接続時は ANDROID_SERIAL=emulator-XXXX を指定してください）" >&2
    exit 2
fi

repo_root=$(cd "$(dirname "$0")/.." && pwd)
package=com.keyvoice.ime.trial
ime=$package/com.keyvoice.ime.ime.KeyVoiceImeService
runner=$package.test/androidx.test.runner.AndroidJUnitRunner

if [[ $install_apks == true ]]; then
    # connectedDebugAndroidTest と異なりアンインストールしないため、files/models 等のデータを保持できる。
    (cd "$repo_root" && ./gradlew -PkeyvoiceTrial :app:assembleDebug :app:assembleDebugAndroidTest)
    adb install -r -t "$repo_root/app/build/outputs/apk/debug/app-debug.apk"
    adb install -r -t "$repo_root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
fi

run_instrument() {
    local target=$1
    local capture=$2
    shift 2
    local result status
    set +e
    result=$(adb shell am instrument -w "$@" -e class "$target" "$runner" 2>&1)
    status=$?
    set -e
    echo "$result"
    if [[ $status -ne 0 ]] || ! grep -Eq '^OK \([0-9]+ tests?\)' <<< "$result" || grep -q 'FAILURES!!!' <<< "$result"; then
        if [[ $capture == true ]]; then
            adb exec-out run-as "$package" cat cache/keyboard-probe.png > "${TMPDIR:-/tmp}/keyboard-probe.png" 2>/dev/null || rm -f "${TMPDIR:-/tmp}/keyboard-probe.png"
        fi
        return 1
    fi
}

needs_ime=false
if [[ $mode == gestures || $mode == latency || $mode == all ]]; then
    needs_ime=true
fi

if [[ $needs_ime == true ]]; then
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
fi

case "$mode" in
    integration)
        run_instrument "com.keyvoice.ime.EditorIntegrationTest" false
        ;;
    gestures)
        run_instrument "com.keyvoice.ime.KeyboardProbeTest#gestures,com.keyvoice.ime.KeyboardProbeTest#overlappingTaps,com.keyvoice.ime.KeyboardProbeTest#gapTaps,com.keyvoice.ime.KeyboardProbeTest#tapsThroughGuide" true -e probe true -e capture true
        ;;
    latency)
        run_instrument "com.keyvoice.ime.KeyboardProbeTest#latency,com.keyvoice.ime.KeyboardProbeTest#longInput" false -e probe true -e capture false
        ;;
    all)
        run_instrument "com.keyvoice.ime.EditorIntegrationTest" false
        run_instrument "com.keyvoice.ime.KeyboardProbeTest#gestures,com.keyvoice.ime.KeyboardProbeTest#overlappingTaps,com.keyvoice.ime.KeyboardProbeTest#gapTaps,com.keyvoice.ime.KeyboardProbeTest#tapsThroughGuide" true -e probe true -e capture true
        ;;
esac
