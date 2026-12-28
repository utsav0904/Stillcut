#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"

if (( $# > 1 )) || [[ ${1:-} == --help || ${1:-} == -h ]]; then
    printf 'Usage: %s [device-serial]\n' "$0"
    if (( $# > 1 )); then exit 2; fi
    exit 0
fi

if [[ -z ${JAVA_HOME:-} && -x /usr/lib/jvm/java-17-openjdk/bin/java ]]; then
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
fi

apk=app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug
[[ -s "$apk" ]] || { printf 'Missing APK: %s\n' "$apk" >&2; exit 1; }
printf 'Built %s/%s\n' "$PWD" "$apk"

sdk=""
if [[ -f local.properties ]]; then
    sdk=$(sed -n 's/^sdk\.dir=//p' local.properties)
fi
sdk=${sdk:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}}
adb_cmd="$sdk/platform-tools/adb"
if [[ ! -x "$adb_cmd" ]]; then
    adb_cmd=$(command -v adb) || { printf 'Install Android SDK Platform-Tools to use adb.\n' >&2; exit 1; }
fi

target=()
if [[ -n ${1:-} ]]; then target=(-s "$1"); fi
if ! "$adb_cmd" "${target[@]}" get-state >/dev/null; then
    "$adb_cmd" devices
    printf 'Connect and authorize a device. For multiple devices, run %s <device-serial>.\n' "$0" >&2
    exit 1
fi

"$adb_cmd" "${target[@]}" install -r "$apk"
printf 'Installed Debug Stillcut (dev.stillcut.debug).\n'
