#!/usr/bin/env bash
# Fail unless a preview APK is signed with the expected public preview certificate.
set -euo pipefail

apk="${1:-}"
root="$(cd "$(dirname "$0")/.." && pwd)"
expected="$(tr -d '[:space:]' < "$root/preview/FINGERPRINT.txt")"
actual="$(bash "$root/.github/apk-signer-sha256.sh" "$apk")"

echo "Preview APK signer SHA-256: $actual"
if [ "${PREVIEW_KEY_FROM_SECRET:-false}" = "true" ]; then
  echo "Optional preview keystore secret is set. Skipping the committed fingerprint match."
  exit 0
fi
if [ "$actual" != "$expected" ]; then
  echo "Preview APK signer $actual does not match committed fingerprint $expected" >&2
  exit 1
fi
echo "Preview APK signer matches the committed public preview key."
