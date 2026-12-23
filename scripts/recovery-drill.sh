#!/usr/bin/env bash
set -euo pipefail
export ANDROID_SERIAL=emulator-5554
adb emu avd name | grep -q '^QA'
drill() {
    echo "Running $1"
    adb shell am instrument -w -e phase "$1" -e class com.safesphere.app.RecoveryDrill com.safesphere.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$output"
    grep -q 'OK (1 test)' "$output"
}
restore_network() {
    adb shell svc wifi enable
    adb shell svc data enable
}
output="$(mktemp)"
if [[ "${1:-}" == "sms" ]]; then
    adb -s emulator-5556 emu avd name | grep -q '^Gateway'
    adb shell pm grant com.safesphere.app android.permission.SEND_SMS
    drill sms
    exit
fi
drill prepare
trap restore_network EXIT
adb shell svc data disable
adb shell svc wifi disable
sleep 3
drill save
adb shell am force-stop com.safesphere.app
drill restore
restore_network
sleep 4
drill verify
