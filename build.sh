#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${SDK_ROOT:-$ROOT/../build/sdk}"
# 自动取本机最高的 build-tools 与 platform，避免硬编码 34.0.0 在别的机器上找不到
BT_VER="$(ls -1 "$SDK/build-tools" 2>/dev/null | sort -V | tail -1)"
PLAT_VER="$(ls -1 "$SDK/platforms" 2>/dev/null | sort -V | tail -1)"
BT="${BT_VER:+$SDK/build-tools/$BT_VER}"
AJ="${PLAT_VER:+$SDK/platforms/$PLAT_VER/android.jar}"
if [ -z "$BT_VER" ] || [ -z "$PLAT_VER" ]; then
  echo "找不到 Android SDK（build-tools/platforms）。用 SDK_ROOT 指向 SDK 根目录，例如：" >&2
  echo "  SDK_ROOT=/path/to/sdk ./build.sh" >&2
  exit 1
fi
echo "SDK: build-tools $BT_VER / platform $PLAT_VER"
OUT="$ROOT/build"
WORK="$OUT/out"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  for c in /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-1.17.0-openjdk-amd64 /usr/lib/jvm/java-11-openjdk-amd64; do
    if [ -x "$c/bin/javac" ]; then JAVA_HOME="$c"; break; fi
  done
fi
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="$JAVA_HOME/bin:$PATH"

# 依赖：首次构建自动下载 ML Kit（约 30MB，之后走本地缓存）
if [ ! -d "$ROOT/third_party/x" ]; then
  echo "[0/7] 拉取 ML Kit 依赖"
  python3 "$ROOT/tools/mldeps.py" fetch
fi

rm -rf "$WORK"
mkdir -p "$WORK/res" "$WORK/classes" "$WORK/dex" "$OUT"

echo "[1/7] 整理依赖"
python3 "$ROOT/tools/mldeps.py" layout "$WORK"

echo "[2/7] 编译资源"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$WORK/res.zip"

echo "[3/7] 合并 assets"
rm -rf "$WORK/assets"
mkdir -p "$WORK/assets"
cp -r "$ROOT/app/src/main/assets/." "$WORK/assets/"
if [ -d "$WORK/deps/assets" ]; then
  cp -rn "$WORK/deps/assets/." "$WORK/assets/" 2>/dev/null || true
fi

echo "[4/7] 链接资源与清单"
"$BT/aapt2" link \
  -o "$WORK/base.apk" \
  -I "$AJ" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -A "$WORK/assets" \
  --min-sdk-version 23 \
  --target-sdk-version 34 \
  --no-version-vectors \
  -0 tflite \
  "$WORK/res.zip"

echo "[5/7] 编译 Java"
find "$ROOT/app/src/main/java" -name '*.java' > "$WORK/sources.txt"
CP="$AJ:$(paste -sd: "$WORK/deps/classpath.txt")"
javac -nowarn -source 1.8 -target 1.8 -bootclasspath "$AJ:$BT/core-lambda-stubs.jar" -classpath "$CP" \
  -encoding UTF-8 -d "$WORK/classes" @"$WORK/sources.txt"

echo "[6/7] 生成 dex"
find "$WORK/classes" -name '*.class' > "$WORK/classes.txt"
mapfile -t DEPS < "$WORK/deps/classpath.txt"
"$BT/d8" --lib "$AJ" --min-api 23 --output "$WORK/dex" @"$WORK/classes.txt" "${DEPS[@]}"

cd "$WORK"
cp base.apk unsigned.apk
zip -q -j unsigned.apk dex/*.dex
if [ -d "$WORK/deps/lib" ]; then
  rm -rf lib && cp -r "$WORK/deps/lib" lib
  zip -q -r unsigned.apk lib
fi

echo "[7/7] 对齐与签名"
"$BT/zipalign" -f -p 4 unsigned.apk aligned.apk

KS="${KS:-$ROOT/keystore/kcb-release.jks}"
KS_ALIAS="${KS_ALIAS:-kcb}"
# 签名口令从环境变量读取，不入库：
#   export KS_PASS='...'   （必要时再 export KEY_PASS='...'，默认与 KS_PASS 相同）
: "${KS_PASS:?签名口令未设置：请先 export KS_PASS=<keystore 口令>}"
KEY_PASS="${KEY_PASS:-$KS_PASS}"
export KS_PASS KEY_PASS

if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -v -keystore "$KS" -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 \
    -validity 10950 -storepass "$KS_PASS" -keypass "$KEY_PASS" \
    -dname "CN=KCB Timetable, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "env:KS_PASS" --key-pass "env:KEY_PASS" \
  --out "$OUT/课程表.apk" aligned.apk

"$BT/apksigner" verify --print-certs "$OUT/课程表.apk" | head -3
ls -lh "$OUT/课程表.apk"
echo "DONE $OUT/课程表.apk"
