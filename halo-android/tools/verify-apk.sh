#!/usr/bin/env bash
set -euo pipefail

apk="${1:?Usage: verify-apk.sh APK android|tv VERSION VERSION_CODE apk-build-tools llvm-readelf}"
flavor="${2:?Missing flavor}"
version="${3:?Missing version name}"
version_code="${4:?Missing version code}"
tools="${5:?Missing Android build tools}"
readelf="${6:?Missing llvm-readelf}"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

case "$flavor" in
  android) package=app.halo.vpn ;;
  tv) package=app.halo.vpn.tv; version="$version-tv" ;;
  *) echo "Unexpected APK flavor: $flavor" >&2; exit 1 ;;
esac
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/aapt" dump xmltree "$apk" AndroidManifest.xml > "$work/manifest.txt"
if [[ "$flavor" == android ]]; then
  for entry in app.halo.vpn.HaloTile android.service.quicksettings.action.QS_TILE \
      android.permission.BIND_QUICK_SETTINGS_TILE app.halo.vpn.HaloWidget \
      android.appwidget.action.APPWIDGET_UPDATE app.halo.vpn.WidgetToggleActivity; do
    grep -F "$entry" "$work/manifest.txt" >/dev/null || {
      echo "Missing phone quick control: $entry" >&2
      exit 1
    }
  done
fi
grep -Ei 'android:extractNativeLibs.*(0xffffffff|true)' "$work/manifest.txt" >/dev/null || {
  echo "Compressed libraries require android:extractNativeLibs=true" >&2
  exit 1
}
"$tools/aapt" dump badging "$apk" > "$work/badging.txt"
grep -F "package: name='$package' versionCode='$version_code' versionName='$version'" "$work/badging.txt"
grep -Fx "sdkVersion:'29'" "$work/badging.txt"
grep -Fx "targetSdkVersion:'35'" "$work/badging.txt"
grep -E '^launchable-activity:' "$work/badging.txt"
if [[ "$flavor" == tv ]]; then grep -E '^leanback-launchable-activity:' "$work/badging.txt"; fi
if grep -E "^uses-feature(-implied)?: name='android\.(hardware\.(camera|touchscreen)|software\.leanback)" "$work/badging.txt"; then
  echo "APK unexpectedly requires optional input/display hardware" >&2
  exit 1
fi

# Match the installed system choosing one ABI directory; no partial native library sets.
python3 - "$apk" "$work" <<'PYTHON'
import os
import re
import sys
import zipfile

expected_abis = {"armeabi-v7a", "arm64-v8a", "x86_64"}
size = os.path.getsize(sys.argv[1])
if size > 90 * 1024 * 1024:
    raise SystemExit(f"Universal APK exceeds 90 MiB: {size} bytes")
print(f"Universal APK size: {size} bytes")
with zipfile.ZipFile(sys.argv[1]) as apk:
    if apk.testzip():
        raise SystemExit("Corrupt APK ZIP")
    libraries = {abi: set() for abi in expected_abis}
    for entry in apk.infolist():
        match = re.fullmatch(r"lib/([^/]+)/([^/]+\.so)", entry.filename)
        if not match:
            continue
        abi, name = match.groups()
        if abi not in expected_abis or name in libraries[abi] or entry.compress_type != zipfile.ZIP_DEFLATED:
            raise SystemExit(f"Unexpected, duplicated or uncompressed library: {entry.filename}")
        libraries[abi].add(name)
        with open(os.path.join(sys.argv[2], f"{abi}_{name}"), "wb") as file:
            file.write(apk.read(entry))
    baseline = libraries["arm64-v8a"]
    if "libhalo.so" not in baseline or any(libs != baseline for libs in libraries.values()):
        raise SystemExit(f"ABI libraries are incomplete: {libraries}")
PYTHON

for lib in "$work"/*.so; do
  segments=$("$readelf" -lW "$lib" | awk '$1 == "LOAD" {print $NF}')
  [[ -n "$segments" ]] || { echo "No load segments in $lib" >&2; exit 1; }
  while read -r alignment; do
    [[ "$alignment" =~ ^0x[0-9a-fA-F]+$ ]] && (( alignment >= 16384 )) ||
      { echo "Invalid 16 KiB load segment alignment in $lib: $alignment" >&2; exit 1; }
  done <<< "$segments"
done
