#!/usr/bin/env bash
# One-time upload key for Play + sideload APKs. Keep the .jks and passwords safe.
set -euo pipefail
cd "$(dirname "$0")/.."

OUT="${1:-upload-keystore.jks}"
if [[ -f "$OUT" ]]; then
  echo "Already exists: $OUT" >&2
  exit 1
fi

keytool -genkeypair \
  -keystore "$OUT" \
  -alias miaoshi \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -dname "CN=喵时, OU=Mokietales, O=Mokietales, L=Unknown, ST=Unknown, C=CN"

echo
echo "Created $OUT"
echo "Next: copy keystore.properties.example → keystore.properties and set storeFile/passwords."
echo "Then: ./gradlew :app:assembleRelease :app:bundleRelease"
