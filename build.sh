#!/usr/bin/env bash
# Aurora Home（极光桌面）· 可复现纯 Java 构建（无 Gradle / 无 AndroidX / 无第三方依赖）
# 需要：JDK 11+、Android SDK platforms;android-* 与 build-tools;*
set -euo pipefail
# 容器内 /dev/random 熵不足会让 apksigner 的 SecureRandom 阻塞，改用 urandom
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.security.egd=file:/dev/urandom"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
test -n "$SDK" || { echo "请设置 ANDROID_HOME"; exit 1; }
AJ="$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1)"
BT="$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
BT="${BT%/}"
test -f "$AJ" || { echo "缺少 Android platform"; exit 1; }
test -x "$BT/aapt2" || { echo "缺少 build-tools"; exit 1; }
API="$(basename "$(dirname "$AJ")" | sed 's/android-//')"
echo "[INFO] platform=$API build-tools=$(basename "$BT") targetSdk=35"
# targetSdk 固定 35（正式 Android 15）：GitHub runner 的最高 platform 可能是预览版，
# 直接用会让 aapt2 写入 38.0-beta1 这类非正式版本号，影响安装兼容性。

ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="$ROOT/out"
SRC="$ROOT/src"
VER="${APP_VERSION:-v1.2.0}"
APK="AuroraHome-${VER}.apk"
rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/classes" "$OUT/dex" "$OUT/gen"
cd "$OUT"

"$BT/aapt2" compile --dir "$SRC/res" -o compiled/res.zip
"$BT/aapt2" link -o base.apk \
    -I "$AJ" \
    --manifest "$SRC/AndroidManifest.xml" \
    --java gen \
    --min-sdk-version 28 --target-sdk-version 35 \
    --auto-add-overlay -R compiled/res.zip

find "$SRC" -name '*.java' > sources.txt
find gen -name '*.java' >> sources.txt
javac --release 11 -cp "$AJ" -d classes @sources.txt

"$BT/d8" --lib "$AJ" --min-api 28 --output dex $(find classes -name '*.class')
cp dex/classes.dex .

# aapt2 add 在部分 build-tools 上不接受 classes.dex，失败时用 Python 标准库写 ZIP
"$BT/aapt2" add base.apk classes.dex 2>/dev/null || {
    python3 - "$OUT/base.apk" "$OUT/classes.dex" <<'PY'
import sys, zipfile, shutil
apk, dex = sys.argv[1], sys.argv[2]
tmp = apk + '.tmp'
with zipfile.ZipFile(apk, 'r') as zin, zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED) as zout:
    for i in zin.infolist():
        zout.writestr(i, zin.read(i.filename))
    zout.write(dex, 'classes.dex')
shutil.move(tmp, apk)
PY
}

"$BT/zipalign" -f -p 4 base.apk aligned.apk

# 仓库内公开的固定发布密钥：每个版本同证书，可直接覆盖安装。
KS="${KEYSTORE_FILE:-$ROOT/signing/desktop.jks}"
if [ ! -f "$KS" ]; then
    base64 -d "$ROOT/signing/desktop.jks.b64" > "$KS"
    echo "[INFO] 使用仓库固定发布密钥"
fi
"$BT/apksigner" sign --ks "$KS" < /dev/null \
    --ks-key-alias "${KEY_ALIAS:-aurora}" \
    --ks-pass "pass:${KEYSTORE_PASS:-aurorahome123}" \
    --key-pass "pass:${KEY_PASS:-aurorahome123}" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$APK" aligned.apk
"$BT/apksigner" verify --verbose "$APK" < /dev/null >/dev/null
"$BT/aapt2" dump badging "$APK" | head -3
echo "OK -> $OUT/$APK"
