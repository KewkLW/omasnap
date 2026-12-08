use crate::font::FontEngine;
use flate2::read::GzDecoder;
use std::fs::File;
use std::io::{self, BufReader, Read};
use std::path::Path;
use std::time::Instant;
use tiny_skia::{Color, Pixmap};

pub struct TtfxCell {
    pub x: u8,
    pub y: u8,
    pub r: u8,
    pub g: u8,
    pub b: u8,
    pub ch: char,
}

pub struct TtfxFrame {
    pub cells: Vec<TtfxCell>,
}

/// Pure-Rust player for Omarchy OSFX `.ttfx.gz` truecolor ANSI animation streams.
pub struct TtfxStream {
    pub cols: u16,
    pub rows: u16,
    pub fps: u16,
    pub frames: Vec<TtfxFrame>,
}

impl TtfxStream {
    pub fn load(path: &Path) -> io::Result<Self> {
        let file = File::open(path)?;
        let mut gz = BufReader::new(GzDecoder::new(file));

        let mut magic = [0u8; 4];
        gz.read_exact(&mut magic)?;
        if &magic != b"OSFX" {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "invalid OSFX magic",
            ));
        }

        let cols = read_u16_be(&mut gz)?;
        let rows = read_u16_be(&mut gz)?;
        let fps = read_u16_be(&mut gz)?.max(1);
        let count = read_u16_be(&mut gz)? as usize;

        let mut frames = Vec::with_capacity(count);
        for _ in 0..count {
            let n = read_u16_be(&mut gz)? as usize;
            let mut cells = Vec::with_capacity(n);
            let mut buf = [0u8; 7];
            for _ in 0..n {
                gz.read_exact(&mut buf)?;
                let code = u16::from_be_bytes([buf[5], buf[6]]) as u32;
                let ch = char::from_u32(code).unwrap_or(' ');
                cells.push(TtfxCell {
                    x: buf[0],
                    y: buf[1],
                    r: buf[2],
                    g: buf[3],
                    b: buf[4],
                    ch,
                });
            }
            frames.push(TtfxFrame { cells });
        }

        Ok(Self {
            cols,
            rows,
            fps,
            frames,
        })
    }
}

pub struct TtfxPlayer {
    stream: TtfxStream,
    looping: bool,
    started_at: Instant,
}

impl TtfxPlayer {
    pub fn new(stream: TtfxStream, looping: bool) -> Self {
        Self {
            stream,
            looping,
            started_at: Instant::now(),
        }
    }

    pub fn is_finished(&self) -> bool {
        if self.looping || self.stream.frames.is_empty() {
            return false;
        }
        let elapsed_ms = self.started_at.elapsed().as_millis() as u64;
        let idx = (elapsed_ms * self.stream.fps as u64) / 1000;
        idx as usize >= self.stream.frames.len()
    }

    pub fn render(
        &self,
        pixmap: &mut Pixmap,
        fonts: &mut FontEngine,
        footer_text: Option<&str>,
        muted_rgba: [u8; 4],
    ) {
        // Classic omarchy-screensaver pure black backdrop
        pixmap.fill(Color::BLACK);

        if self.stream.frames.is_empty() {
            return;
        }

        let elapsed_ms = self.started_at.elapsed().as_millis() as u64;
        let raw_idx = ((elapsed_ms * self.stream.fps as u64) / 1000) as usize;
        let idx = if self.looping {
            raw_idx % self.stream.frames.len()
        } else {
            raw_idx.min(self.stream.frames.len() - 1)
        };

        let frame = &self.stream.frames[idx];
        let w = pixmap.width() as f32;
        let h = pixmap.height() as f32;
        let margin_x = w * 0.04;
        let usable_w = w - 2.0 * margin_x;
        let cell_w = usable_w / (self.stream.cols.max(1) as f32);
        let text_size = cell_w / 0.60;
        let cell_h = text_size * 1.15;
        let total_h = cell_h * (self.stream.rows as f32);
        let origin_x = margin_x;
        let origin_y = (h - total_h) * 0.48 + text_size;

        for cell in &frame.cells {
            let cx = origin_x + (cell.x as f32) * cell_w;
            let cy = origin_y + (cell.y as f32) * cell_h;
            fonts.draw_char(
                pixmap,
                cell.ch,
                cx,
                cy,
                text_size,
                false,
                [cell.r, cell.g, cell.b, 255],
            );
        }

        if let Some(footer) = footer_text {
            fonts.draw_text_centered(
                pixmap,
                footer,
                w * 0.5,
                h - w * 0.07,
                w * 0.028,
                true,
                muted_rgba,
            );
        }
    }
}

fn read_u16_be<R: Read>(r: &mut R) -> io::Result<u16> {
    let mut b = [0u8; 2];
    r.read_exact(&mut b)?;
    Ok(u16::from_be_bytes(b))
}
