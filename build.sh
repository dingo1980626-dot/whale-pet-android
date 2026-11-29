#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=/usr/lib/android-sdk
BT=$SDK/build-tools/29.0.3
AJ=$SDK/platforms/android-29.jar
OUT=build
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/gen"

# 先让 aapt 生成 R.java 并把资源打进 base.apk
"$BT/aapt" package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -A assets -I "$AJ" -F "$OUT/base.apk"

javac --release 8 -encoding UTF-8 -classpath "$AJ" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name '*.java')

java -cp /tmp/r8.jar com.android.tools.r8.D8 --lib "$AJ" --min-api 23 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/dex/classes.dex" "$OUT/classes.dex"
python3 - "$OUT/base.apk" "$OUT/classes.dex" <<'PY'
import sys, zipfile, shutil
apk, dex = sys.argv[1], sys.argv[2]
tmp = apk + '.tmp'
with zipfile.ZipFile(apk) as src, zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED) as dst:
    for item in src.infolist():
        if item.filename == 'classes.dex':
            continue
        dst.writestr(item, src.read(item.filename))
    dst.writestr('classes.dex', open(dex, 'rb').read())
shutil.move(tmp, apk)
PY

"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
if [ ! -f whale.keystore ]; then
  keytool -genkeypair -keystore whale.keystore -alias whale -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass whale123 -keypass whale123 -dname "CN=Whale Pet" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks whale.keystore --ks-pass pass:whale123 --out whale-overlay.apk \
  "$OUT/aligned.apk"
echo "built: $(pwd)/whale-overlay.apk"
