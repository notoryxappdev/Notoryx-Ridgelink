#!/usr/bin/env bash
# Print the SHA-256 certificate fingerprint of the first APK signer.
set -euo pipefail

apk="${1:-}"
if [ -z "$apk" ] || [ ! -f "$apk" ]; then
  echo "usage: apk-signer-sha256.sh <apk>" >&2
  exit 1
fi

sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
apksigner=""
if [ -n "$sdk_root" ] && [ -x "$sdk_root/build-tools/35.0.0/apksigner" ]; then
  apksigner="$sdk_root/build-tools/35.0.0/apksigner"
elif [ -n "$sdk_root" ] && [ -d "$sdk_root/build-tools" ]; then
  apksigner="$(find "$sdk_root/build-tools" -type f -name apksigner | sort | tail -n 1 || true)"
fi
if [ -z "$apksigner" ]; then
  apksigner="$(command -v apksigner || true)"
fi
if [ -z "$apksigner" ]; then
  echo "apksigner was not found" >&2
  exit 1
fi

certs="$("$apksigner" verify --print-certs "$apk")"
# apksigner has printed both "Signer #1 certificate SHA-256 digest:" and
# "Signer #1: certificate SHA-256 digest:". Take the 64 hex digits after that label.
fingerprint="$(printf '%s\n' "$certs" | sed -n 's/.*SHA-256 digest:[[:space:]]*//p' | head -n 1 | tr -d '[:space:]' | tr 'A-F' 'a-f')"
if ! printf '%s' "$fingerprint" | grep -Eq '^[0-9a-f]{64}$'; then
  echo "No signer certificate SHA-256 digest was found in $apk" >&2
  printf '%s\n' "$certs" >&2
  exit 1
fi
printf '%s\n' "$fingerprint"
