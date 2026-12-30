#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$PROJECT_DIR/build"
DIST_DIR="$PROJECT_DIR/dist"
SDK="${ANDROID_SDK_ROOT:-/opt/android-sdk}"
BT="$SDK/build-tools/35.0.0"
ANDROID_JAR="$SDK/platforms/android-35/android.jar"
KEYSTORE="$PROJECT_DIR/weddingdesk.jks"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/res_compiled" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$DIST_DIR"

echo "[1/6] Generating launcher icons..."
PROJECT_DIR="$PROJECT_DIR" python3 - <<'PY'
import os, struct, zlib

project_dir = os.environ["PROJECT_DIR"]

def make_png(size):
    w = h = size
    rows = []
    cx, cy = w / 2.0, h / 2.0
    for y in range(h):
        row = bytearray([0])
        for x in range(w):
            dx = max(abs(x - cx) - w * 0.26, 0)
            dy = max(abs(y - cy) - h * 0.26, 0)
            dist = (dx * dx + dy * dy) ** 0.5
            rad = w * 0.20
            if dist > rad:
                row.extend((0, 0, 0, 0))
                continue
            ex0, ex1 = w * 0.22, w * 0.78
            ey0, ey1 = h * 0.30, h * 0.72
            if ex0 <= x <= ex1 and ey0 <= y <= ey1:
                t = (x - ex0) / (ex1 - ex0)
                flap_y = ey0 + (0.5 - abs(t - 0.5)) * (ey1 - ey0) * 1.05
                if abs(y - flap_y) < max(1.5, w * 0.025):
                    row.extend((31, 78, 120, 255))
                elif y < flap_y:
                    row.extend((235, 242, 250, 255))
                else:
                    sd = ((x - cx) ** 2 + (y - (ey0 + (ey1 - ey0) * 0.52)) ** 2) ** 0.5
                    if sd <= w * 0.065:
                        row.extend((245, 158, 11, 255))
                    else:
                        row.extend((255, 255, 255, 255))
            else:
                row.extend((31, 78, 120, 255))
        rows.append(bytes(row))
    raw = b"".join(rows)
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")

for folder, sz in [("mipmap-hdpi", 72), ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)]:
    d = os.path.join(project_dir, "res", folder)
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "ic_launcher.png"), "wb") as f:
        f.write(make_png(sz))
PY

echo "[2/6] Compiling resources with aapt2..."
"$BT/aapt2" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/res_compiled/res.zip"
"$BT/aapt2" link \
  -o "$BUILD_DIR/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$PROJECT_DIR/AndroidManifest.xml" \
  -A "$PROJECT_DIR/assets" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 35 \
  "$BUILD_DIR/res_compiled/res.zip"

echo "[3/6] Compiling Java sources..."
find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/sources.txt"
javac -source 11 -target 11 -encoding UTF-8 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.txt"

echo "[4/6] Converting bytecode to DEX with d8..."
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" $(find "$BUILD_DIR/classes" -name "*.class")

echo "[5/6] Packaging classes.dex & zipalign..."
cp "$BUILD_DIR/dex/classes.dex" "$BUILD_DIR/classes.dex"
(cd "$BUILD_DIR" && zip -q -u unsigned.apk classes.dex)
"$BT/zipalign" -p -f 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

echo "[6/6] Signing APK with apksigner..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias weddingdesk \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass weddingdesk123 -keypass weddingdesk123 \
    -dname "CN=WeddingDesk, OU=App, O=WeddingDesk, L=Seoul, C=KR"
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias weddingdesk \
  --ks-pass pass:weddingdesk123 \
  --key-pass pass:weddingdesk123 \
  --out "$DIST_DIR/WeddingDesk.apk" \
  "$BUILD_DIR/aligned.apk"

if [ -d "/home/antigravity" ]; then
  cp "$DIST_DIR/WeddingDesk.apk" "/home/antigravity/WeddingDesk_축의대정리.apk"
fi

"$BT/apksigner" verify --verbose "$DIST_DIR/WeddingDesk.apk"
ls -lh "$DIST_DIR/WeddingDesk.apk"
