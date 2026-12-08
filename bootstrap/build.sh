#!/usr/bin/env bash
set -euo pipefail

ROOT="/home/kewk/Work/omarchy-snapmaker-screen/bootstrap"
SDK="/home/kewk/Android/Sdk"
BT="$SDK/build-tools/35.0.1"
ANDROID_JAR="$SDK/platforms/android-28/android.jar"
OUT="$ROOT/build"

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

# 1. Compile Java -> class (Java 8 bytecode for Android 7.1)
javac --release 8 -cp "$ANDROID_JAR" -d "$OUT/classes" \
  "$ROOT/src/com/omarchy/bootstrap/MainActivity.java"

# 2. Dex with d8 (min-api 23)
"$BT/d8" --min-api 23 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

# 3. Link manifest into base APK with aapt2
"$BT/aapt2" link \
  -o "$OUT/unaligned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  --min-sdk-version 23 \
  --target-sdk-version 28

# 4. Add classes.dex into APK
(cd "$OUT/dex" && zip -q "$OUT/unaligned.apk" classes.dex)

# 5. Zipalign
"$BT/zipalign" -f 4 "$OUT/unaligned.apk" "$OUT/aligned.apk"

# 6. Create debug keystore if missing & sign (v1 + v2 for Android 7.1 compatibility)
KEYSTORE="$ROOT/omarchy-debug.jks"
if [[ ! -f "$KEYSTORE" ]]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" -storepass omarchy -keypass omarchy \
    -alias omarchy -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Omarchy,O=Kewk,C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass pass:omarchy --key-pass pass:omarchy \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT/OmarchyBootstrap.apk" \
  "$OUT/aligned.apk"

"$BT/apksigner" verify --verbose "$OUT/OmarchyBootstrap.apk" | head -n 6

# 7. Pack into Snapmaker 2.0 screen-only .bin (0 controller, 0 module, 1 screen)
python3 - "$OUT/OmarchyBootstrap.apk" "$OUT/Snapmaker2_OmarchyBootstrap.bin" <<'PY'
import struct, sys

apk_path, bin_path = sys.argv[1], sys.argv[2]
apk = open(apk_path, "rb").read()

version = b"Snapmaker2_V9.9.9_omarchy".ljust(32, b"\x00")
flag = 2  # FLAG_FORCE_UPDATE (1 << 1)
count = 1
header_len = 2 + 32 + 4 + 1 + 9 * count  # 48 bytes

header = struct.pack(">H32sIB", header_len, version, flag, count)
entry = struct.pack(">BII", 2, header_len, len(apk))  # TYPE_SCREEN = 2

with open(bin_path, "wb") as f:
    f.write(header)
    f.write(entry)
    f.write(apk)

print(f"Packed {bin_path}: header={header_len}B, apk={len(apk)}B, total={header_len+len(apk)}B")
PY
