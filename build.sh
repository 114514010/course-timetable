#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${SDK_ROOT:-$ROOT/../build/sdk}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
OUT="$ROOT/build"
WORK="$OUT/out"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  for c in /usr/lib/jvm/java-17-openjdk-amd64 /home/user/build/jdk /usr/lib/jvm/java-1.17.0-openjdk-amd64 /usr/lib/jvm/java-11-openjdk-amd64; do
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

KS="$ROOT/keystore/kcb-release.jks"
if [ ! -f "$KS" ]; then
  mkdir -p "$ROOT/keystore"
  keytool -genkeypair -v -keystore "$KS" -alias kcb -keyalg RSA -keysize 2048 \
    -validity 10950 -storepass kcb123456 -keypass kcb123456 \
    -dname "CN=KCB Timetable, O=wyx, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias kcb \
  --ks-pass pass:kcb123456 --key-pass pass:kcb123456 \
  --out "$OUT/课程表.apk" aligned.apk

"$BT/apksigner" verify --print-certs "$OUT/课程表.apk" | head -3
ls -lh "$OUT/课程表.apk"
echo "DONE $OUT/课程表.apk"
