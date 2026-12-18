#!/usr/bin/env bash
# Build on an ARM phone in Termux/proot Ubuntu, where the official SDK tools are x86-64.
# Points build.sh at ARM-native aapt2/zipalign and keeps the Java-based d8/apksigner.
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$(cd "$(dirname "$0")/.." && pwd)/sdk"

BT="$ANDROID_HOME/build-tools/34.0.0"
mkdir -p "$BT"
for f in aapt2 zipalign; do
  cp -f "/usr/lib/android-sdk/build-tools/debian/$f" "$BT/$f"
done
for f in d8 apksigner core-lambda-stubs.jar; do
  cp -f "/opt/android-sdk/build-tools/34.0.0/$f" "$BT/$f"
done
cp -rf "/opt/android-sdk/build-tools/34.0.0/lib" "$BT/lib"
mkdir -p "$ANDROID_HOME/platforms"
ln -sfn /opt/android-sdk/platforms/android-34 "$ANDROID_HOME/platforms/android-34"

./build.sh
echo "Built. Install with: adb connect 192.168.0.233:5555 && adb install -r FreeMyTV.apk"
