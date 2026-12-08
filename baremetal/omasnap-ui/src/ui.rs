use crate::api::PrinterStatus;
use crate::font::FontEngine;
use crate::theme::Theme;
use tiny_skia::{
    FillRule, Paint, Path, PathBuilder, Pixmap, Rect, Stroke, Transform,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Workspace {
    Print = 0,
    Control = 1,
    Mesh = 2,
    Console = 3,
}

#[derive(Debug, Clone)]
pub enum UiAction {
    SwitchWorkspace(Workspace),
    ToggleMenu,
    CloseMenu,
    SendGcode(String),
    SetJogStep(f32),
    OpenScreensaver,
}

#[derive(Debug, Clone)]
struct HitZone {
    x: f32,
    y: f32,
    w: f32,
    h: f32,
    action: UiAction,
}

impl HitZone {
    fn contains(&self, px: f32, py: f32) -> bool {
        px >= self.x && px <= self.x + self.w && py >= self.y && py <= self.y + self.h
    }
}

pub struct UiState {
    pub workspace: Workspace,
    pub menu_open: bool,
    pub jog_step: f32,
    pub status: PrinterStatus,
    pub logs: Vec<String>,
    pub last_action: String,
    hit_zones: Vec<HitZone>,
}

impl Default for UiState {
    fn default() -> Self {
        Self {
            workspace: Workspace::Print,
            menu_open: false,
            jog_step: 1.0,
            status: PrinterStatus::default(),
            logs: vec!["OmaSnap Bare-Metal v0.5.0 — Direct fb0 + evdev".into()],
            last_action: "Ready".into(),
            hit_zones: Vec::with_capacity(32),
        }
    }
}

impl UiState {
    pub fn hit_test(&self, x: f32, y: f32) -> Option<UiAction> {
        for zone in self.hit_zones.iter().rev() {
            if zone.contains(x, y) {
                return Some(zone.action.clone());
            }
        }
        None
    }

    pub fn render(&mut self, pixmap: &mut Pixmap, fonts: &mut FontEngine, theme: &Theme) {
        self.hit_zones.clear();
        let w = pixmap.width() as f32;
        let h = pixmap.height() as f32;

        // Main flat canvas
        pixmap.fill(Theme::skia(theme.background));

        // 1. Top Omarchy Shell Bar (surface)
        let top_h = 84.0;
        fill_rect(pixmap, 0.0, 0.0, w, top_h, theme.surface);
        fill_rect(pixmap, 0.0, top_h - 1.5, w, 1.5, theme.muted);

        // 3x3 Grid Menu Button (accent)
        draw_grid_icon(pixmap, 28.0, 26.0, 32.0, theme.accent);
        self.hit_zones.push(HitZone {
            x: 8.0,
            y: 4.0,
            w: 76.0,
            h: 76.0,
            action: UiAction::ToggleMenu,
        });

        // Workspace pill indicators (● ▬ ● ●) for 1.Print, 2.Control, 3.Mesh, 4.Console
        let ws_list = [
            Workspace::Print,
            Workspace::Control,
            Workspace::Mesh,
            Workspace::Console,
        ];
        let mut pill_x = 104.0;
        for ws in ws_list {
            let active = self.workspace == ws && !self.menu_open;
            let pw = if active { 44.0 } else { 16.0 };
            let ph = 14.0;
            let py = (top_h - ph) * 0.5;
            let col = if active { theme.accent } else { theme.muted };
            fill_rounded_rect(pixmap, pill_x, py, pw, ph, 7.0, col);
            self.hit_zones.push(HitZone {
                x: pill_x - 10.0,
                y: 8.0,
                w: pw + 20.0,
                h: top_h - 16.0,
                action: UiAction::SwitchWorkspace(ws),
            });
            pill_x += pw + 18.0;
        }

        // Right-aligned status badge
        let badge = if self.status.connected {
            "SERIAL LIVE"
        } else {
            "OFFLINE"
        };
        let badge_col = if self.status.connected {
            theme.accent
        } else {
            theme.muted
        };
        fonts.draw_text_right(pixmap, badge, w - 24.0, 50.0, 22.0, true, badge_col);

        // 2. Main content area
        let content_top = top_h + 20.0;
        let footer_h = 56.0;
        let content_bottom = h - footer_h - 12.0;

        if self.menu_open {
            self.render_menu_drawer(pixmap, fonts, theme, content_top, w);
        } else {
            match self.workspace {
                Workspace::Print => {
                    self.render_print_workspace(pixmap, fonts, theme, content_top, w);
                }
                Workspace::Control => {
                    self.render_control_workspace(pixmap, fonts, theme, content_top, w);
                }
                Workspace::Mesh => {
                    self.render_mesh_workspace(pixmap, fonts, theme, content_top, w);
                }
                Workspace::Console => {
                    self.render_console_workspace(
                        pixmap,
                        fonts,
                        theme,
                        content_top,
                        content_bottom,
                        w,
                    );
                }
            }
        }

        // 3. Bottom Status Strip
        let fy = h - footer_h;
        fill_rect(pixmap, 0.0, fy, w, footer_h, theme.surface);
        fill_rect(pixmap, 0.0, fy, w, 1.5, theme.muted);
        let footer_left = format!("SM2-A350 · 0.6mm · Marlin 4.4.16 · {}", theme.name);
        fonts.draw_text(pixmap, &footer_left, 24.0, fy + 36.0, 19.0, false, theme.muted);
        fonts.draw_text_right(pixmap, ":8081", w - 24.0, fy + 36.0, 19.0, true, theme.accent);
    }

    fn render_print_workspace(
        &mut self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        theme: &Theme,
        top: f32,
        w: f32,
    ) {
        let pad = 24.0;
        let gap = 18.0;
        let half_w = (w - pad * 2.0 - gap) * 0.5;
        let card_h = 184.0;

        // Nozzle Card
        let nozzle_active = self.status.nozzle_target > 0;
        draw_card(pixmap, pad, top, half_w, card_h, theme, nozzle_active);
        fonts.draw_text(pixmap, "NOZZLE", pad + 26.0, top + 40.0, 22.0, true, theme.muted);
        let nz_str = format!("{}°C", self.status.nozzle);
        fonts.draw_text(pixmap, &nz_str, pad + 26.0, top + 114.0, 56.0, true, theme.foreground);
        let nz_tgt = format!("target {}°C", self.status.nozzle_target);
        fonts.draw_text(
            pixmap,
            &nz_tgt,
            pad + 26.0,
            top + 156.0,
            22.0,
            false,
            if nozzle_active { theme.accent } else { theme.muted },
        );

        // Bed Card
        let bx = pad + half_w + gap;
        let bed_active = self.status.bed_target > 0;
        draw_card(pixmap, bx, top, half_w, card_h, theme, bed_active);
        fonts.draw_text(pixmap, "HEATED BED", bx + 26.0, top + 40.0, 22.0, true, theme.muted);
        let bd_str = format!("{}°C", self.status.bed);
        fonts.draw_text(pixmap, &bd_str, bx + 26.0, top + 114.0, 56.0, true, theme.foreground);
        let bd_tgt = format!("target {}°C", self.status.bed_target);
        fonts.draw_text(
            pixmap,
            &bd_tgt,
            bx + 26.0,
            top + 156.0,
            22.0,
            false,
            if bed_active { theme.accent } else { theme.muted },
        );

        // Position Card
        let pos_y = top + card_h + gap;
        let pos_h = 132.0;
        draw_card(pixmap, pad, pos_y, w - pad * 2.0, pos_h, theme, false);
        fonts.draw_text(pixmap, "TOOLHEAD POSITION", pad + 26.0, pos_y + 38.0, 20.0, true, theme.muted);
        let pos_str = format!(
            "X:{:6.1}   Y:{:6.1}   Z:{:6.2}",
            self.status.x, self.status.y, self.status.z
        );
        fonts.draw_text(pixmap, &pos_str, pad + 26.0, pos_y + 96.0, 32.0, true, theme.foreground);

        // Quick Actions Card
        let act_y = pos_y + pos_h + gap;
        let btn_h = 84.0;

        self.draw_button(
            pixmap,
            fonts,
            theme,
            pad,
            act_y,
            half_w,
            btn_h,
            "PREHEAT PLA",
            "M104 S205 / M140 S60",
            theme.safety_green,
            UiAction::SendGcode("M104 S205\nM140 S60".into()),
        );
        self.draw_button(
            pixmap,
            fonts,
            theme,
            bx,
            act_y,
            half_w,
            btn_h,
            "PREHEAT PETG",
            "M104 S240 / M140 S75",
            theme.accent,
            UiAction::SendGcode("M104 S240\nM140 S75".into()),
        );

        let row2_y = act_y + btn_h + gap;
        self.draw_button(
            pixmap,
            fonts,
            theme,
            pad,
            row2_y,
            half_w,
            btn_h,
            "COOLDOWN",
            "M104 S0 / M140 S0",
            theme.muted,
            UiAction::SendGcode("M104 S0\nM140 S0".into()),
        );
        self.draw_button(
            pixmap,
            fonts,
            theme,
            bx,
            row2_y,
            half_w,
            btn_h,
            "HOME ALL",
            "G28",
            theme.muted,
            UiAction::SendGcode("G28".into()),
        );

        // Fixed Semantic Safety Emergency Stop (never overridden by theme)
        let estop_y = row2_y + btn_h + gap + 12.0;
        self.draw_button(
            pixmap,
            fonts,
            theme,
            pad,
            estop_y,
            w - pad * 2.0,
            92.0,
            "EMERGENCY STOP (M112)",
            "IMMEDIATE HALT · HEATERS & MOTION OFF",
            theme.safety_red,
            UiAction::SendGcode("M112".into()),
        );

        // Status note
        let note_y = estop_y + 124.0;
        fonts.draw_text(
            pixmap,
            &format!("› {}", self.last_action),
            pad + 8.0,
            note_y,
            21.0,
            false,
            theme.muted,
        );
    }

    fn render_control_workspace(
        &mut self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        theme: &Theme,
        top: f32,
        w: f32,
    ) {
        let pad = 24.0;
        let gap = 14.0;

        fonts.draw_text(pixmap, "JOG STEP (MM)", pad, top + 28.0, 22.0, true, theme.muted);
        let steps = [0.1f32, 1.0, 10.0, 50.0];
        let sw = (w - pad * 2.0 - gap * 3.0) / 4.0;
        for (i, &s) in steps.iter().enumerate() {
            let sx = pad + (i as f32) * (sw + gap);
            let sy = top + 44.0;
            let active = (self.jog_step - s).abs() < 0.01;
            let border = if active { theme.accent } else { theme.muted };
            let fill = if active { theme.selection } else { theme.surface };
            fill_rounded_rect(pixmap, sx, sy, sw, 64.0, 8.0, fill);
            stroke_rounded_rect(pixmap, sx, sy, sw, 64.0, 8.0, if active { 2.0 } else { 1.0 }, border);
            fonts.draw_text_centered(
                pixmap,
                &format!("{}", s),
                sx + sw * 0.5,
                sy + 41.0,
                26.0,
                true,
                if active { theme.accent } else { theme.foreground },
            );
            self.hit_zones.push(HitZone {
                x: sx,
                y: sy,
                w: sw,
                h: 64.0,
                action: UiAction::SetJogStep(s),
            });
        }

        let pad_y = top + 140.0;
        let bw = 152.0;
        let bh = 96.0;
        let d = self.jog_step;

        // XY D-pad + Z column
        self.draw_button(pixmap, fonts, theme, pad + bw + gap, pad_y, bw, bh, "Y+", &format!("+{}", d), theme.muted, UiAction::SendGcode(format!("G91\nG0 Y{} F3000\nG90", d)));
        self.draw_button(pixmap, fonts, theme, pad, pad_y + bh + gap, bw, bh, "X-", &format!("-{}", d), theme.muted, UiAction::SendGcode(format!("G91\nG0 X-{} F3000\nG90", d)));
        self.draw_button(pixmap, fonts, theme, pad + bw + gap, pad_y + bh + gap, bw, bh, "HOME", "G28", theme.accent, UiAction::SendGcode("G28".into()));
        self.draw_button(pixmap, fonts, theme, pad + (bw + gap) * 2.0, pad_y + bh + gap, bw, bh, "X+", &format!("+{}", d), theme.muted, UiAction::SendGcode(format!("G91\nG0 X{} F3000\nG90", d)));
        self.draw_button(pixmap, fonts, theme, pad + bw + gap, pad_y + (bh + gap) * 2.0, bw, bh, "Y-", &format!("-{}", d), theme.muted, UiAction::SendGcode(format!("G91\nG0 Y-{} F3000\nG90", d)));

        let zx = w - pad - 156.0;
        self.draw_button(pixmap, fonts, theme, zx, pad_y, 156.0, bh, "Z+", &format!("+{}", d), theme.accent, UiAction::SendGcode(format!("G91\nG0 Z{} F900\nG90", d)));
        self.draw_button(pixmap, fonts, theme, zx, pad_y + (bh + gap) * 2.0, 156.0, bh, "Z-", &format!("-{}", d), theme.accent, UiAction::SendGcode(format!("G91\nG0 Z-{} F900\nG90", d)));

        let bottom_y = pad_y + (bh + gap) * 3.0 + 24.0;
        self.draw_button(
            pixmap,
            fonts,
            theme,
            pad,
            bottom_y,
            w - pad * 2.0,
            82.0,
            "DISABLE STEPPERS",
            "M84",
            theme.muted,
            UiAction::SendGcode("M84".into()),
        );
    }

    fn render_mesh_workspace(
        &mut self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        theme: &Theme,
        top: f32,
        w: f32,
    ) {
        let pad = 24.0;
        let card_h = 540.0;
        draw_card(pixmap, pad, top, w - pad * 2.0, card_h, theme, true);
        fonts.draw_text(pixmap, "BED MESH (11×11)", pad + 26.0, top + 40.0, 24.0, true, theme.accent);
        fonts.draw_text(pixmap, "A350 320×350mm Build Plate", pad + 26.0, top + 72.0, 19.0, false, theme.muted);

        // 11x11 wireframe probe grid preview
        let grid_x = pad + 56.0;
        let grid_y = top + 104.0;
        let grid_w = w - pad * 2.0 - 112.0;
        let grid_h = 390.0;
        let step_x = grid_w / 10.0;
        let step_y = grid_h / 10.0;
        for i in 0..11 {
            let x = grid_x + (i as f32) * step_x;
            let y = grid_y + (i as f32) * step_y;
            fill_rect(pixmap, x, grid_y, 1.0, grid_h, theme.muted);
            fill_rect(pixmap, grid_x, y, grid_w, 1.0, theme.muted);
        }
        for r in 0..11 {
            for c in 0..11 {
                let cx = grid_x + (c as f32) * step_x;
                let cy = grid_y + (r as f32) * step_y;
                fill_rounded_rect(pixmap, cx - 3.0, cy - 3.0, 6.0, 6.0, 3.0, theme.accent);
            }
        }

        let by = top + card_h + 20.0;
        self.draw_button(
            pixmap,
            fonts,
            theme,
            pad,
            by,
            w - pad * 2.0,
            84.0,
            "RUN AUTO-LEVEL MESH",
            "G1029 A",
            theme.safety_green,
            UiAction::SendGcode("G1029 A".into()),
        );
        self.draw_button(
            pixmap,
            fonts,
            theme,
            pad,
            by + 102.0,
            w - pad * 2.0,
            84.0,
            "QUERY MESH REPORT",
            "M420 V",
            theme.muted,
            UiAction::SendGcode("M420 V".into()),
        );
    }

    fn render_console_workspace(
        &mut self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        theme: &Theme,
        top: f32,
        bottom: f32,
        w: f32,
    ) {
        let pad = 24.0;
        let btn_row_h = 74.0;
        let log_h = (bottom - top - btn_row_h - 20.0).max(200.0);

        draw_card(pixmap, pad, top, w - pad * 2.0, log_h, theme, false);
        fonts.draw_text(pixmap, "SSTP / G-CODE CONSOLE", pad + 24.0, top + 36.0, 20.0, true, theme.accent);

        let line_h = 28.0;
        let max_lines = ((log_h - 60.0) / line_h).max(1.0) as usize;
        let start = self.logs.len().saturating_sub(max_lines);
        for (idx, line) in self.logs[start..].iter().enumerate() {
            let ly = top + 72.0 + (idx as f32) * line_h;
            let col = if line.starts_with("TX>") {
                theme.accent
            } else if line.starts_with("RX<") {
                theme.foreground
            } else {
                theme.muted
            };
            let clipped: String = line.chars().take(48).collect();
            fonts.draw_text(pixmap, &clipped, pad + 24.0, ly, 19.0, false, col);
        }

        let by = top + log_h + 16.0;
        let gap = 12.0;
        let macros = ["M105", "M114", "M503", "G28"];
        let bw = (w - pad * 2.0 - gap * 3.0) / 4.0;
        for (i, cmd) in macros.iter().enumerate() {
            let bx = pad + (i as f32) * (bw + gap);
            self.draw_button(
                pixmap,
                fonts,
                theme,
                bx,
                by,
                bw,
                btn_row_h,
                cmd,
                "",
                theme.muted,
                UiAction::SendGcode((*cmd).to_string()),
            );
        }
    }

    fn render_menu_drawer(
        &mut self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        theme: &Theme,
        top: f32,
        w: f32,
    ) {
        let pad = 24.0;
        let rows: [(&str, &str, UiAction); 6] = [
            ("Print & Heaters", ">", UiAction::SwitchWorkspace(Workspace::Print)),
            ("Control & Jog", ">", UiAction::SwitchWorkspace(Workspace::Control)),
            ("Bed Mesh (11×11)", ">", UiAction::SwitchWorkspace(Workspace::Mesh)),
            ("Console (G-code)", ">", UiAction::SwitchWorkspace(Workspace::Console)),
            ("Launch Screensaver (TTFX)", "▸", UiAction::OpenScreensaver),
            ("Close Menu", "✕", UiAction::CloseMenu),
        ];

        let row_h = 88.0;
        for (i, (label, chevron, action)) in rows.iter().enumerate() {
            let ry = top + (i as f32) * row_h;
            fill_rect(pixmap, pad, ry, w - pad * 2.0, row_h - 2.0, theme.surface);
            fill_rect(pixmap, pad, ry + row_h - 2.0, w - pad * 2.0, 1.5, theme.muted);
            fonts.draw_text(pixmap, label, pad + 24.0, ry + 54.0, 26.0, false, theme.foreground);
            let chev_col = if *chevron == "▸" {
                theme.accent
            } else {
                theme.muted
            };
            fonts.draw_text_right(pixmap, chevron, w - pad - 24.0, ry + 54.0, 28.0, true, chev_col);
            self.hit_zones.push(HitZone {
                x: pad,
                y: ry,
                w: w - pad * 2.0,
                h: row_h,
                action: action.clone(),
            });
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn draw_button(
        &mut self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        theme: &Theme,
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        title: &str,
        sub: &str,
        border_col: [u8; 4],
        action: UiAction,
    ) {
        fill_rounded_rect(pixmap, x, y, w, h, 8.0, theme.surface);
        stroke_rounded_rect(pixmap, x, y, w, h, 8.0, 1.5, border_col);
        // Left vertical bar indicator (|)
        fill_rounded_rect(pixmap, x + 8.0, y + 14.0, 4.0, h - 28.0, 2.0, border_col);

        if sub.is_empty() {
            fonts.draw_text_centered(
                pixmap,
                title,
                x + w * 0.5,
                y + h * 0.5 + 9.0,
                24.0,
                true,
                theme.foreground,
            );
        } else {
            fonts.draw_text(pixmap, title, x + 24.0, y + h * 0.45, 24.0, true, theme.foreground);
            fonts.draw_text(pixmap, sub, x + 24.0, y + h * 0.78, 17.0, false, border_col);
        }

        self.hit_zones.push(HitZone {
            x,
            y,
            w,
            h,
            action,
        });
    }
}

fn draw_card(
    pixmap: &mut Pixmap,
    x: f32,
    y: f32,
    w: f32,
    h: f32,
    theme: &Theme,
    active: bool,
) {
    let border_col = if active { theme.accent } else { theme.muted };
    let border_w = if active { 2.0 } else { 1.0 };
    fill_rounded_rect(pixmap, x, y, w, h, 8.0, theme.surface);
    stroke_rounded_rect(pixmap, x, y, w, h, 8.0, border_w, border_col);
    // Omarchy card vertical left bar indicator
    fill_rounded_rect(pixmap, x + 10.0, y + 18.0, 4.0, h - 36.0, 2.0, border_col);
}

fn draw_grid_icon(pixmap: &mut Pixmap, x: f32, y: f32, size: f32, color: [u8; 4]) {
    let cell = size / 3.0;
    let dot = cell * 0.62;
    for r in 0..3 {
        for c in 0..3 {
            let dx = x + (c as f32) * cell;
            let dy = y + (r as f32) * cell;
            fill_rounded_rect(pixmap, dx, dy, dot, dot, 2.0, color);
        }
    }
}

fn fill_rect(pixmap: &mut Pixmap, x: f32, y: f32, w: f32, h: f32, color: [u8; 4]) {
    if let Some(rect) = Rect::from_xywh(x, y, w, h) {
        let mut paint = Paint::default();
        paint.set_color(Theme::skia(color));
        pixmap.fill_rect(rect, &paint, Transform::identity(), None);
    }
}

fn fill_rounded_rect(
    pixmap: &mut Pixmap,
    x: f32,
    y: f32,
    w: f32,
    h: f32,
    r: f32,
    color: [u8; 4],
) {
    if let Some(path) = rounded_rect_path(x, y, w, h, r) {
        let mut paint = Paint::default();
        paint.set_color(Theme::skia(color));
        paint.anti_alias = true;
        pixmap.fill_path(&path, &paint, FillRule::Winding, Transform::identity(), None);
    }
}

fn stroke_rounded_rect(
    pixmap: &mut Pixmap,
    x: f32,
    y: f32,
    w: f32,
    h: f32,
    r: f32,
    width: f32,
    color: [u8; 4],
) {
    if let Some(path) = rounded_rect_path(x, y, w, h, r) {
        let mut paint = Paint::default();
        paint.set_color(Theme::skia(color));
        paint.anti_alias = true;
        let stroke = Stroke {
            width,
            ..Stroke::default()
        };
        pixmap.stroke_path(&path, &paint, &stroke, Transform::identity(), None);
    }
}

fn rounded_rect_path(x: f32, y: f32, w: f32, h: f32, r: f32) -> Option<Path> {
    let r = r.min(w * 0.5).min(h * 0.5);
    let mut pb = PathBuilder::new();
    pb.move_to(x + r, y);
    pb.line_to(x + w - r, y);
    pb.quad_to(x + w, y, x + w, y + r);
    pb.line_to(x + w, y + h - r);
    pb.quad_to(x + w, y + h, x + w - r, y + h);
    pb.line_to(x + r, y + h);
    pb.quad_to(x, y + h, x, y + h - r);
    pb.line_to(x, y + r);
    pb.quad_to(x, y, x + r, y);
    pb.close();
    pb.finish()
}
