use fontdue::{Font, FontSettings, Metrics};
use std::collections::HashMap;
use std::fs;
use std::path::Path;
use tiny_skia::Pixmap;

#[derive(Hash, PartialEq, Eq, Clone, Copy)]
struct GlyphKey {
    bold: bool,
    ch: char,
    px_tenths: u32,
}

struct CachedGlyph {
    metrics: Metrics,
    bitmap: Vec<u8>,
}

pub struct FontEngine {
    regular: Option<Font>,
    bold: Option<Font>,
    cache: HashMap<GlyphKey, CachedGlyph>,
}

impl FontEngine {
    pub fn load_from_dir(assets_dir: &Path) -> Self {
        let reg_path = assets_dir.join("fonts/JetBrainsMonoNF-Regular.ttf");
        let bold_path = assets_dir.join("fonts/JetBrainsMonoNF-Bold.ttf");

        let regular = fs::read(&reg_path)
            .ok()
            .and_then(|bytes| Font::from_bytes(bytes, FontSettings::default()).ok());
        let bold = fs::read(&bold_path)
            .ok()
            .and_then(|bytes| Font::from_bytes(bytes, FontSettings::default()).ok());

        if regular.is_none() {
            eprintln!(
                "omasnap-ui: warning: JetBrainsMonoNF-Regular.ttf not found at {}",
                reg_path.display()
            );
        }

        Self {
            regular,
            bold,
            cache: HashMap::with_capacity(512),
        }
    }

    pub fn measure_width(&mut self, text: &str, px: f32, bold: bool) -> f32 {
        let mut w = 0.0f32;
        for ch in text.chars() {
            if let Some(g) = self.glyph(ch, px, bold) {
                w += g.metrics.advance_width;
            } else {
                w += px * 0.6;
            }
        }
        w
    }

    pub fn draw_text(
        &mut self,
        pixmap: &mut Pixmap,
        text: &str,
        x: f32,
        baseline_y: f32,
        px: f32,
        bold: bool,
        rgba: [u8; 4],
    ) {
        let mut pen_x = x;
        for ch in text.chars() {
            let adv = self.draw_char(pixmap, ch, pen_x, baseline_y, px, bold, rgba);
            pen_x += adv;
        }
    }

    pub fn draw_text_centered(
        &mut self,
        pixmap: &mut Pixmap,
        text: &str,
        center_x: f32,
        baseline_y: f32,
        px: f32,
        bold: bool,
        rgba: [u8; 4],
    ) {
        let w = self.measure_width(text, px, bold);
        self.draw_text(pixmap, text, center_x - w * 0.5, baseline_y, px, bold, rgba);
    }

    pub fn draw_text_right(
        &mut self,
        pixmap: &mut Pixmap,
        text: &str,
        right_x: f32,
        baseline_y: f32,
        px: f32,
        bold: bool,
        rgba: [u8; 4],
    ) {
        let w = self.measure_width(text, px, bold);
        self.draw_text(pixmap, text, right_x - w, baseline_y, px, bold, rgba);
    }

    pub fn draw_char(
        &mut self,
        pixmap: &mut Pixmap,
        ch: char,
        x: f32,
        baseline_y: f32,
        px: f32,
        bold: bool,
        rgba: [u8; 4],
    ) -> f32 {
        let Some(glyph) = self.glyph(ch, px, bold) else {
            return px * 0.6;
        };
        let m = glyph.metrics;
        let gx0 = (x + m.xmin as f32).round() as i32;
        let gy0 = (baseline_y - (m.height as f32 + m.ymin as f32)).round() as i32;

        let pw = pixmap.width() as i32;
        let ph = pixmap.height() as i32;
        let data = pixmap.data_mut();

        let sr = rgba[0] as u32;
        let sg = rgba[1] as u32;
        let sb = rgba[2] as u32;
        let sa = rgba[3] as u32;

        for row in 0..m.height {
            let py = gy0 + row as i32;
            if py < 0 || py >= ph {
                continue;
            }
            for col in 0..m.width {
                let px_i = gx0 + col as i32;
                if px_i < 0 || px_i >= pw {
                    continue;
                }
                let cov = glyph.bitmap[row * m.width + col] as u32;
                if cov == 0 {
                    continue;
                }
                let alpha = (cov * sa) / 255;
                let inv = 255 - alpha;
                let idx = ((py * pw + px_i) * 4) as usize;
                // Premultiplied RGBA alpha blend
                data[idx] = ((sr * alpha + data[idx] as u32 * inv) / 255) as u8;
                data[idx + 1] = ((sg * alpha + data[idx + 1] as u32 * inv) / 255) as u8;
                data[idx + 2] = ((sb * alpha + data[idx + 2] as u32 * inv) / 255) as u8;
                data[idx + 3] = 255;
            }
        }

        m.advance_width
    }

    fn glyph(&mut self, ch: char, px: f32, bold: bool) -> Option<&CachedGlyph> {
        let key = GlyphKey {
            bold,
            ch,
            px_tenths: (px * 10.0).round() as u32,
        };
        if !self.cache.contains_key(&key) {
            let font = if bold {
                self.bold.as_ref().or(self.regular.as_ref())
            } else {
                self.regular.as_ref().or(self.bold.as_ref())
            }?;
            let (metrics, bitmap) = font.rasterize(ch, px);
            self.cache.insert(key, CachedGlyph { metrics, bitmap });
        }
        self.cache.get(&key)
    }
}
