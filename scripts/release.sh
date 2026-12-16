#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

die() {
    printf '%s\n' "$*" >&2
    exit 1
}

confirm() {
    local answer
    while true; do
        read -r -p "$1 [Y/n] " answer || die "Input closed. Stopping."
        case "$answer" in
            ''|[Yy]|[Yy][Ee][Ss]) return 0 ;;
            [Nn]|[Nn][Oo]) return 1 ;;
            *) printf 'Enter Y or n.\n' ;;
        esac
    done
}

gradle_file=app/build.gradle.kts
version=$(sed -nE 's/^[[:space:]]*versionName = "([0-9]+\.[0-9]+\.[0-9]+)"$/\1/p' "$gradle_file")
version_code=$(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+)$/\1/p' "$gradle_file")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$version_code" =~ ^[0-9]+$ ]] ||
    die "Couldn’t read the release version from $gradle_file."

export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
if [[ -z ${JAVA_HOME:-} && -x /usr/lib/jvm/java-17-openjdk/bin/java ]]; then
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
fi
adb_cmd="$ANDROID_HOME/platform-tools/adb"
release_dir=$(realpath -m -- "${STILLCUT_RELEASE_DIR:-$HOME/Downloads/Stillcut}")
apk="$release_dir/Stillcut-$version.apk"
repo=utsav0904/Stillcut
branch=$(git branch --show-current)
printf 'Stillcut v%s (version code %s) on %s\n' "$version" "$version_code" "${branch:-detached HEAD}"

if confirm "Run unit tests and lint?"; then
    ./gradlew testDebugUnitTest lintDebug
fi

if confirm "Run Android tests on the connected test device(s)?"; then
    "$adb_cmd" devices
    if "$adb_cmd" devices | awk 'NR > 1 && $2 == "device" { found = 1 } END { exit !found }'; then
        ./gradlew connectedDebugAndroidTest
    else
        printf 'No test device connected. Skipping Android tests.\n'
    fi
fi

git status --short
if [[ -n $(git status --porcelain) ]] && confirm "Stage all changes shown by Git and create a local commit?"; then
    [[ -n "$branch" ]] || die "Switch to a named branch before committing."
    if [[ "$branch" == main ]]; then
        read -r -p "New feature branch [feature/v$version] " branch
        branch="${branch:-feature/v$version}"
        [[ "$branch" != main ]] || die "Choose a feature branch name."
        git switch -c "$branch"
    fi
    read -r -p "Commit message [Prepare Stillcut v$version] " message
    git add -A
    git diff --cached --check
    git commit -m "${message:-Prepare Stillcut v$version}"
fi

built=false
built_commit=
if confirm "Build the local APK and copy it to $apk?"; then
    if [[ -e "$apk" ]] && ! confirm "Replace the existing APK at $apk?"; then
        printf 'Skipping APK build and copy.\n'
    else
        if [[ -z $(git status --porcelain) ]]; then
            built_commit=$(git rev-parse HEAD)
        fi
        ./gradlew assembleLocal
        if [[ "$(git rev-parse HEAD)" != "$built_commit" || -n $(git status --porcelain) ]]; then
            built_commit=
        fi
        mkdir -p -- "$release_dir"
        cp -- app/build/outputs/apk/local/app-local.apk "$apk"
        built=true
        printf 'APK saved at %s\n' "$apk"
    fi
fi

if "$built" && confirm "Verify the APK signature and version?"; then
    build_tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | while IFS= read -r dir; do
        if [[ -x "$dir/apksigner" && -x "$dir/aapt" ]]; then printf '%s\n' "$dir"; fi
    done | tail -n 1)
    [[ -n "$build_tools" ]] || die "Install Android SDK Build Tools to verify the APK."
    "$build_tools/apksigner" verify --verbose "$apk"
    badging=$("$build_tools/aapt" dump badging "$apk")
    [[ "$badging" == *"package: name='dev.stillcut' versionCode='$version_code' versionName='$version'"* ]] ||
        die "APK package or version did not match the Gradle configuration."
    printf 'Verified Stillcut v%s (version code %s)\n' "$version" "$version_code"
fi

if "$built" && confirm "Install the APK on your connected device?"; then
    "$adb_cmd" install -r "$apk"
fi

if confirm "Show GitHub commands to run manually?"; then
    if [[ -n "$branch" && "$branch" != main ]]; then
        printf '\nPush the committed branch and open its PR\n\n'
        printf 'git push -u origin %q\n' "$branch"
        printf 'gh pr create --repo %q --base main --head %q --fill\n' "$repo" "$branch"
    fi
    if [[ -n "$built_commit" ]]; then
        printf '\nAfter merging the PR, run these commands from the project directory to publish the APK\n\n'
        printf 'git fetch origin main &&\n'
        printf 'git diff --exit-code %q origin/main -- &&\n' "$built_commit"
        printf 'gh release create %q %q --repo %q --target "$(git rev-parse origin/main)" --generate-notes\n' \
            "v$version" "$apk" "$repo"
    else
        printf '\nRun this script from a clean checkout of the merged commit to prepare the publish command for that APK.\n'
    fi
fi
