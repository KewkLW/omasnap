use serde::Deserialize;
use tiny_skia::Color;

#[allow(dead_code)]
#[derive(Debug, Clone, Deserialize)]
pub struct ThemeJson {
    pub name: String,
    pub background: String,
    pub surface: String,
    pub foreground: String,
    pub accent: String,
    pub muted: String,
    pub selection: String,
    #[serde(default)]
    pub red: Option<String>,
    #[serde(default)]
    pub green: Option<String>,
    #[serde(default)]
    pub revision: u64,
}

#[derive(Debug, Clone)]
pub struct Theme {
    pub name: String,
    pub revision: u64,
    pub background: [u8; 4],
    pub surface: [u8; 4],
    pub foreground: [u8; 4],
    pub accent: [u8; 4],
    pub muted: [u8; 4],
    pub selection: [u8; 4],
    /// Fixed semantic safety colors (never overridden by theme per DESIGN.md)
    pub safety_green: [u8; 4],
    pub safety_red: [u8; 4],
}

impl Default for Theme {
    fn default() -> Self {
        Self {
            name: "retro-82".into(),
            revision: 0,
            background: [0x05, 0x18, 0x2e, 0xff],
            surface: [0x03, 0x12, 0x22, 0xff],
            foreground: [0xf6, 0xdc, 0xac, 0xff],
            accent: [0xfa, 0xa9, 0x68, 0xff],
            muted: [0x2a, 0x6b, 0x78, 0xff],
            selection: [0x13, 0x4e, 0x5a, 0xff],
            safety_green: [0x1f, 0x9d, 0x55, 0xff],
            safety_red: [0xf8, 0x55, 0x25, 0xff],
        }
    }
}

impl Theme {
    pub fn from_json(j: &ThemeJson) -> Self {
        let d = Self::default();
        Self {
            name: j.name.clone(),
            revision: j.revision,
            background: parse_hex(&j.background, d.background),
            surface: parse_hex(&j.surface, d.surface),
            foreground: parse_hex(&j.foreground, d.foreground),
            accent: parse_hex(&j.accent, d.accent),
            muted: parse_hex(&j.muted, d.muted),
            selection: parse_hex(&j.selection, d.selection),
            safety_green: d.safety_green,
            safety_red: d.safety_red,
        }
    }

    pub fn skia(rgba: [u8; 4]) -> Color {
        Color::from_rgba8(rgba[0], rgba[1], rgba[2], rgba[3])
    }

    #[allow(dead_code)]
    pub fn with_alpha(mut rgba: [u8; 4], alpha: u8) -> [u8; 4] {
        rgba[3] = alpha;
        rgba
    }
}

fn parse_hex(s: &str, fallback: [u8; 4]) -> [u8; 4] {
    let hex = s.trim().trim_start_matches('#');
    if hex.len() != 6 {
        return fallback;
    }
    let r = u8::from_str_radix(&hex[0..2], 16).ok();
    let g = u8::from_str_radix(&hex[2..4], 16).ok();
    let b = u8::from_str_radix(&hex[4..6], 16).ok();
    match (r, g, b) {
        (Some(r), Some(g), Some(b)) => [r, g, b, 0xFF],
        _ => fallback,
    }
}
