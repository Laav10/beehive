#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ -f "$project_dir/.env" ]]; then
  set -a
  source "$project_dir/.env"
  set +a
fi

case "${1:-}" in
  build)
    if [[ -z "${ANDROID_SDK_ROOT:-}" && -z "${ANDROID_HOME:-}" ]]; then
      echo "Set ANDROID_SDK_ROOT in .env before building." >&2
      exit 1
    fi
    python3 "$project_dir/setup.py"
    "$project_dir/gradlew" -p "$project_dir" :app:assembleDebug
    ;;
  test)
    if [[ -z "${ANDROID_SDK_ROOT:-}" && -z "${ANDROID_HOME:-}" ]]; then
      echo "Set ANDROID_SDK_ROOT in .env before testing." >&2
      exit 1
    fi
    "$project_dir/gradlew" -p "$project_dir" :app:testDebugUnitTest
    ;;
  install)
    apk="$project_dir/app/build/outputs/apk/debug/app-debug.apk"
    if [[ ! -f "$apk" ]]; then
      echo "Build the debug APK first." >&2
      exit 1
    fi
    if [[ -n "${ADB_SERIAL:-}" ]]; then
      adb -s "$ADB_SERIAL" install -r "$apk"
    else
      adb install -r "$apk"
    fi
    ;;
  *)
    echo "Usage: scripts/android.sh {build|test|install}" >&2
    exit 2
    ;;
esac
