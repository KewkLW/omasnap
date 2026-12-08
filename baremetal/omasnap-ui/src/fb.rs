use std::fs::{File, OpenOptions};
use std::io;
use std::os::unix::io::AsRawFd;
use std::ptr;

const FBIOGET_VSCREENINFO: libc::c_ulong = 0x4600;
const FBIOPUT_VSCREENINFO: libc::c_ulong = 0x4601;
const FBIOGET_FSCREENINFO: libc::c_ulong = 0x4602;
const FBIOPAN_DISPLAY: libc::c_ulong = 0x4606;

#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
pub struct FbBitfield {
    pub offset: u32,
    pub length: u32,
    pub msb_right: u32,
}

#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
pub struct FbVarScreenInfo {
    pub xres: u32,
    pub yres: u32,
    pub xres_virtual: u32,
    pub yres_virtual: u32,
    pub xoffset: u32,
    pub yoffset: u32,
    pub bits_per_pixel: u32,
    pub grayscale: u32,
    pub red: FbBitfield,
    pub green: FbBitfield,
    pub blue: FbBitfield,
    pub transp: FbBitfield,
    pub nonstd: u32,
    pub activate: u32,
    pub height: u32,
    pub width: u32,
    pub accel_flags: u32,
    pub pixclock: u32,
    pub left_margin: u32,
    pub right_margin: u32,
    pub upper_margin: u32,
    pub lower_margin: u32,
    pub hsync_len: u32,
    pub vsync_len: u32,
    pub sync: u32,
    pub vmode: u32,
    pub rotate: u32,
    pub colorspace: u32,
    pub reserved: [u32; 4],
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
pub struct FbFixScreenInfo {
    pub id: [u8; 16],
    pub smem_start: libc::c_ulong,
    pub smem_len: u32,
    pub fb_type: u32,
    pub type_aux: u32,
    pub visual: u32,
    pub xpanstep: u16,
    pub ypanstep: u16,
    pub ywrapstep: u16,
    pub line_length: u32,
    pub mmio_start: libc::c_ulong,
    pub mmio_len: u32,
    pub accel: u32,
    pub capabilities: u16,
    pub reserved: [u16; 2],
}

impl Default for FbFixScreenInfo {
    fn default() -> Self {
        unsafe { std::mem::zeroed() }
    }
}

pub struct Framebuffer {
    file: File,
    pub var: FbVarScreenInfo,
    pub fix: FbFixScreenInfo,
    map_ptr: *mut u8,
    map_len: usize,
    double_buffered: bool,
    back_buffer_idx: u32,
}

impl Framebuffer {
    pub fn open(preferred_path: Option<&str>) -> io::Result<Self> {
        let candidates: Vec<&str> = match preferred_path {
            Some(p) => vec![p],
            None => vec!["/dev/graphics/fb0", "/dev/fb0"],
        };

        let mut last_err = None;
        let mut opened = None;
        for path in candidates {
            match OpenOptions::new().read(true).write(true).open(path) {
                Ok(f) => {
                    opened = Some(f);
                    break;
                }
                Err(e) => last_err = Some(e),
            }
        }
        let file = opened.ok_or_else(|| {
            last_err.unwrap_or_else(|| io::Error::new(io::ErrorKind::NotFound, "no fb0 device"))
        })?;

        let fd = file.as_raw_fd();
        let mut var = FbVarScreenInfo::default();
        let mut fix = FbFixScreenInfo::default();

        unsafe {
            if libc::ioctl(fd, FBIOGET_VSCREENINFO as _, &mut var) != 0 {
                return Err(io::Error::last_os_error());
            }

            // Stage-0 confirmed on A350: 720x1280, virtual 720x2560 (double-buffered), 32bpp
            var.xoffset = 0;
            var.yoffset = 0;
            if var.xres == 0 {
                var.xres = 720;
            }
            if var.yres == 0 {
                var.yres = 1280;
            }
            if var.yres_virtual < var.yres * 2 {
                var.yres_virtual = var.yres * 2;
            }
            if var.bits_per_pixel == 0 {
                var.bits_per_pixel = 32;
            }
            let _ = libc::ioctl(fd, FBIOPUT_VSCREENINFO as _, &mut var);

            // Re-read negotiated var & fix screen info
            if libc::ioctl(fd, FBIOGET_VSCREENINFO as _, &mut var) != 0 {
                return Err(io::Error::last_os_error());
            }
            if libc::ioctl(fd, FBIOGET_FSCREENINFO as _, &mut fix) != 0 {
                return Err(io::Error::last_os_error());
            }

            let double_buffered = var.yres_virtual >= var.yres * 2
                && (fix.smem_len as usize) >= (fix.line_length as usize) * (var.yres as usize) * 2;

            let map_len = (fix.smem_len as usize)
                .max((fix.line_length as usize) * (var.yres_virtual as usize));
            let ptr = libc::mmap(
                ptr::null_mut(),
                map_len,
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_SHARED,
                fd,
                0,
            );
            if ptr == libc::MAP_FAILED {
                return Err(io::Error::last_os_error());
            }

            eprintln!(
                "omasnap-ui: fb0 {}x{} (virtual {}x{}, {}bpp, stride={}, double_buf={})",
                var.xres,
                var.yres,
                var.xres_virtual,
                var.yres_virtual,
                var.bits_per_pixel,
                fix.line_length,
                double_buffered
            );

            Ok(Self {
                file,
                var,
                fix,
                map_ptr: ptr as *mut u8,
                map_len,
                double_buffered,
                back_buffer_idx: if double_buffered { 1 } else { 0 },
            })
        }
    }

