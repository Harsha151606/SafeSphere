#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
adb -s emulator-5554 emu avd name | grep '^QA'
adb -s emulator-5556 emu avd name | grep '^Gateway'
for device in emulator-5554 emulator-5556; do
    adb -s "$device" install -r -t android/app/build/outputs/apk/debug/app-debug.apk
    adb -s "$device" install -r -t android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb -s "$device" shell svc bluetooth enable
    adb -s "$device" shell input keyevent KEYCODE_WAKEUP
    adb -s "$device" shell wm dismiss-keyguard
done
drill() {
    adb -s "$1" shell am instrument -w -e role "$2" -e class com.safesphere.app.RadioDrill com.safesphere.app.test/androidx.test.runner.AndroidJUnitRunner
}
logs="$(mktemp -d)"
echo "Test logs in $logs"
drill emulator-5556 gateway > "$logs/gateway" &
gateway=$!
sleep 7
drill emulator-5554 origin > "$logs/origin"
cat "$logs/origin"
wait "$gateway"
cat "$logs/gateway"
grep -q 'OK (1 test)' "$logs/origin" && grep -q 'OK (1 test)' "$logs/gateway"
