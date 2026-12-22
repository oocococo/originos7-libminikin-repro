#!/usr/bin/env bash
set -euo pipefail

: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK path}"
ANDROID_API="${ANDROID_API:-36}"
BUILD_TOOLS="${BUILD_TOOLS:-36.0.0}"

PLATFORM_JAR="$ANDROID_HOME/platforms/android-${ANDROID_API}/android.jar"
BT="$ANDROID_HOME/build-tools/${BUILD_TOOLS}"
OUT="build"

rm -rf "$OUT"
mkdir -p "$OUT/classes"

javac -cp "$PLATFORM_JAR" -d "$OUT/classes" src/com/repro/boringlayout/MainActivity.java
"$BT/d8" --min-api 29 --output "$OUT" "$OUT/classes/com/repro/boringlayout/MainActivity.class"
"$BT/aapt2" link -I "$PLATFORM_JAR" --manifest AndroidManifest.xml -o "$OUT/unaligned.apk"
(cd "$OUT" && zip -q -j unaligned.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/unaligned.apk" "$OUT/aligned.apk"

KEYSTORE="$OUT/debug.keystore"
keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android -alias androiddebugkey \
  -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1

"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/boring-repro.apk" "$OUT/aligned.apk"

echo "Built: $OUT/boring-repro.apk"
