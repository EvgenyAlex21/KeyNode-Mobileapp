#!/usr/bin/env sh
# Gradle bootstrap for KeyNode. Downloads only the pinned official distribution
# and verifies its published SHA-256 before extraction.
set -eu
VERSION="8.14.8"
SHA256="94da89692fc3ca6d2d0ce6bb48548762ea0f1897ba444286f5c7f3759c7af651"
DIST="gradle-${VERSION}-bin.zip"
URL="https://services.gradle.org/distributions/${DIST}"
GH="${GRADLE_USER_HOME:-$HOME/.gradle}"
BASE="$GH/wrapper/dists/keynode-${VERSION}"
INSTALL="$BASE/gradle-${VERSION}"

if [ -x "$INSTALL/bin/gradle" ]; then
  exec "$INSTALL/bin/gradle" "$@"
fi
mkdir -p "$BASE"
ZIP="$BASE/$DIST"
if [ ! -f "$ZIP" ]; then
  if command -v curl >/dev/null 2>&1; then
    curl --fail --location --retry 2 "$URL" --output "$ZIP"
  elif command -v wget >/dev/null 2>&1; then
    wget -O "$ZIP" "$URL"
  else
    echo "curl or wget is required to obtain Gradle $VERSION." >&2
    exit 1
  fi
fi
if command -v sha256sum >/dev/null 2>&1; then
  ACTUAL="$(sha256sum "$ZIP" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
  ACTUAL="$(shasum -a 256 "$ZIP" | awk '{print $1}')"
else
  echo "sha256sum or shasum is required to verify Gradle." >&2
  exit 1
fi
if [ "$ACTUAL" != "$SHA256" ]; then
  rm -f "$ZIP"
  echo "Gradle checksum mismatch; archive removed." >&2
  exit 1
fi
if ! command -v unzip >/dev/null 2>&1; then
  echo "unzip is required to install Gradle." >&2
  exit 1
fi
unzip -q -o "$ZIP" -d "$BASE"
exec "$INSTALL/bin/gradle" "$@"
