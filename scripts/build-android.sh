#!/usr/bin/env bash
# Build a signed arm64 APK and (optionally) install it: scripts/build-android.sh [--install]
set -euo pipefail
cd "$(dirname "$0")/.."
. ./android-env.sh
npx tauri android build --apk --target aarch64
KS=${KEYSTORE:-$HOME/.android/lepton-local.keystore}
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias lepton \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Lepton-GetThermal local"
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | tail -1)
OUT=src-tauri/gen/android/app/build/outputs/apk/universal/release
VER=$(node -p "require('./package.json').version")
APK=$OUT/Lepton-GetThermal_${VER}_arm64.apk
"$BT/zipalign" -f -p 4 "$OUT/app-universal-release-unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --out "$APK" "$OUT/aligned.apk"
echo "APK: $APK"
[ "${1:-}" = "--install" ] && adb ${ADB_SERIAL:+-s "$ADB_SERIAL"} install -r "$APK"
