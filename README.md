# OmaSnap — Omarchy Operating Shell for Snapmaker 2.0 A350

> [!TIP]
> **Safe, Zero-Brick-Risk Daily Driver**
>
> This is the **safe option** with **no risk of bricking your touchscreen** while we work on the experimental full bare-metal Rust OS over in **[KewkLW/omasnap-os](https://github.com/KewkLW/omasnap-os)** (currently untested and waiting on a spare touchscreen).
>
> OmaSnap installs as a normal side-by-side app (`com.omarchy.omasnap`), **never touches `/boot`, `/recovery`, or `/system`**, leaves Stock `FabScreen` 1 tap away, and can be uninstalled cleanly at any time.

Custom Omarchy-themed touchscreen shell, persistent zero-timeout direct `/dev/ttyHSL1` SSTP printer engine, and companion Omarchy desktop bar plugin for the **Snapmaker 2.0 A350** (Qualcomm MSM8909, Android 7.1.2, `720×1280`).

## Screenshots

| Desktop Bar Widget (`kewk.omasnap`) | Desktop Faceplate Popup |
|---|---|
| ![Bar Widget](screenshots/bar-widget.png) | ![Desktop Popup](screenshots/desktop-popup.png) |

| Physical Faceplate Dashboard | Physical Faceplate Menu |
|---|---|
| ![Faceplate Dashboard](screenshots/faceplate-dashboard.jpg) | ![Faceplate Menu](screenshots/faceplate-menu.jpg) |

## Companion Omarchy Desktop Bar Plugin
The Omarchy Shell bar widget (`kewk.omasnap`) lives in its own plugin repository so it installs directly with `omarchy plugin add`:
- **Repo:** **[KewkLW/omasnap-plugin](https://github.com/KewkLW/omasnap-plugin)**
```bash
omarchy plugin add https://github.com/KewkLW/omasnap-plugin.git --enable
omarchy bar put kewk.omasnap --section right
```

## Features (v0.6.3)
- **Zero-Brick Side-by-Side Install:** Never touches `/boot`, `/recovery`, or `/system`; Stock `FabScreen` stays 1 tap away.
- **Direct `/dev/ttyHSL1` SSTP Engine:** Live 1 Hz Nozzle/Bed temps & XYZ coordinates, Preheat/Cool/Home, Jog, and Native Print Runner with Marlin `ok` handshaking (zero 5-second Wi-Fi session timeouts).
- **Live Stream Z-Offset:** Deterministic `zOffset` applied directly to absolute `G0/G1 Z` moves as they stream (adjustable live in `CTRL` or via `POST :8081/zoffset?v=-0.15`).
- **Auto-Showing Live 3D G-code Hologram + Live Goal Bar:** Automatically renders completed layers, active glowing layer, upcoming ghosted silhouette, and live nozzle cursor on the main `PRINT` tab during prints.
- **Faithful Omarchy Design:** Bundled `JetBrainsMono Nerd Font`, all **24 Omarchy themes** selectable on-device + live desktop `colors.toml` sync, and full-height `46×44` real **`ttfx`** splash (`slice --takeover`) & screensaver (`beams --takeover`).
- **1-Command Wi-Fi OTA:** `./bin/omasnap-deploy` builds and pushes straight to `http://192.168.1.109:8081/install`; `./bin/omasnap-deploy theme` syncs your active desktop theme.

## Repository Layout
- `omasnap/` — Active Android faceplate OS (`com.omarchy.omasnap`)
- `bootstrap/` — Zero-keyboard Wi-Fi `.bin` bootstrapper (`com.omarchy.bootstrap`)
- `baremetal/` — Pointer to the standalone experimental bare-metal Rust OS repo: **[KewkLW/omasnap-os](https://github.com/KewkLW/omasnap-os)** *(untested, awaiting spare touchscreen)*
- `branding/` & `bin/record-ttfx` — Half-block `▄█▀` art & `ttfx` truecolor ANSI frame recorder
- `docs/piezo-mount-3d.html` — Interactive Three.js 3D viewer for the DIY under-bed Piezo Z-probe mount
- `DESIGN.md` — Visual & UX design spec derived from `omarchy-phone`
