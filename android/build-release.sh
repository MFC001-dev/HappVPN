#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
: "${ANDROID_HOME:?Set ANDROID_HOME to Android SDK 35}"
: "${HAPP_KEYSTORE_PASSWORD:?Set the existing keystore password}"
: "${HAPP_KEY_PASSWORD:?Set the existing key password}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"

if [[ -z "${HAPP_KEYSTORE_FILE:-}" && ! -f "$ROOT/keystore/happ.jks" ]]; then
  echo "Set HAPP_KEYSTORE_FILE to the existing HappVPN signing keystore; do not generate a replacement." >&2
  exit 2
fi

# Xray needs geoip.dat / geosite.dat at runtime; BoxService copies them from APK assets.
GEODATA_DIR="$ROOT/app/src/main/assets/xray"
for geofile in geoip.dat geosite.dat; do
  if [[ ! -s "$GEODATA_DIR/$geofile" ]]; then
    echo "Missing Xray geodata file: $GEODATA_DIR/$geofile" >&2
    echo "Download it from https://github.com/Loyalsoldier/v2ray-rules-dat (or v2fly/geoip + v2fly/geosite releases)" >&2
    echo "and place it under app/src/main/assets/xray/ before building." >&2
    exit 3
  fi
done

cd "$ROOT"
./gradlew --no-daemon --max-workers=1 testReleaseUnitTest "$@"
exec ./gradlew --no-daemon --max-workers=1 assembleRelease "$@"
