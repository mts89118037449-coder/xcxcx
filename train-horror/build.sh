#!/bin/bash
# Сборка APK «Вагон 0» вручную: aapt2 + javac + d8 + zipalign + apksigner.
# Автоматически находит JDK, Android SDK (35 или 34) и build-tools на устройстве.
# Постоянный ключ подписи лежит ВНЕ репозитория: $HOME/train-horror-signing/
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"

# 1) Ключ подписи вне репозитория (проверяем старый путь Muse, затем $HOME)
if [ -f "$HOME/workspace/train-horror-signing/train-horror.keystore" ]; then
  SIGN_DIR="$HOME/workspace/train-horror-signing"
else
  SIGN_DIR="$HOME/train-horror-signing"
fi
KEYSTORE="$SIGN_DIR/train-horror.keystore"
mkdir -p "$SIGN_DIR"

# 2) Каталог выгрузки готовых APK/ZIP (в shared storage для кликабельных ссылок на Android)
if [ -d "/storage/emulated/0/Download" ]; then
  OUT_DIR="/storage/emulated/0/Download"
else
  OUT_DIR="$HOME/workspace/your_files/train-horror"
  mkdir -p "$OUT_DIR"
fi

# 3) Поиск android.jar (приоритет android-35, затем android-34)
ANDROID_JAR=""
for cand in \
  "${ANDROID_HOME:-}/platforms/android-35/android.jar" \
  "${ANDROID_SDK_ROOT:-}/platforms/android-35/android.jar" \
  "$HOME/android-sdk/platforms/android-35/android.jar" \
  "$HOME/workspace/android-sdk/platforms/android-35/android.jar" \
  "${ANDROID_HOME:-}/platforms/android-34/android.jar" \
  "$HOME/android-sdk/platforms/android-34/android.jar"; do
  if [ -n "$cand" ] && [ -f "$cand" ]; then ANDROID_JAR="$cand"; break; fi
done
if [ -z "$ANDROID_JAR" ]; then
  echo "ERR: android.jar not found (install android-35 or android-34)" >&2; exit 1
fi

# 4) Поиск утилит сборки в PATH или build-tools
find_tool() {
  local name="$1"
  if command -v "$name" >/dev/null 2>&1; then command -v "$name"; return 0; fi
  for dir in \
    "${ANDROID_HOME:-}/build-tools"/* \
    "$HOME/android-sdk/build-tools"/* \
    "$HOME/workspace/android-sdk/build-tools"/*; do
    if [ -x "$dir/$name" ]; then echo "$dir/$name"; return 0; fi
  done
  return 1
}

AAPT2="$(find_tool aapt2)"
D8="$(find_tool d8)"
ZIPALIGN="$(find_tool zipalign)"
APKSIGNER="$(find_tool apksigner)"
KEYTOOL="$(find_tool keytool)"

echo "Toolchain:"
echo "  android.jar : $ANDROID_JAR"
echo "  aapt2       : $AAPT2"
echo "  d8          : $D8"
echo "  zipalign    : $ZIPALIGN"
echo "  apksigner   : $APKSIGNER"

if [ ! -f "$KEYSTORE" ]; then
  "$KEYTOOL" -genkeypair -keystore "$KEYSTORE" -alias train-horror -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass train-horror-test -keypass train-horror-test \
    -dname "CN=Train Horror Test, O=Danil, C=RU"
  echo "Создан постоянный ключ подписи вне репозитория: $KEYSTORE"
fi

BUILD_NO="$(tr -d '[:space:]' < "$HERE/build-number.txt")"
echo "Сборка №$BUILD_NO, versionCode=$BUILD_NO, versionName=1.0+$BUILD_NO"

WORK="$HERE/build/manual"
rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex"

"$AAPT2" compile --dir "$HERE/app/src/main/res" -o "$WORK/res.zip"
sed -e "s/<manifest /<manifest android:versionCode=\"$BUILD_NO\" android:versionName=\"1.0+$BUILD_NO\" /" \
    "$HERE/app/src/main/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"
"$AAPT2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" --manifest "$WORK/AndroidManifest.xml" \
    -A "$HERE/app/src/main/assets" --java "$WORK/gen" "$WORK/res.zip"

find "$HERE/app/src/main/java" "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$ANDROID_JAR" -d "$WORK/classes" @"$WORK/sources.txt"

"$D8" --min-api 26 --lib "$ANDROID_JAR" --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')

cp "$WORK/unsigned.apk" "$WORK/packed.apk"
python3 - "$WORK/packed.apk" "$WORK/dex" <<'PY'
import glob, os, sys, zipfile
apk_path, dex_dir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as z:
    for p in sorted(glob.glob(os.path.join(dex_dir, "classes*.dex"))):
        z.write(p, os.path.basename(p))
PY
"$ZIPALIGN" -f -p 4 "$WORK/packed.apk" "$WORK/aligned.apk"

APK_OUT="$OUT_DIR/Vagon0-1.0+${BUILD_NO}.apk"
ZIP_OUT="$OUT_DIR/Vagon0-1.0+${BUILD_NO}.zip"
rm -f "$APK_OUT" "$ZIP_OUT"

"$APKSIGNER" sign --ks "$KEYSTORE" --ks-pass pass:train-horror-test \
    --key-pass pass:train-horror-test --ks-key-alias train-horror \
    --out "$APK_OUT" "$WORK/aligned.apk"

"$APKSIGNER" verify --print-certs "$APK_OUT" | grep -iE 'SHA-256 digest'
python3 - "$ZIP_OUT" "$APK_OUT" <<'PY'
import os, sys, zipfile
zip_out, apk_out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(zip_out, "w", compression=zipfile.ZIP_DEFLATED) as z:
    z.write(apk_out, os.path.basename(apk_out))
PY
sha256sum "$APK_OUT" "$ZIP_OUT"
ls -lh "$APK_OUT" "$ZIP_OUT"

echo $((BUILD_NO + 1)) > "$HERE/build-number.txt"
echo "ГОТОВО: $APK_OUT"
echo "АРХИВ : $ZIP_OUT"
