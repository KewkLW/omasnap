#!/usr/bin/env bash
set -euo pipefail

ROOT="/home/kewk/Work/omarchy-snapmaker-screen/omasnap"
SDK="/home/kewk/Android/Sdk"
BT="$SDK/build-tools/35.0.1"
ANDROID_JAR="$SDK/platforms/android-28/android.jar"
OUT="$ROOT/build"

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/stage/lib/armeabi-v7a"

# Bundle all installed Omarchy themes into assets/themes.json
python3 - "$ROOT/assets/themes.json" <<'PY'
import glob, json, os, re, sys

out = sys.argv[1]
seen = {}
for base in [os.path.expanduser("~/build/omarchy-live/themes"), os.path.expanduser("~/.config/omarchy/themes")]:
    if not os.path.isdir(base): continue
    for d in sorted(os.listdir(base)):
        cpath = os.path.join(base, d, "colors.toml")
        if not os.path.isfile(cpath): continue
        raw = open(cpath, errors="ignore").read()
        kv = dict(re.findall(r'^(\w+)\s*=\s*"([^"]+)"', raw, re.M))
        if "background" in kv and "foreground" in kv:
            seen[d] = {
                "name": d,
                "background": kv.get("background", "#05182e"),
                "surface": kv.get("dark_background", kv.get("background", "#031222")),
                "foreground": kv.get("foreground", "#f6dcac"),
                "accent": kv.get("accent", kv.get("blue", "#faa968")),
                "muted": kv.get("muted", kv.get("dark_foreground", "#2a6b78")),
                "selection": kv.get("selection", kv.get("lighter_background", "#134e5a")),
                "red": kv.get("red", "#f85525"),
                "green": kv.get("green", "#028391"),
            }
themes = [seen[k] for k in sorted(seen.keys())]
with open(out, "w") as f:
    json.dump(themes, f)
print(f"Bundled {len(themes)} Omarchy themes into {out}")
PY

# Extract official libserial-port.so for armeabi-v7a
unzip -p /home/kewk/Downloads/snapmaker-firmware/unpack-screen/v1.21.0/screen.apk \
  lib/armeabi-v7a/libserial-port.so > "$OUT/stage/lib/armeabi-v7a/libserial-port.so"

javac --release 8 -cp "$ANDROID_JAR" -d "$OUT/classes" \
  "$ROOT/src/fabscreen/libraries/legacy/lib/serialport/SerialPort.java" \
  "$ROOT/src/com/omarchy/omasnap/OmarchyFonts.java" \
  "$ROOT/src/com/omarchy/omasnap/ThemeStore.java" \
  "$ROOT/src/com/omarchy/omasnap/TtfxPlayerView.java" \
  "$ROOT/src/com/omarchy/omasnap/GcodeHologramView.java" \
  "$ROOT/src/com/omarchy/omasnap/SstpClient.java" \
  "$ROOT/src/com/omarchy/omasnap/PrintRunner.java" \
  "$ROOT/src/com/omarchy/omasnap/DevBridgeServer.java" \
  "$ROOT/src/com/omarchy/omasnap/MainActivity.java"

"$BT/d8" --min-api 23 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

"$BT/aapt2" link \
  -o "$OUT/unaligned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  -A "$ROOT/assets" \
  --min-sdk-version 23 \
  --target-sdk-version 23

cp "$OUT/dex/classes.dex" "$OUT/stage/classes.dex"
(cd "$OUT/stage" && zip -qr "$OUT/unaligned.apk" classes.dex lib/armeabi-v7a/libserial-port.so)

"$BT/zipalign" -f 4 "$OUT/unaligned.apk" "$OUT/aligned.apk"

KEYSTORE="/home/kewk/Work/omarchy-snapmaker-screen/bootstrap/omarchy-debug.jks"
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass pass:omarchy --key-pass pass:omarchy \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT/OmaSnap.apk" \
  "$OUT/aligned.apk"

"$BT/apksigner" verify --verbose "$OUT/OmaSnap.apk" | head -n 4
ls -lh "$OUT/OmaSnap.apk"
