#!/bin/bash
# Сборка APK «Поезд» вручную: aapt2 + javac + d8 + zipalign + apksigner.
# Ключ подписи лежит ВНЕ репозитория: ~/workspace/train-horror-signing/
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"
SIGN_DIR="$HOME/workspace/train-horror-signing"
KEYSTORE="$SIGN_DIR/train-horror.keystore"
OUT_DIR="$HOME/workspace/your_files/train-horror"
BT="$HOME/workspace/android-sdk/build-tools/35.0.0"
ANDROID_JAR="$HOME/workspace/android-sdk/platforms/android-35/android.jar"
export JAVA_HOME="$HOME/workspace/toolchain/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p "$SIGN_DIR" "$OUT_DIR"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -alias train-horror -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass train-horror-test -keypass train-horror-test \
    -dname "CN=Train Horror Test, O=Danil, C=RU"
  echo "Создан постоянный тестовый ключ вне репозитория: $KEYSTORE"
fi
BUILD_NO=$(tr -d '[:space:]' < "$HERE/build-number.txt")
echo "Сборка №$BUILD_NO, versionCode=$BUILD_NO, versionName=1.0+$BUILD_NO"
WORK="$HERE/build/manual"; rm -rf "$WORK"; mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex"
"$BT/aapt2" compile --dir "$HERE/app/src/main/res" -o "$WORK/res.zip"
sed -e "s/<manifest /<manifest android:versionCode=\"$BUILD_NO\" android:versionName=\"1.0+$BUILD_NO\" /" \
    "$HERE/app/src/main/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" --manifest "$WORK/AndroidManifest.xml" \
    -A "$HERE/app/src/main/assets" --java "$WORK/gen" "$WORK/res.zip"
find "$HERE/app/src/main/java" "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$ANDROID_JAR" -d "$WORK/classes" @"$WORK/sources.txt"
"$BT/d8" --lib "$ANDROID_JAR" --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')
cp "$WORK/unsigned.apk" "$WORK/packed.apk"
(cd "$WORK/dex" && zip -q "$WORK/packed.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$WORK/packed.apk" "$WORK/aligned.apk"
APK_OUT="$OUT_DIR/TrainHorror-1.0+${BUILD_NO}.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:train-horror-test \
    --key-pass pass:train-horror-test --ks-key-alias train-horror \
    --out "$APK_OUT" "$WORK/aligned.apk"
"$BT/aapt" dump badging "$APK_OUT" | head -1
"$BT/apksigner" verify --print-certs "$APK_OUT" | grep -iE 'SHA-256 digest'
sha256sum "$APK_OUT"; ls -lh "$APK_OUT"
echo $((BUILD_NO + 1)) > "$HERE/build-number.txt"
echo "ГОТОВО: $APK_OUT"
