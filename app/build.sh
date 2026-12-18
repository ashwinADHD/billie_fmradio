#!/usr/bin/env bash
# Reproducible zero-Gradle build for billie FM Radio APK
# Requires: JDK 11+, Android SDK cmdline-tools (platforms;android-35, build-tools;35.0.0)
set -euo pipefail

: "${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT to your Android SDK path}"
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
AJAR="$ANDROID_SDK_ROOT/platforms/android-35/android.jar"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
OUT="$SCRIPT_DIR/build"
KS="${KEYSTORE_PATH:-$SCRIPT_DIR/debug.jks}"
KS_PASS="${KEYSTORE_PASS:-android}"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/res_zip"

"$BT/aapt2" compile --dir "$SCRIPT_DIR/res" -o "$OUT/res_zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" \
  -I "$AJAR" \
  --manifest "$SCRIPT_DIR/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 29 \
  --target-sdk-version 35 \
  --auto-add-overlay \
  "$OUT/res_zip"/*.flat

javac --release 11 -classpath "$AJAR" -d "$OUT/classes" \
  "$OUT/gen/com/billie/fmradio/R.java" \
  "$SCRIPT_DIR/src/com/billie/fmradio/"*.java

"$BT/d8" --lib "$AJAR" --min-api 29 --output "$OUT/dex" $(find "$OUT/classes" -name "*.class")
cp "$OUT/unsigned.apk" "$OUT/with_dex.apk"
(cd "$OUT/dex" && zip -q "$OUT/with_dex.apk" classes.dex)
"$BT/zipalign" -f 4 "$OUT/with_dex.apk" "$OUT/aligned.apk"

if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -alias fmradio -keypass "$KS_PASS" \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=billie FM Radio,O=billie-fm,C=US"
fi

"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$OUT/billie-fm-radio.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/billie-fm-radio.apk"
echo "Built: $OUT/billie-fm-radio.apk"
