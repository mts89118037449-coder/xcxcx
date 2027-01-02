#!/bin/bash
# Сборка APK «Вагон 0» (Rust engine: libvagon0.so + тонкая Java-обёртка MainActivity):
# cargo -> libvagon0.so (arm64-v8a, pure NDK DT_NEEDED, zero RUNPATH, 16KB align)
# aapt2 + javac + d8 + zip(ZIP_STORED .so) + zipalign + apksigner.
# Постоянный ключ подписи вне репозитория: $HOME/train-horror-signing/
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"

if [ -f "$HOME/workspace/train-horror-signing/train-horror.keystore" ]; then
  SIGN_DIR="$HOME/workspace/train-horror-signing"
else
  SIGN_DIR="$HOME/train-horror-signing"
fi
KEYSTORE="$SIGN_DIR/train-horror.keystore"
mkdir -p "$SIGN_DIR"

if [ -d "/storage/emulated/0/Download" ]; then
  OUT_DIR="/storage/emulated/0/Download"
else
  OUT_DIR="$HOME/workspace/your_files/train-horror"
  mkdir -p "$OUT_DIR"
fi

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
  echo "ERR: android.jar not found" >&2; exit 1
fi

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

if [ ! -f "$KEYSTORE" ]; then
  echo "ERR: permanent keystore missing at $KEYSTORE — refusing to generate a new key!" >&2
  exit 1
fi

BUILD_NO="$(tr -d '[:space:]' < "$HERE/build-number.txt")"
echo "Сборка Rust VAGON 0 №$BUILD_NO, versionCode=$BUILD_NO, versionName=1.0+$BUILD_NO"

# 1) Rust cdylib build (libvagon0.so, arm64-v8a)
chmod +x "$HERE/rust/norpath-ld"
CARGO_BIN="$PREFIX/bin/cargo"
if [ ! -x "$CARGO_BIN" ]; then CARGO_BIN="$(command -v cargo)"; fi
LIB4_DIR=""
if [ -d "$HOME/.cache/openssl4/data" ]; then
  LIB4_FILE="$(find "$HOME/.cache/openssl4/data" -name "libssl.so.4" 2>/dev/null | head -1 || true)"
  if [ -n "$LIB4_FILE" ]; then LIB4_DIR="$(dirname "$LIB4_FILE")"; fi
fi
RUSTFLAGS_V="-C panic=abort -C link-arg=--ld-path=$HERE/rust/norpath-ld -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--as-needed"
if [ -n "$LIB4_DIR" ]; then
  RUSTFLAGS="$RUSTFLAGS_V" LD_LIBRARY_PATH="$LIB4_DIR:$PREFIX/lib" "$CARGO_BIN" build --release --manifest-path "$HERE/rust/Cargo.toml" -p vagon0-android
else
  RUSTFLAGS="$RUSTFLAGS_V" "$CARGO_BIN" build --release --manifest-path "$HERE/rust/Cargo.toml" -p vagon0-android
fi

SO_PATH="$HERE/rust/target/release/libvagon0.so"
if [ ! -f "$SO_PATH" ]; then
  echo "ERR: $SO_PATH not built" >&2; exit 1
fi
echo "Checking libvagon0.so ELF DT_NEEDED / RUNPATH..."
ELF_INFO="$(llvm-readelf -d "$SO_PATH")"
echo "$ELF_INFO" | grep -E "NEEDED|RPATH|RUNPATH" || true
if echo "$ELF_INFO" | grep -qE "RPATH|RUNPATH|com\.agyru\.t2|termux|libc\+\+_shared|execinfo"; then
  echo "ERR: forbidden RUNPATH or non-NDK dependency in libvagon0.so!" >&2
  exit 1
fi

WORK="$HERE/build/manual"
rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex"

# 2) Compile Android resources & slim Java host
"$AAPT2" compile --dir "$HERE/app/src/main/res" -o "$WORK/res.zip"
sed -e "s/<manifest /<manifest android:versionCode=\"$BUILD_NO\" android:versionName=\"1.0+$BUILD_NO\" /" \
    "$HERE/app/src/main/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"
"$AAPT2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" --manifest "$WORK/AndroidManifest.xml" \
    -A "$HERE/app/src/main/assets" --java "$WORK/gen" "$WORK/res.zip"

find "$HERE/app/src/main/java" "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$ANDROID_JAR" -d "$WORK/classes" @"$WORK/sources.txt"
"$D8" --min-api 26 --lib "$ANDROID_JAR" --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')

# 3) Pack classes.dex (DEFLATED) and lib/arm64-v8a/libvagon0.so (ZIP_STORED for Android page mapping)
cp "$WORK/unsigned.apk" "$WORK/packed.apk"
python3 - "$WORK/packed.apk" "$WORK/dex" "$SO_PATH" <<'PY'
import glob, os, sys, zipfile
apk_path, dex_dir, so_path = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk_path, "a") as z:
    for p in sorted(glob.glob(os.path.join(dex_dir, "classes*.dex"))):
        z.write(p, os.path.basename(p), compress_type=zipfile.ZIP_DEFLATED)
    z.write(so_path, "lib/arm64-v8a/libvagon0.so", compress_type=zipfile.ZIP_STORED)
PY

"$ZIPALIGN" -f -P 16 4 "$WORK/packed.apk" "$WORK/aligned.apk" 2>/dev/null || "$ZIPALIGN" -f -p 4 "$WORK/packed.apk" "$WORK/aligned.apk"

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
ls -lh "$APK_OUT" "$ZIP_OUT" "$SO_PATH"

echo $((BUILD_NO + 1)) > "$HERE/build-number.txt"
echo "ГОТОВО: $APK_OUT"
echo "АРХИВ : $ZIP_OUT"
