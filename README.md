# Omarchy FabScreen — Snapmaker 2.0 A350 Custom Faceplate

Custom Omarchy-themed touchscreen shell & persistent API daemon for Kewk's Snapmaker 2.0 A350 (Qualcomm MSM8909, Android 7.1, `armeabi-v7a`, `/dev/ttyHSL1`).

## Zero-Brick Rules
1. **Never touch `/boot`, `/recovery`, or `/system`.**
2. **Never uninstall or overwrite stock `com.snapmaker.fabscreen`.**
3. **Install everything side-by-side** in `/data` with KISS Launcher as a switcher so stock FabScreen is always one tap away.

## Phase 1 — USB Bootstrap (`usb-bootstrap/`)
Copy the contents of `usb-bootstrap/` onto any FAT32 USB flash drive:
- `1-KISS-launcher.apk` (`minSdk 21`) — lightweight launcher to switch between Stock FabScreen, Termux, and Omarchy FabScreen
- `2-Termux-armv7.apk` (`minSdk 24`, `armeabi-v7a`) — local terminal to invoke `/system/xbin/su`
- `3-droidVNC-NG.apk` (`minSdk 24`, `armeabi-v7a`) — optional Wi-Fi screen mirror/remote control
- `enable-wifi-adb.sh` — reference one-liner to turn on Wi-Fi ADB

### On the A350 Touchscreen:
1. Plug a **USB keyboard** (or USB hub + keyboard + flash drive) into the Snapmaker's **USB-A port**.
2. Press **`Win + N`** (Super + N) to pull down the hidden Android notification shade.
3. Tap the **Gear icon** → **About** → tap **Build Number** 7 times → **Developer Options** → enable **Unknown Sources**.
4. Open the USB drive from the notification shade and install `1-KISS-launcher.apk`, `2-Termux-armv7.apk`, and `3-droidVNC-NG.apk`.
5. Open **Termux** and run:
   ```sh
   /system/xbin/su -c "setprop service.adb.tcp.port 5555; stop adbd; start adbd"
   ```
6. Back on your Omarchy desktop:
   ```bash
   adb connect 192.168.1.109:5555
   adb shell id
   ```

## Phase 2 — Omarchy FabScreen
Once `adb connect 192.168.1.109:5555` works, we have wireless deploy + logcat + full access to build:
- **Omarchy FabScreen APK** (`com.omarchy.fabscreen`) using the official SSTP `/dev/ttyHSL1` protocol from `upstream-fabscreen/libraries/fabscreen-legacy/`
- **Live Omarchy `colors.toml` theme sync** from your desktop
- **Persistent HTTP/WebSocket API** (fixing stock's 5-second Wi-Fi timeout & `409 Conflict` bugs)
- **Live 11×11 bed mesh heatmap, temp graphs, G-code terminal, and macros**
