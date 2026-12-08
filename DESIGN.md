# Omarchy FabScreen — Visual & UX Design Spec

Derived directly from `~/Work/omarchy-phone` ([ShellStyle.swift](file:///home/kewk/Work/omarchy-phone/ios/OmarchyPhone/ShellStyle.swift), [sim-1-menu-top.png](file:///home/kewk/Work/omarchy-phone/docs/evidence/b41/sim-1-menu-top.png), [paired-shell.png](file:///home/kewk/Work/omarchy-phone/docs/evidence/b42/paired-shell.png)) and Kewk's active Omarchy theme (`~/.local/state/omarchy/current/theme/colors.toml`).

## 1. Visual DNA (Matching Omarchy Phone)
- **100% Monospace Typography:** Clean monospace everywhere (no mixed sans/serif), clear hierarchy: bold primary metrics (temps, Z-height, progress %), regular labels, muted right-aligned metadata.
- **Flat Surface + Crisp Hairline Borders:** Zero glossy gradients or drop shadows. `8dp` rounded cards on `background` with `1dp` `muted` borders (`1.5dp` `accent` border on active/focused cards).
- **Top Omarchy Shell Bar (`surface`):**
  - Left: **3×3 grid menu button** (`accent`) + **workspace pill indicators** (`● ▬ ● ●`) representing the 4 faceplate workspaces: **1. Print**, **2. Control**, **3. Mesh**, **4. Console**.
  - Right: Active toolhead / state label + live clock (`foreground`).
- **Omarchy Menu Drawer (`sim-1-menu-top.png` style):**
  - Full-width hairline-divided rows with left monospace label and right chevron (`>` in `muted`, `▸` in `accent` for direct actions):
    - `Files (Local / USB)`
    - `Preheat & Filament`
    - `Bed Mesh (11×11)`
    - `Calibration & Z-Offset`
    - `Console (G-code)`
    - `System & Wi-Fi`
    - `Switch to Stock FabScreen`
- **Card Row Indicators (`paired-shell.png` style):**
  - Vertical left accent/muted bar (`|`) inside cards to mark active heaters, running jobs, or selected files.
- **Bottom Status Strip:**
  - Single muted monospace line (`SM2-A350 · 0.6mm · Marlin 4.4.16 · 192.168.1.109`) + settings gear icon on the right.

## 2. Live Theme Tokens (`colors.toml` Sync)
Exact same 6 clamped tokens as `omarchy-phone`'s `ThemeTokens`:
| Token | Source in `colors.toml` | Current Active Example | Role |
|---|---|---|---|
| `background` | `background` | `#05182e` | Main canvas |
| `surface` | `dark_background` | `#031222` | Top bar, sheets, menu header |
| `foreground` | `foreground` | `#f6dcac` | Primary monospace text |
| `accent` | `accent` | `#faa968` | Active borders, active pill, 3×3 menu icon, primary highlights |
| `muted` | `muted` | `#2a6b78` | Inactive card borders, dividers, secondary labels, chevrons |
| `selection` | `selection` | `#134e5a` | Pressed/selected row fill |

### Fixed Semantic Safety Colors (Never Overridden by Theme)
Just like `SemanticButtonStyle` in `omarchy-phone`:
- **Start / Confirm / Heat:** Fixed unmistakable green (`#028391` / `#1f9d55` with contrast outline if needed)
- **Emergency Stop / Cancel / Cool:** Fixed unmistakable red (`#f85525` / `#d9381e` with contrast outline if needed)

## 3. Native-First Architecture (D1 & D3 from Omarchy Phone)
- **Zero WebView / zero VNC lag:** Native Android views drawing directly from live printer state (fast on MSM8909 1 GB RAM).
- **Faithful Live Theme Sync:** Watches `~/.local/state/omarchy/current/theme/colors.toml` on `kewkarchy` and pushes the full palette (`background`, `dark_background`, `lighter_background`, `foreground`, `dark_foreground`, `accent`, `muted`, `selection`, `red`, `yellow`, `orange`, `green`, `cyan`, `blue`, `magenta`) to the faceplate so every Omarchy theme renders faithfully.
- **Traditional Omarchy Screensaver:** Native `Canvas` ASCII-logo / TTE-style terminal screensaver rendered in the active `colors.toml` palette when idle (with a subtle corner temp/progress readout while printing; tap anywhere to wake).
- **OmaSnap Boot / Splash Animation:** Terminal/ASCII-style `OMASNAP` logo that snaps cleanly in half (`OMA ⚡ SNAP`) and morphs into an ASCII Snapmaker 2.0 A350 3D printer in the same Omarchy style (works both as an instant in-app splash on launch AND exportable as a 720×1280 `bootanimation.zip`).
- **Live G-code Hologram Progress:** Parses the active `.gcode` toolpath (`G1 X Y Z E`) into a lightweight isometric/ASCII layer projection — completed layers render in `muted`, the active layer glows in `accent` with a live pulsing nozzle dot tracking real `(X, Y, Z)`, and remaining layers ghost faintly above it so you literally watch the actual part build up layer by layer on both the faceplate and the desktop bar widget.
- **OmaSnap Desktop Bar Widget (`kewk.omasnap` Omarchy Shell QML Plugin):** Native bar indicator (`⬡ IDLE 31°/29°` or `⬡ 240°/75° · 42%`) that opens a faithful Snapmaker-faceplate-proportioned popup card right on your Omarchy desktop — exact same OmaSnap UI (temps, jog, Z-offset, bed mesh, G-code console, macros), driven directly by `http://192.168.1.109:8081` with zero pixel-streaming lag and 100% live theme parity.
