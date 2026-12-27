#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="$SDK/build-tools/35.0.0"
PLATFORM_JAR="$SDK/platforms/android-35/android.jar"

BUILD_DIR="$PROJECT_DIR/build"
GEN_DIR="$BUILD_DIR/gen"
OBJ_DIR="$BUILD_DIR/obj"
DEX_DIR="$BUILD_DIR/dex"
RES_ZIP="$BUILD_DIR/res.zip"
DIST_DIR="$PROJECT_DIR/dist"
KEYSTORE="$PROJECT_DIR/nooelec-signing.keystore"

rm -rf "$BUILD_DIR"
mkdir -p "$GEN_DIR" "$OBJ_DIR" "$DEX_DIR" "$DIST_DIR"

echo "[1/6] Compiling Android resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/app/src/main/res" -o "$RES_ZIP"

echo "[2/6] Linking resources and generating R.java..."
"$BUILD_TOOLS/aapt2" link \
  -I "$PLATFORM_JAR" \
  --manifest "$PROJECT_DIR/app/src/main/AndroidManifest.xml" \
  --java "$GEN_DIR" \
  -o "$BUILD_DIR/app-unaligned.apk" \
  "$RES_ZIP"

echo "[3/6] Compiling Java sources (target bytecode 17)..."
mapfile -t JAVA_FILES < <(find "$PROJECT_DIR/app/src/main/java" "$GEN_DIR" -name "*.java")
javac --release 17 \
  -cp "$PLATFORM_JAR" \
  -d "$OBJ_DIR" \
  "${JAVA_FILES[@]}"

echo "[4/6] Converting bytecode to Android DEX with d8 (minApi 26)..."
mapfile -t CLASS_FILES < <(find "$OBJ_DIR" -name "*.class")
"$BUILD_TOOLS/d8" \
  --min-api 26 \
  --lib "$PLATFORM_JAR" \
  --output "$DEX_DIR" \
  "${CLASS_FILES[@]}"

echo "[5/6] Packaging classes.dex and zipaligning..."
python3 - "$BUILD_DIR/app-unaligned.apk" "$DEX_DIR/classes.dex" <<'PY'
import sys, zipfile
apk_path, dex_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, 'a', compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(dex_path, 'classes.dex')
PY

"$BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/app-unaligned.apk" "$BUILD_DIR/app-aligned.apk"

echo "[6/6] Signing APK with apksigner..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android -keypass android \
    -alias nooelec_tuner \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Nooelec Push Tuner,O=SDR,C=US" >/dev/null 2>&1
fi

OUT_APK="$DIST_DIR/NooelecPushTuner.apk"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias nooelec_tuner \
  --out "$OUT_APK" \
  "$BUILD_DIR/app-aligned.apk"

"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"
echo ""
echo "SUCCESS! Signed APK ready at: $OUT_APK"
ls -lh "$OUT_APK"
