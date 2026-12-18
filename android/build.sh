#!/usr/bin/env bash
# Builds android/dist/hemmet.apk without Gradle, using the Ubuntu android-sdk packages:
#   sudo apt-get install android-sdk android-sdk-platform-23 apksigner zipalign
set -euo pipefail
cd "$(dirname "$0")"

VERSION_CODE=${VERSION_CODE:-1}
VERSION_NAME=${VERSION_NAME:-1.0}
SDK=${ANDROID_HOME:-/usr/lib/android-sdk}
BT=$(ls -d "$SDK"/build-tools/[0-9]* | sort -V | tail -1)
JAR=$SDK/platforms/android-23/android.jar
KS=${HEMMET_KEYSTORE:-hemmet.keystore}
# The password lives next to the key (hemmet.keystore.pass), never in the repo.
PASSFILE=${KS}.pass
if [ ! -f "$KS" ] && [ ! -f "$PASSFILE" ]; then head -c 18 /dev/urandom | base64 | tr -d '/+=' > "$PASSFILE"; fi
KSPASS=${HEMMET_KS_PASS:-$(cat "$PASSFILE" 2>/dev/null || echo hemmet-home)}

rm -rf build && mkdir -p build/gen build/obj dist

if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass "$KSPASS" -keypass "$KSPASS" \
    -alias hemmet -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Hemmet" >/dev/null 2>&1
fi

"$BT"/aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$JAR" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -F build/app.unaligned.apk

javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" \
  -d build/obj $(find src build/gen -name '*.java')

"$BT"/dx --dex --min-sdk-version=26 --output=build/classes.dex build/obj
(cd build && "$BT"/aapt add -k app.unaligned.apk classes.dex >/dev/null)
"$BT"/zipalign -f -p 4 build/app.unaligned.apk build/app.aligned.apk
"$BT"/apksigner sign --ks "$KS" --ks-pass "pass:$KSPASS" --ks-key-alias hemmet \
  --out dist/hemmet.apk build/app.aligned.apk
"$BT"/apksigner verify dist/hemmet.apk
echo "Built dist/hemmet.apk ($(du -h dist/hemmet.apk | cut -f1))"