    pub fn width(&self) -> u32 {
        self.var.xres.max(1)
    }

    pub fn height(&self) -> u32 {
        self.var.yres.max(1)
    }

    /// Blits a tiny-skia RGBA8888 premultiplied pixel buffer into the inactive fb0 page
    /// and flips via FBIOPAN_DISPLAY for tear-free 720x1280x32 double-buffered output.
    pub fn present_rgba(&mut self, rgba: &[u8], src_w: u32, src_h: u32) {
        let copy_w = (self.var.xres as usize).min(src_w as usize);
        let copy_h = (self.var.yres as usize).min(src_h as usize);
        let stride = self.fix.line_length as usize;
        let bpp = self.var.bits_per_pixel;
        let r_off = self.var.red.offset;
        let g_off = self.var.green.offset;
        let b_off = self.var.blue.offset;

        let page_y_offset = if self.double_buffered {
            self.back_buffer_idx * self.var.yres
        } else {
            0
        };
        let page_byte_offset = (page_y_offset as usize) * stride;

        let fb_slice = unsafe { std::slice::from_raw_parts_mut(self.map_ptr, self.map_len) };

        match bpp {
            32 => {
                let is_bgra = b_off == 0 && g_off == 8 && r_off == 16;
                let is_rgba = r_off == 0 && g_off == 8 && b_off == 16;
                for y in 0..copy_h {
                    let src_row = &rgba[y * (src_w as usize) * 4..];
                    let dst_off = page_byte_offset + y * stride;
                    if dst_off + copy_w * 4 > fb_slice.len() {
                        break;
                    }
                    let dst_row = &mut fb_slice[dst_off..dst_off + copy_w * 4];
                    if is_rgba {
                        dst_row.copy_from_slice(&src_row[..copy_w * 4]);
                    } else if is_bgra {
                        for x in 0..copy_w {
                            let si = x * 4;
                            dst_row[si] = src_row[si + 2];
                            dst_row[si + 1] = src_row[si + 1];
                            dst_row[si + 2] = src_row[si];
                            dst_row[si + 3] = 0xFF;
                        }
                    } else {
                        for x in 0..copy_w {
                            let si = x * 4;
                            let r = src_row[si] as u32;
                            let g = src_row[si + 1] as u32;
                            let b = src_row[si + 2] as u32;
                            let px = (r << r_off)
                                | (g << g_off)
                                | (b << b_off)
                                | (0xFF << self.var.transp.offset);
                            dst_row[si..si + 4].copy_from_slice(&px.to_ne_bytes());
                        }
                    }
                }
            }
            16 => {
                for y in 0..copy_h {
                    let src_row = &rgba[y * (src_w as usize) * 4..];
                    let dst_off = page_byte_offset + y * stride;
                    if dst_off + copy_w * 2 > fb_slice.len() {
                        break;
                    }
                    let dst_row = &mut fb_slice[dst_off..dst_off + copy_w * 2];
                    for x in 0..copy_w {
                        let si = x * 4;
                        let r = (src_row[si] as u16) >> 3;
                        let g = (src_row[si + 1] as u16) >> 2;
                        let b = (src_row[si + 2] as u16) >> 3;
                        let px: u16 = (r << 11) | (g << 5) | b;
                        let di = x * 2;
                        dst_row[di..di + 2].copy_from_slice(&px.to_ne_bytes());
                    }
                }
            }
            _ => {}
        }

        // Page-flip / flush display on Qualcomm MDP3/MDSS fbdev
        self.var.xoffset = 0;
        self.var.yoffset = page_y_offset;
        unsafe {
            let _ = libc::ioctl(self.file.as_raw_fd(), FBIOPAN_DISPLAY as _, &mut self.var);
        }
        if self.double_buffered {
            self.back_buffer_idx ^= 1;
        }
    }
}

impl Drop for Framebuffer {
    fn drop(&mut self) {
        if !self.map_ptr.is_null() && self.map_len > 0 {
            unsafe {
                libc::munmap(self.map_ptr as *mut libc::c_void, self.map_len);
            }
        }
    }
}
