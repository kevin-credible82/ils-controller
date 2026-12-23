#!/bin/bash
# Manual build (no Gradle): aapt2 + javac + d8 + zipalign + apksigner.
set -euo pipefail
cd "$(dirname "$0")"
TOOLS="$HOME/workspace/tools"
export JAVA_HOME="$TOOLS/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TOOLS/android-sdk/build-tools/34.0.0"
ANDROID_JAR="$TOOLS/android-sdk/platforms/android-34/android.jar"
OUT=build
rm -rf "$OUT" && mkdir -p "$OUT/classes"

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml "$OUT/res.zip" \
  --min-sdk-version 29 --target-sdk-version 34 \
  -o "$OUT/base.apk"

"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_JAR" \
  -d "$OUT/classes" src/com/kevin/ils/controller/MainActivity.java

"$BT/d8" --lib "$ANDROID_JAR" --min-api 29 --output "$OUT" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/base.apk" "$OUT/with-dex.apk"
cd "$OUT" && zip -q with-dex.apk classes.dex && cd ..

"$BT/zipalign" -f 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"

if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android \
  --key-pass pass:android --out ils-controller-debug.apk "$OUT/aligned.apk"

"$BT/apksigner" verify --verbose ils-controller-debug.apk
"$BT/aapt2" dump badging ils-controller-debug.apk | head -5
ls -lh ils-controller-debug.apk
sha256sum ils-controller-debug.apk
