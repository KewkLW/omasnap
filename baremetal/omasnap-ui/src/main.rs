mod api;
mod fb;
mod font;
mod input;
mod theme;
mod ttfx;
mod ui;

use api::DaemonClient;
use fb::Framebuffer;
use font::FontEngine;
use input::{TouchEvent, TouchInput};
use std::env;
use std::path::{Path, PathBuf};
use std::thread;
use std::time::{Duration, Instant};
use theme::Theme;
use tiny_skia::Pixmap;
use ttfx::{TtfxPlayer, TtfxStream};
use ui::{UiAction, UiState};

const IDLE_SCREENSAVER_SECS: u64 = 90;

fn main() {
    let fb_path = env::var("OMASNAP_FB_DEV").ok();
    let touch_path = env::var("OMASNAP_TOUCH_DEV").ok();
    let daemon_addr = env::var("OMASNAP_DAEMON").unwrap_or_else(|_| "127.0.0.1:8081".into());
    let assets_dir = resolve_assets_dir();
    let state_dir = env::var("OMASNAP_STATE_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|_| PathBuf::from("/data/local/tmp/omasnap"));

    eprintln!(
        "omasnap-ui 0.5.0 starting (daemon={}, assets={})",
        daemon_addr,
        assets_dir.display()
    );

    let mut fb = match Framebuffer::open(fb_path.as_deref()) {
        Ok(f) => Some(f),
        Err(e) => {
            eprintln!("omasnap-ui: fb0 unavailable ({}), running headless 720x1280", e);
            None
        }
    };

    let (w, h) = match &fb {
        Some(f) => (f.width(), f.height()),
        None => (720, 1280),
    };

    let mut pixmap = Pixmap::new(w, h).expect("allocate pixmap");
    let mut fonts = FontEngine::load_from_dir(&assets_dir);
    let mut touch = TouchInput::open_auto(w, h, touch_path.as_deref());
    let daemon = DaemonClient::new(daemon_addr);

    let mut theme = Theme::default();
    let mut ui_state = UiState::default();

    // Load splash & screensaver OSFX streams
    let splash_path = assets_dir.join("ttfx/splash.ttfx.gz");
    let mut active_ttfx: Option<TtfxPlayer> = TtfxStream::load(&splash_path)
        .ok()
        .map(|s| TtfxPlayer::new(s, false));
    let mut screensaver_active = false;

    let mut last_input = Instant::now();
    let mut last_poll = Instant::now() - Duration::from_secs(5);
    let frame_budget = Duration::from_micros(16_667); // 60 FPS target

    loop {
        let frame_start = Instant::now();

        // 1. Poll evdev touch events
        if let Some(ref mut input) = touch {
            for ev in input.poll() {
                last_input = Instant::now();
                if let TouchEvent::Down(tx, ty) = ev {
                    if active_ttfx.is_some() {
                        active_ttfx = None;
                        screensaver_active = false;
                        continue;
                    }
                    if let Some(action) = ui_state.hit_test(tx, ty) {
                        match action {
                            UiAction::SwitchWorkspace(ws) => {
                                ui_state.workspace = ws;
                                ui_state.menu_open = false;
                            }
                            UiAction::ToggleMenu => {
                                ui_state.menu_open = !ui_state.menu_open;
                            }
                            UiAction::CloseMenu => {
                                ui_state.menu_open = false;
                            }
                            UiAction::SetJogStep(step) => {
                                ui_state.jog_step = step;
                            }
                            UiAction::SendGcode(cmd) => {
                                let ok = daemon.send_gcode(&cmd);
                                ui_state.last_action = if ok {
                                    format!("TX: {}", cmd.replace('\n', " ; "))
                                } else {
                                    "Daemon offline".into()
                                };
                            }
                            UiAction::OpenScreensaver => {
                                ui_state.menu_open = false;
                                if let Some(player) = load_screensaver(&assets_dir, &state_dir) {
                                    active_ttfx = Some(player);
                                    screensaver_active = true;
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Poll omasnapd (:8081) at ~2 Hz
        if last_poll.elapsed() >= Duration::from_millis(500) {
            last_poll = Instant::now();
            if let Some(st) = daemon.fetch_status() {
                ui_state.status = st;
            }
            if let Some(tj) = daemon.fetch_theme() {
                if tj.revision != theme.revision {
                    theme = Theme::from_json(&tj);
                }
            }
            if ui_state.workspace == ui::Workspace::Console {
                if let Some(logs) = daemon.fetch_logs() {
                    ui_state.logs = logs;
                }
            }
        }

        // 3. Idle screensaver trigger (90s)
        if active_ttfx.is_none()
            && !screensaver_active
            && last_input.elapsed() >= Duration::from_secs(IDLE_SCREENSAVER_SECS)
        {
            if let Some(player) = load_screensaver(&assets_dir, &state_dir) {
                active_ttfx = Some(player);
                screensaver_active = true;
            }
        }

        // 4. Render frame (TTFX splash/screensaver or Omarchy card UI)
        if let Some(ref player) = active_ttfx {
            if player.is_finished() {
                active_ttfx = None;
                screensaver_active = false;
                ui_state.render(&mut pixmap, &mut fonts, &theme);
            } else {
                let footer = if screensaver_active {
                    Some(format!(
                        "NOZZLE {}°C / BED {}°C  ·  TAP TO WAKE",
                        ui_state.status.nozzle, ui_state.status.bed
                    ))
                } else {
                    None
                };
                player.render(&mut pixmap, &mut fonts, footer.as_deref(), theme.muted);
            }
        } else {
            ui_state.render(&mut pixmap, &mut fonts, &theme);
        }

        // 5. Present to /dev/graphics/fb0 (720x1280x32 double-buffered)
        if let Some(ref mut f) = fb {
            f.present_rgba(pixmap.data(), w, h);
        }

        let elapsed = frame_start.elapsed();
        if elapsed < frame_budget {
            thread::sleep(frame_budget - elapsed);
        }
    }
}

fn load_screensaver(assets_dir: &Path, state_dir: &Path) -> Option<TtfxPlayer> {
    let custom = state_dir.join("custom-saver.ttfx.gz");
    if custom.exists() {
        if let Ok(stream) = TtfxStream::load(&custom) {
            return Some(TtfxPlayer::new(stream, true));
        }
    }
    let bundled = assets_dir.join("ttfx/saver.ttfx.gz");
    TtfxStream::load(&bundled)
        .ok()
        .map(|s| TtfxPlayer::new(s, true))
}

fn resolve_assets_dir() -> PathBuf {
    if let Ok(p) = env::var("OMASNAP_ASSETS_DIR") {
        return PathBuf::from(p);
    }
    for candidate in [
        "/data/local/tmp/omasnap/assets",
        "/system/etc/omasnap/assets",
        "../omasnap/assets",
        "./assets",
    ] {
        let p = PathBuf::from(candidate);
        if p.exists() {
            return p;
        }
    }
    PathBuf::from("/data/local/tmp/omasnap/assets")
}
