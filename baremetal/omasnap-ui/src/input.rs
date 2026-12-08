use std::fs::{File, OpenOptions};
use std::io::{self, Read};
use std::os::unix::fs::OpenOptionsExt;
use std::os::unix::io::AsRawFd;

const EV_SYN: u16 = 0x00;
const EV_KEY: u16 = 0x01;
const EV_ABS: u16 = 0x03;

const BTN_TOUCH: u16 = 0x14a;

const ABS_X: u16 = 0x00;
const ABS_Y: u16 = 0x01;
const ABS_MT_TRACKING_ID: u16 = 0x39;
const ABS_MT_POSITION_X: u16 = 0x35;
const ABS_MT_POSITION_Y: u16 = 0x36;

#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
struct InputAbsInfo {
    value: i32,
    minimum: i32,
    maximum: i32,
    fuzz: i32,
    flat: i32,
    resolution: i32,
}

#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
struct InputEvent {
    // Linux 3.10.49 ARMv7 kernel ABI uses 32-bit c_long for input_event timestamps
    // (16-byte struct), whereas musl 1.2+ time_t is 64-bit.
    tv_sec: libc::c_long,
    tv_usec: libc::c_long,
    ev_type: u16,
    code: u16,
    value: i32,
}

#[allow(dead_code)]
#[derive(Debug, Clone, Copy)]
pub enum TouchEvent {
    Down(f32, f32),
    Move(f32, f32),
    Up(f32, f32),
}

pub struct TouchInput {
    file: File,
    min_x: i32,
    max_x: i32,
    min_y: i32,
    max_y: i32,
    screen_w: f32,
    screen_h: f32,
    raw_x: i32,
    raw_y: i32,
    touching: bool,
    was_touching: bool,
    dirty: bool,
}

impl TouchInput {
    pub fn open_auto(screen_w: u32, screen_h: u32, preferred: Option<&str>) -> Option<Self> {
        if let Some(p) = preferred {
            if let Some(t) = Self::try_open(p, screen_w, screen_h) {
                return Some(t);
            }
        }
        for idx in 0..16 {
            let path = format!("/dev/input/event{}", idx);
            if let Some(t) = Self::try_open(&path, screen_w, screen_h) {
                eprintln!("omasnap-ui: bound evdev touch on {}", path);
                return Some(t);
            }
        }
        None
    }

    fn try_open(path: &str, screen_w: u32, screen_h: u32) -> Option<Self> {
        let file = OpenOptions::new()
            .read(true)
            .custom_flags(libc::O_NONBLOCK)
            .open(path)
            .ok()?;

        let fd = file.as_raw_fd();
        let mut abs_x = InputAbsInfo::default();
        let mut abs_y = InputAbsInfo::default();

        // Try multitouch axes first (standard for FT5x06 / Goodix / Synaptics on MSM8909)
        let has_mt = unsafe {
            libc::ioctl(fd, eviocgabs(ABS_MT_POSITION_X) as _, &mut abs_x) == 0
                && libc::ioctl(fd, eviocgabs(ABS_MT_POSITION_Y) as _, &mut abs_y) == 0
                && abs_x.maximum > abs_x.minimum
                && abs_y.maximum > abs_y.minimum
        };

        let has_st = if !has_mt {
            unsafe {
                libc::ioctl(fd, eviocgabs(ABS_X) as _, &mut abs_x) == 0
                    && libc::ioctl(fd, eviocgabs(ABS_Y) as _, &mut abs_y) == 0
                    && abs_x.maximum > abs_x.minimum
                    && abs_y.maximum > abs_y.minimum
            }
        } else {
            false
        };

        if !has_mt && !has_st {
            return None;
        }

        Some(Self {
            file,
            min_x: abs_x.minimum,
            max_x: abs_x.maximum,
            min_y: abs_y.minimum,
            max_y: abs_y.maximum,
            screen_w: screen_w as f32,
            screen_h: screen_h as f32,
            raw_x: abs_x.minimum,
            raw_y: abs_y.minimum,
            touching: false,
            was_touching: false,
            dirty: false,
        })
    }

    pub fn poll(&mut self) -> Vec<TouchEvent> {
        let mut events = Vec::new();
        let ev_size = std::mem::size_of::<InputEvent>();
        let mut buf = vec![0u8; ev_size * 32];

        loop {
            match self.file.read(&mut buf) {
                Ok(n) if n >= ev_size => {
                    let count = n / ev_size;
                    for i in 0..count {
                        let ev: InputEvent = unsafe {
                            std::ptr::read_unaligned(
                                buf.as_ptr().add(i * ev_size) as *const InputEvent
                            )
                        };
                        self.process_event(ev, &mut events);
                    }
                }
                Err(ref e) if e.kind() == io::ErrorKind::WouldBlock => break,
                _ => break,
            }
        }
        events
    }

    fn process_event(&mut self, ev: InputEvent, out: &mut Vec<TouchEvent>) {
        match ev.ev_type {
            EV_ABS => match ev.code {
                ABS_MT_POSITION_X | ABS_X => {
                    self.raw_x = ev.value;
                    self.dirty = true;
                }
                ABS_MT_POSITION_Y | ABS_Y => {
                    self.raw_y = ev.value;
                    self.dirty = true;
                }
                ABS_MT_TRACKING_ID => {
                    self.touching = ev.value >= 0;
                    self.dirty = true;
                }
                _ => {}
            },
            EV_KEY if ev.code == BTN_TOUCH => {
                self.touching = ev.value != 0;
                self.dirty = true;
            }
            EV_SYN => {
                if self.dirty {
                    let (sx, sy) = self.scaled_xy();
                    match (self.was_touching, self.touching) {
                        (false, true) => out.push(TouchEvent::Down(sx, sy)),
                        (true, true) => out.push(TouchEvent::Move(sx, sy)),
                        (true, false) => out.push(TouchEvent::Up(sx, sy)),
                        (false, false) => {}
                    }
                    self.was_touching = self.touching;
                    self.dirty = false;
                }
            }
            _ => {}
        }
    }

    fn scaled_xy(&self) -> (f32, f32) {
        let span_x = (self.max_x - self.min_x).max(1) as f32;
        let span_y = (self.max_y - self.min_y).max(1) as f32;
        let nx = ((self.raw_x - self.min_x) as f32 / span_x).clamp(0.0, 1.0);
        let ny = ((self.raw_y - self.min_y) as f32 / span_y).clamp(0.0, 1.0);
        (nx * self.screen_w, ny * self.screen_h)
    }
}

/// Linux `_IOR('E', 0x40 + abs, struct input_absinfo)`
const fn eviocgabs(abs: u16) -> libc::c_ulong {
    let dir: u32 = 2; // _IOC_READ
    let ty: u32 = b'E' as u32;
    let nr: u32 = 0x40 + (abs as u32);
    let size: u32 = std::mem::size_of::<InputAbsInfo>() as u32;
    ((dir << 30) | (size << 16) | (ty << 8) | nr) as libc::c_ulong
}
