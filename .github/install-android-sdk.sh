#!/usr/bin/env bash
set -euo pipefail

sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
sdk_root_unix="${sdk_root//\\//}"

find_sdkmanager() {
  local root="$1"
  local match=""
  if [ -z "$root" ] || [ ! -d "$root" ]; then
    return 0
  fi
  match="$(find "$root" -type f \( -name sdkmanager -o -name sdkmanager.bat \) 2>/dev/null | head -n 1 || true)"
  if [ -z "$match" ]; then
    local candidate
    for candidate in \
      "$root/cmdline-tools/latest/bin/sdkmanager" \
      "$root/cmdline-tools/latest/bin/sdkmanager.bat" \
      "$root"/cmdline-tools/*/bin/sdkmanager \
      "$root"/cmdline-tools/*/bin/sdkmanager.bat
    do
      if [ -f "$candidate" ]; then
        match="$candidate"
        break
      fi
    done
  fi
  printf '%s' "$match"
}

sdkmanager_bin="$(command -v sdkmanager || true)"
if [ -z "$sdkmanager_bin" ]; then
  sdkmanager_bin="$(find_sdkmanager "$sdk_root")"
fi
if [ -z "$sdkmanager_bin" ]; then
  sdkmanager_bin="$(find_sdkmanager "$sdk_root_unix")"
fi
if [ -z "$sdkmanager_bin" ]; then
  echo "sdkmanager was not found on PATH or under ${sdk_root:-the Android SDK root}" >&2
  ls -la "$sdk_root_unix/cmdline-tools" >&2 || true
  exit 1
fi

echo "Using $sdkmanager_bin"
case "$sdkmanager_bin" in
  *.bat)
    cmd.exe //c "\"${sdkmanager_bin}\" \"platforms;android-35\" \"build-tools;35.0.0\""
    ;;
  *)
    "$sdkmanager_bin" "platforms;android-35" "build-tools;35.0.0"
    ;;
esac
