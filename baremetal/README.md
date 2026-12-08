# OmaSnap Bare-Metal Rust Workspace

Static, zero-C-dependency Rust binaries targeting the Snapmaker 2.0 A350 touchscreen (Qualcomm MSM8909, ARMv7-A, Linux 3.10.49, `armv7-unknown-linux-musleabihf`).

## Crates
- `omasnapd`: Sole owner of `/dev/ttyHSL1` (115200 8N1 SSTP/FabPacket framing), 1 Hz `MachineStatus` polling, serialized G-code command queue, and HTTP/1.1 API on `:8081` (`/ping`, `/status`, `/gcode`, `/theme`, `/diag`, `/screensaver`, `/focus`).
- `omasnap-ui`: Pure-Rust `tiny-skia` + `fontdue` framebuffer renderer on `/dev/graphics/fb0` (720×1280) with `/dev/input/event*` evdev touch input, `kewk.omasnap` Omarchy card UI, JetBrainsMono Nerd Font, and OSFX `.ttfx.gz` splash/screensaver playback.

## Build
```bash
# Check on host
cargo check

# Cross-compile static ARMv7 musl binaries (uses rust-lld, zero C toolchain required)
cargo build --release --target armv7-unknown-linux-musleabihf
```

## Stage 3 Ephemeral Test (Reverts on Reboot)
```bash
# Push binaries and assets to /data/local/tmp/omasnap/ via ADB (never touch /boot or /system before EDL backup)
# On device (adb root):
#   stop surfaceflinger && stop zygote
#   /data/local/tmp/omasnap/omasnapd &
#   OMASNAP_ASSETS_DIR=/data/local/tmp/omasnap/assets /data/local/tmp/omasnap/omasnap-ui
```
