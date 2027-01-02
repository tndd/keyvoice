#!/usr/bin/env bash
# 端末の試験を流す。端末を2台渡すと、キーボードを操作する試験とそれ以外に分けて同時に流す。
#   scripts/device-tests.sh emulator-5554 emulator-5556
# 1台目には、音声の試験に使う files/speech.pcm と TinyASR を入れておく（なければ音声の試験だけ失敗する）。
# 正解率の測定も流すときは、MODEL_EVAL=true を付ける。
set -uo pipefail
cd "$(dirname "$0")/.."
if [[ $# -lt 1 || $# -gt 2 ]]; then
    echo "使い方: $0 <端末> [2台目の端末]" >&2
    exit 2
fi
adb=${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb
app=com.keyvoice.ime.trial
runner=$app.test/androidx.test.runner.AndroidJUnitRunner
# 画面とキーボードを占有する試験。
keyboard=com.keyvoice.ime.KeyboardProbeTest,com.keyvoice.ime.TestPadProbeTest
apk=app/build/outputs/apk
logs=$(mktemp -d)

./gradlew -q -PkeyvoiceTrial :app:assembleDebug :app:assembleDebugAndroidTest || exit 1

run() { # 端末 名前 絞り込み...
    local serial=$1 name=$2 log=$logs/$2.log begin=$SECONDS ime
    shift 2
    # 起動直後の高負荷で出る「応答していません」が画面を覆うと、操作の試験がすべて失敗する。
    "$adb" -s "$serial" shell 'settings put global hide_error_dialogs 1; am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS' >/dev/null
    sleep 2
    if "$adb" -s "$serial" shell dumpsys window | grep mCurrentFocus | grep -q 'Not Responding'; then
        echo "失敗 $name: $serial の画面を警告が覆っている。閉じてからやり直す"
        return 1
    fi
    ime=$("$adb" -s "$serial" shell settings get secure default_input_method | tr -d '\r')
    "$adb" -s "$serial" install -r -t "$apk/debug/app-debug.apk" >/dev/null &&
        "$adb" -s "$serial" install -r -t "$apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null || return 1
    "$adb" -s "$serial" shell am instrument -w -e probe true -e dictation true \
        -e modelEval "${MODEL_EVAL:-false}" "$@" "$runner" >"$log" 2>&1
    [[ $ime == */* ]] && "$adb" -s "$serial" shell ime set "$ime" >/dev/null
    # instrument は試験が失敗しても 0 で終わるので、結果の行で判定する。
    if grep -qE '^OK \([1-9]' "$log"; then
        echo "成功 $name $(grep -oE '^OK .*' "$log") $((SECONDS - begin))秒"
    else
        echo "失敗 $name $((SECONDS - begin))秒"
        grep -E '^[0-9]+\) |^(java|kotlin|androidx)\.|Process crashed|FAILED' "$log" | head -40
        echo "詳細 $log"
        return 1
    fi
}

failed=0
if [[ $# == 1 ]]; then
    run "$1" 全部 || failed=1
else
    run "$1" キーボード -e class "$keyboard" &
    first=$!
    run "$2" その他 -e notClass "$keyboard" &
    second=$!
    wait $first || failed=1
    wait $second || failed=1
fi
exit $failed
