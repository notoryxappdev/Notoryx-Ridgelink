#!/usr/bin/env bash
# Use an optional preview keystore secret when every preview secret is set.
# Otherwise leave PREVIEW_KEYSTORE unset so Gradle uses the committed public key.
set -euo pipefail

if [ -n "${PREVIEW_KEYSTORE_BASE64:-}" ] && [ -n "${PREVIEW_KEYSTORE_PASSWORD:-}" ] && [ -n "${PREVIEW_KEY_ALIAS:-}" ] && [ -n "${PREVIEW_KEY_PASSWORD:-}" ]; then
  dest="${RUNNER_TEMP:-/tmp}/ridgelink-preview.keystore"
  printf '%s' "$PREVIEW_KEYSTORE_BASE64" | base64 -d > "$dest"
  {
    echo "PREVIEW_KEYSTORE=$dest"
    echo "PREVIEW_KEY_FROM_SECRET=true"
  } >> "${GITHUB_ENV:-/dev/null}"
  echo "Using the optional preview keystore secret."
else
  echo "PREVIEW_KEY_FROM_SECRET=false" >> "${GITHUB_ENV:-/dev/null}"
  echo "Using the committed public preview keystore for app.ridgelink.debug."
fi
