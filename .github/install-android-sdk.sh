#!/usr/bin/env bash
set -euo pipefail

sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
sdkmanager_bin="$(command -v sdkmanager || true)"
if [ -z "$sdkmanager_bin" ] && [ -n "$sdk_root" ]; then
  sdkmanager_bin="$(find "$sdk_root" -type f \( -name sdkmanager -o -name sdkmanager.bat \) | head -n 1)"
fi
if [ -z "$sdkmanager_bin" ]; then
  echo "sdkmanager was not found on PATH or under ${sdk_root:-the Android SDK root}" >&2
  exit 1
fi

"$sdkmanager_bin" "platforms;android-35" "build-tools;35.0.0"
