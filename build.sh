#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${SDK_ROOT:-$ROOT/../build/sdk}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
OUT="$ROOT/build"
WORK="$OUT/out"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="$JAVA_HOME/bin:$PATH"

rm -rf "$WORK"
mkdir -p "$WORK/res" "$WORK/classes" "$WORK/dex" "$OUT"

echo "[1/6] 编译资源"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$WORK/res.zip"

echo "[2/6] 链接资源与清单"
"$BT/aapt2" link \
  -o "$WORK/base.apk" \
  -I "$AJ" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -A "$ROOT/app/src/main/assets" \
  --min-sdk-version 23 \
  --target-sdk-version 34 \
  "$WORK/res.zip"

echo "[3/6] 编译 Java"
find "$ROOT/app/src/main/java" -name '*.java' > "$WORK/sources.txt"
javac -nowarn -source 1.8 -target 1.8 -bootclasspath "$AJ" -classpath "$AJ" \
  -encoding UTF-8 -d "$WORK/classes" @"$WORK/sources.txt"

echo "[4/6] 生成 dex"
find "$WORK/classes" -name '*.class' > "$WORK/classes.txt"
"$BT/d8" --lib "$AJ" --min-api 23 --output "$WORK/dex" @"$WORK/classes.txt"

cd "$WORK"
cp base.apk unsigned.apk
zip -q -j unsigned.apk dex/classes.dex

echo "[5/6] 对齐"
"$BT/zipalign" -f -p 4 unsigned.apk aligned.apk

echo "[6/6] 签名"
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
