#!/usr/bin/env bash
set -euo pipefail

export JAVA_HOME="/data/user/0/com.agy/files/usr/lib/jvm/java-21-openjdk"
export PATH="$JAVA_HOME/bin:/data/user/0/com.agy/files/usr/bin:$PATH"
export HOME="/data/user/0/com.agy/files"

BASE="$(cd "$(dirname "$0")/.." && pwd)"
APP="$BASE/android-app"
SDK_JAR="$BASE/sdk/android-34.jar"
BUILD="$APP/build"
OUT_APK="$BASE/LimbusLyricMobile-v3.3.0.apk"
DL_APK="/storage/emulated/0/Download/LimbusLyricMobile-v3.3.0.apk"

rm -rf "$BUILD"
mkdir -p "$BUILD"/{res_flat,gen,classes,dex}

echo "=== [1/6] aapt2 compile resources ==="
aapt2 compile --dir "$APP/res" -o "$BUILD/res_flat/res.zip"

echo "=== [2/6] aapt2 link base APK & generate R.java ==="
aapt2 link \
  -I "$SDK_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$APP/assets" \
  --java "$BUILD/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  -o "$BUILD/unaligned.apk" \
  "$BUILD/res_flat/res.zip"

echo "=== [3/6] javac compile Java sources ==="
find "$APP/src" "$BUILD/gen" -name "*.java" > "$BUILD/sources.txt"
javac \
  -source 11 -target 11 \
  -encoding UTF-8 \
  -classpath "$SDK_JAR" \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

echo "=== [4/6] d8 convert classes to classes.dex ==="
CLASS_FILES=$(find "$BUILD/classes" -name "*.class")
d8 \
  --min-api 26 \
  --lib "$SDK_JAR" \
  --output "$BUILD/dex" \
  $CLASS_FILES

echo "=== [5/6] Pack classes.dex into APK (4-byte aligned resources.arsc for Android 11+) ==="
python3 - "$BUILD/unaligned.apk" "$BUILD/dex/classes.dex" "$BUILD/unsigned.apk" << 'PYEOF'
import sys, zipfile, struct

src_apk, dex_path, dst_apk = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(src_apk, 'r') as zin, zipfile.ZipFile(dst_apk, 'w') as zout:
    for item in zin.infolist():
        data = zin.read(item.filename)
        zi = zipfile.ZipInfo(item.filename)
        zi.date_time = item.date_time
        if item.filename == "resources.arsc":
            zi.compress_type = zipfile.ZIP_STORED
            # Local file header = 30 bytes + len(filename) + len(extra)
            cur_offset = zout.fp.tell()
            data_offset = cur_offset + 30 + len(item.filename.encode('utf-8'))
            pad = (4 - (data_offset % 4)) % 4
            if pad:
                zi.extra = b'\x00' * pad
            zout.writestr(zi, data)
            actual_data_offset = cur_offset + 30 + len(item.filename.encode('utf-8')) + len(zi.extra)
            assert actual_data_offset % 4 == 0, f"resources.arsc misaligned: {actual_data_offset}"
        else:
            zi.compress_type = zipfile.ZIP_DEFLATED
            zout.writestr(zi, data)
    zout.write(dex_path, "classes.dex", compress_type=zipfile.ZIP_DEFLATED)
print("Verified: resources.arsc is uncompressed and 4-byte aligned.")
PYEOF

echo "=== [6/6] Sign APK (debug keystore) ==="
KEYSTORE="$BASE/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android -keypass android \
    -alias limbus \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=LimbusLyricMobile, OU=Dev, O=Limbus, L=CN, ST=CN, C=CN"
fi

apksigner sign \
  --ks "$KEYSTORE" \
  --ks-key-alias limbus \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out "$BUILD/LimbusLyricMobile-v3.1.0.apk" \
  "$BUILD/unsigned.apk"

apksigner verify --verbose "$BUILD/LimbusLyricMobile-v3.1.0.apk"

cp "$BUILD/LimbusLyricMobile-v3.1.0.apk" "$OUT_APK"
mkdir -p "$(dirname "$DL_APK")"
cp "$BUILD/LimbusLyricMobile-v3.1.0.apk" "$DL_APK"
ls -lh "$OUT_APK" "$DL_APK"
echo "=== BUILD SUCCESS ==="
