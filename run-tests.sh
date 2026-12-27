#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
PLATFORM_JAR="$SDK/platforms/android-35/android.jar"
TEST_OBJ="$PROJECT_DIR/build/test-obj"

rm -rf "$TEST_OBJ"
mkdir -p "$TEST_OBJ"

javac --release 17 \
  -cp "$PLATFORM_JAR" \
  -d "$TEST_OBJ" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/driver/UsbTransport.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/driver/R82xxTuner.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/driver/Rtl2832Device.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/driver/KnownRtlDevices.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/dsp/FastFft.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/dsp/SdrDemodulator.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/DecodedTextMessage.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/RdsDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/AprsDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/PocsagDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/MorseDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/SstvDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/WefaxDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/AptDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/LrptConstellationMonitor.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/decoders/UtilityMeterDecoder.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/model/DemodMode.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/model/PresetChannel.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/model/PresetBank.java" \
  "$PROJECT_DIR/app/src/main/java/com/nooelec/pushtuner/model/AntennaAdvisor.java" \
  "$PROJECT_DIR/app/src/test/java/com/nooelec/pushtuner/SdrUnitTestSuite.java"

java -cp "$TEST_OBJ" com.nooelec.pushtuner.SdrUnitTestSuite
