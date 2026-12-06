#!/usr/bin/env bash
set -euo pipefail

adb="$ANDROID_HOME/platform-tools/adb"
emulator="$ANDROID_HOME/emulator/emulator"
"$emulator" -avd halo-preview -port 5554 -no-window -no-snapshot -no-boot-anim \
  -no-audio -no-snapshot-save -gpu swiftshader_indirect -memory 2048 > "$RUNNER_TEMP/halo-emulator.log" 2>&1 &
emu_pid=$!
trap 'kill "$emu_pid" 2>/dev/null || true' EXIT

timeout 240 "$adb" wait-for-device
for _ in {1..120}; do
  if [[ "$("$adb" shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]; then break; fi
  kill -0 "$emu_pid" || { tail -n 100 "$RUNNER_TEMP/halo-emulator.log"; exit 1; }
  sleep 2
done
[[ "$("$adb" shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
[[ "$("$adb" shell getprop ro.build.version.sdk | tr -d '\r')" == "$EXPECTED_API" ]]
pages=$("$adb" shell getconf PAGE_SIZE | tr -d '\r')
if [[ "$EXPECTED_PAGES" != 0 ]]; then [[ "$pages" == "$EXPECTED_PAGES" ]]; fi
echo "Emulator ready: Android API $EXPECTED_API, page size $pages bytes"
"$adb" shell input keyevent 82

check_apk() {
  local name=$1 package=$2 launcher=$3 apk="$RUNNER_TEMP/halo-preview/$1.apk"
  echo "::group::Install and launch $name ($package)"
  "$adb" install -g "$apk" | tr -d '\r' | grep -Fx Success
  "$adb" shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c "$launcher" -p "$package" | grep -F "$package/app.halo.vpn.MainActivity"
  "$adb" shell am start -W -n "$package/app.halo.vpn.MainActivity" | tr -d '\r' | grep -Fx 'Status: ok'
  for _ in {1..3}; do
    sleep 2
    "$adb" shell pidof "$package" | grep -Eq '[0-9]'
  done
  "$adb" shell am force-stop "$package"
  echo "::endgroup::"
}
if [[ "$FLAVOR" == Android || "$FLAVOR" == both ]]; then
  check_apk phone app.halo.vpn android.intent.category.LAUNCHER
fi
if [[ "$FLAVOR" == TV || "$FLAVOR" == both ]]; then
  check_apk tv app.halo.vpn.tv android.intent.category.LEANBACK_LAUNCHER
fi
