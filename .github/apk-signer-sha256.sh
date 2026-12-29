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
if [ -n "$sdk_root" ] && [ -d "$sdk_root/build-tools" ]; then
  apksigner="$(find "$sdk_root/build-tools" -type f -name apksigner | sort | tail -n 1 || true)"
fi
if [ -z "$apksigner" ]; then
  apksigner="$(command -v apksigner || true)"
fi
if [ -z "$apksigner" ]; then
  echo "apksigner was not found" >&2
  exit 1
fi

fingerprint="$("$apksigner" verify --print-certs "$apk" | awk -F': ' '/SHA-256 digest:/{print $2; exit}')"
if [ -z "$fingerprint" ]; then
  echo "No signer certificate SHA-256 digest was found in $apk" >&2
  exit 1
fi
printf '%s\n' "$fingerprint"
