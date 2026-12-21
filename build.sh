#!/bin/bash
set -e
cd "$(dirname "$0")"
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
FW=/usr/share/android-framework-res/framework-res.apk
VER=${VER:-0.1.0}
[ -d native/lib ] && [ -d assets/models ] || { echo "speech assets missing: run ./scripts/fetch_speech_assets.sh first" >&2; exit 1; }
rm -rf build && mkdir -p build/gen build/classes build/stubs
# resources + manifest + assets (models stored uncompressed so first-run copy is fast)
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -A assets -I "$FW" -F build/res.apk \
  --min-sdk-version 30 --target-sdk-version 34 --version-code ${VC:-1} --version-name "$VER" -0 arsc -0 onnx
# compile-only stubs for newer framework classes (not packaged)
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR" -d build/stubs $(find stubs -name '*.java')
javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" -classpath build/stubs -d build/classes \
  $(find src build/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output=build/classes.dex build/classes
cp build/res.apk build/unsigned.apk
(cd build && zip -q unsigned.apk classes.dex)
(cd native && zip -q -r ../build/unsigned.apk lib)
zipalign -p -f 4 build/unsigned.apk build/aligned.apk
# signing: the key and its password come from the environment, never from this file
#   KEYSTORE=~/keys/release.jks KS_PASS=... [KEY_PASS=...] [KEY_ALIAS=freefall] ./build.sh
# without KEYSTORE a local development key is created (APKs signed with it can't update a release install)
if [ -z "${KEYSTORE:-}" ]; then
  KEYSTORE=dev.jks; KS_PASS=${KS_PASS:-android}; KEY_ALIAS=${KEY_ALIAS:-dev}
  [ -f "$KEYSTORE" ] || keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Freefall dev" >/dev/null 2>&1
  echo "warning: KEYSTORE not set, signing with development key $KEYSTORE" >&2
fi
[ -f "$KEYSTORE" ] || { echo "keystore not found: $KEYSTORE" >&2; exit 1; }
[ -n "${KS_PASS:-}" ] || { echo "set KS_PASS to the keystore password" >&2; exit 1; }
export KS_PASS KEY_PASS="${KEY_PASS:-$KS_PASS}"
apksigner sign --ks "$KEYSTORE" --ks-pass env:KS_PASS --key-pass env:KEY_PASS --ks-key-alias "${KEY_ALIAS:-freefall}" \
  --out build/Freefall.apk build/aligned.apk
apksigner verify build/Freefall.apk && echo "signature OK"
ls -la build/Freefall.apk
