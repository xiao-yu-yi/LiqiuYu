#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
BT=$ANDROID_HOME/build-tools/37.0.0
OUT=build
mkdir -p $OUT/stubs $OUT/module-resources/META-INF/xposed
javac --release 17 -cp "$ANDROID_HOME/platforms/android-37.0/android.jar" -d $OUT/stubs $(find stubs -name '*.java')
jar cf $OUT/hidden-stubs.jar -C $OUT/stubs .
cp xposed/* $OUT/module-resources/META-INF/xposed/
args=()
if [[ -n ${AAPT2:-} ]]; then args+=("-Pandroid.aapt2FromMavenOverride=$AAPT2"); fi
"${GRADLE:-gradle}" "${args[@]}" "$@" assembleRelease
KS=${KEYSTORE_PATH:-keystore.jks}
KS_PASS=${KEYSTORE_PASSWORD:-android}
KEY_ALIAS=${KEY_ALIAS:-liqiuyu}
KEY_PASS=${KEY_PASSWORD:-$KS_PASS}
if [[ ! -f $KS ]]; then
  keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KEY_PASS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=LiuqiuYu'
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --ks-key-alias "$KEY_ALIAS" --key-pass "pass:$KEY_PASS" --out $OUT/LiuqiuYu.apk $OUT/outputs/apk/release/*-unsigned.apk
"$BT/apksigner" verify $OUT/LiuqiuYu.apk
