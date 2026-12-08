use serde::Serialize;
use std::collections::VecDeque;
use std::fs::{File, OpenOptions};
use std::io::{self, Read, Write};
use std::os::unix::io::AsRawFd;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

pub const DEFAULT_DEVICE: &str = "/dev/ttyHSL1";
pub const EV_GCODE_REQ: u8 = 0x01;
pub const EV_GCODE_RESP: u8 = 0x02;
pub const EV_STATUS_REQ: u8 = 0x07;
pub const EV_STATUS_RESP: u8 = 0x08;

const MAX_LOG_LINES: usize = 128;

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MachineStatus {
    pub connected: bool,
    pub nozzle: i16,
    pub nozzle_target: i16,
    pub bed: i16,
    pub bed_target: i16,
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub e: f64,
    pub printer_status: u8,
    pub last_update_ms: u64,
}

pub struct SstpClient {
    device: String,
    status: Arc<Mutex<MachineStatus>>,
    logs: Arc<Mutex<VecDeque<String>>>,
    tx_queue: Sender<TxCommand>,
    line_seq: Arc<AtomicU32>,
    running: Arc<AtomicBool>,
}

enum TxCommand {
    Gcode(String),
    PollStatus,
}

impl SstpClient {
    pub fn start(device: String) -> Arc<Self> {
        let (tx, rx) = mpsc::channel::<TxCommand>();
        let client = Arc::new(Self {
            device,
            status: Arc::new(Mutex::new(MachineStatus::default())),
            logs: Arc::new(Mutex::new(VecDeque::with_capacity(MAX_LOG_LINES))),
            tx_queue: tx,
            line_seq: Arc::new(AtomicU32::new(1)),
            running: Arc::new(AtomicBool::new(true)),
        });

        client.push_log(format!(
            "omasnapd SSTP ready on {} @ 115200",
            client.device
        ));

        let writer_handle: Arc<Mutex<Option<File>>> = Arc::new(Mutex::new(None));

        // Reader / reconnect loop
        {
            let c = Arc::clone(&client);
            let wh = Arc::clone(&writer_handle);
            thread::Builder::new()
                .name("sstp-reader".into())
                .spawn(move || c.reader_loop(wh))
                .expect("spawn sstp-reader");
        }

        // Serialized TX queue worker
        {
            let c = Arc::clone(&client);
            let wh = Arc::clone(&writer_handle);
            thread::Builder::new()
                .name("sstp-tx".into())
                .spawn(move || c.tx_loop(rx, wh))
                .expect("spawn sstp-tx");
        }

        // 1 Hz MachineStatus poller
        {
            let c = Arc::clone(&client);
            thread::Builder::new()
                .name("sstp-poller".into())
                .spawn(move || c.poll_loop())
                .expect("spawn sstp-poller");
        }

        client
    }

    pub fn status(&self) -> MachineStatus {
        self.status.lock().unwrap().clone()
    }

    pub fn recent_logs(&self) -> Vec<String> {
        self.logs.lock().unwrap().iter().cloned().collect()
    }

    pub fn enqueue_gcode(&self, line: &str) -> bool {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            return false;
        }
        self.tx_queue
            .send(TxCommand::Gcode(trimmed.to_string()))
            .is_ok()
    }

    pub fn push_log(&self, line: impl Into<String>) {
        let mut guard = self.logs.lock().unwrap();
        if guard.len() >= MAX_LOG_LINES {
            guard.pop_front();
        }
        guard.push_back(line.into());
    }

    fn poll_loop(&self) {
        while self.running.load(Ordering::Relaxed) {
            if self.status.lock().unwrap().connected {
                let _ = self.tx_queue.send(TxCommand::PollStatus);
            }
            thread::sleep(Duration::from_secs(1));
        }
    }

    fn tx_loop(&self, rx: Receiver<TxCommand>, writer_handle: Arc<Mutex<Option<File>>>) {
        while let Ok(cmd) = rx.recv() {
            if !self.running.load(Ordering::Relaxed) {
                break;
            }
            let pkt = match cmd {
                TxCommand::PollStatus => encode_packet(EV_STATUS_REQ, &[0x01]),
                TxCommand::Gcode(line) => {
                    let seq = self.line_seq.fetch_add(1, Ordering::Relaxed);
                    let mut text = line.clone();
                    if !text.ends_with('\n') {
                        text.push('\n');
                    }
                    let mut content = Vec::with_capacity(4 + text.len());
                    content.extend_from_slice(&seq.to_be_bytes());
                    content.extend_from_slice(text.as_bytes());
                    self.push_log(format!("TX> {}", line));
                    encode_packet(EV_GCODE_REQ, &content)
                }
            };

            let mut guard = writer_handle.lock().unwrap();
            if let Some(ref mut file) = *guard {
                if let Err(e) = file.write_all(&pkt).and_then(|_| file.flush()) {
                    self.push_log(format!("TX err: {}", e));
                    *guard = None;
                    self.status.lock().unwrap().connected = false;
                }
            }
        }
    }

    fn reader_loop(&self, writer_handle: Arc<Mutex<Option<File>>>) {
        while self.running.load(Ordering::Relaxed) {
            match open_serial_115200(&self.device) {
                Ok(mut reader) => match reader.try_clone() {
                    Ok(writer) => {
                        *writer_handle.lock().unwrap() = Some(writer);
                        self.status.lock().unwrap().connected = true;
                        self.push_log(format!("Serial connected: {}", self.device));

                        if let Err(e) = self.read_packets(&mut reader) {
                            self.push_log(format!("Serial read err: {}", e));
                        }
                    }
                    Err(e) => {
                        self.push_log(format!("Serial clone err: {}", e));
                    }
                },
                Err(e) => {
                    self.push_log(format!("Serial open {} err: {}", self.device, e));
                }
            }

            *writer_handle.lock().unwrap() = None;
            self.status.lock().unwrap().connected = false;
            thread::sleep(Duration::from_secs(2));
        }
    }

    fn read_packets(&self, reader: &mut File) -> io::Result<()> {
        let mut hdr = [0u8; 6];
        let mut byte = [0u8; 1];

        while self.running.load(Ordering::Relaxed) {
            reader.read_exact(&mut byte)?;
            if byte[0] != 0xAA {
                continue;
            }
            reader.read_exact(&mut byte)?;
            if byte[0] != 0x55 {
                continue;
            }

            reader.read_exact(&mut hdr)?;
            let length = u16::from_be_bytes([hdr[0], hdr[1]]) as usize;
            let _version = hdr[2];
            let len_verify = hdr[3];
            let checksum = u16::from_be_bytes([hdr[4], hdr[5]]);

            if length == 0 || length > 4096 {
                continue;
            }
            let expected_verify = (((length >> 8) ^ (length & 0xFF)) & 0xFF) as u8;
            if expected_verify != len_verify {
                continue;
            }

            let mut payload = vec![0u8; length];
            reader.read_exact(&mut payload)?;

            if calc_checksum(&payload) != checksum {
                continue;
            }

            let event_id = payload[0];
            let content = &payload[1..];
            self.handle_packet(event_id, content);
        }

        Ok(())
    }

    fn handle_packet(&self, event_id: u8, content: &[u8]) {
        if event_id == EV_STATUS_RESP && content.len() >= 35 && content[0] == 0x01 {
            let x = i32::from_be_bytes([content[1], content[2], content[3], content[4]]) as f64
                / 1000.0;
            let y = i32::from_be_bytes([content[5], content[6], content[7], content[8]]) as f64
                / 1000.0;
            let z = i32::from_be_bytes([content[9], content[10], content[11], content[12]]) as f64
                / 1000.0;
            let e = i32::from_be_bytes([content[13], content[14], content[15], content[16]]) as f64
                / 1000.0;
            let bed = i16::from_be_bytes([content[17], content[18]]);
            let bed_target = i16::from_be_bytes([content[19], content[20]]);
            let nozzle = i16::from_be_bytes([content[21], content[22]]);
            let nozzle_target = i16::from_be_bytes([content[23], content[24]]);
            // Bytes 25..27 feedRate, 27..31 power, 31..35 b-axis
            let printer_status = content[35.min(content.len() - 1)];

            let mut st = self.status.lock().unwrap();
            st.connected = true;
            st.x = x;
            st.y = y;
            st.z = z;
            st.e = e;
            st.bed = bed;
            st.bed_target = bed_target;
            st.nozzle = nozzle;
            st.nozzle_target = nozzle_target;
            st.printer_status = printer_status;
            st.last_update_ms = now_ms();
        } else if event_id == EV_GCODE_RESP && content.len() >= 4 {
            let resp = String::from_utf8_lossy(&content[4..]).trim().to_string();
            if !resp.is_empty() {
                self.push_log(format!("RX< {}", resp));
            }
        }
    }
}

pub fn encode_packet(event_id: u8, content: &[u8]) -> Vec<u8> {
    let length = content.len() + 1;
    let len_u16 = length as u16;
    let len_verify = (((length >> 8) ^ (length & 0xFF)) & 0xFF) as u8;

    let mut payload = Vec::with_capacity(length);
    payload.push(event_id);
    payload.extend_from_slice(content);
    let csum = calc_checksum(&payload);

    let mut pkt = Vec::with_capacity(8 + length);
    pkt.push(0xAA);
    pkt.push(0x55);
    pkt.extend_from_slice(&len_u16.to_be_bytes());
    pkt.push(0x01); // version
    pkt.push(len_verify);
    pkt.extend_from_slice(&csum.to_be_bytes());
    pkt.extend_from_slice(&payload);
    pkt
}

pub fn calc_checksum(buf: &[u8]) -> u16 {
    let mut sum: u32 = 0;
    let mut i = 0;
    while i + 1 < buf.len() {
        sum += ((buf[i] as u32) << 8) + (buf[i + 1] as u32);
        i += 2;
    }
    if buf.len() & 1 != 0 {
        sum += buf[buf.len() - 1] as u32;
    }
    while (sum >> 16) > 0 {
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    (!sum & 0xFFFF) as u16
}

fn open_serial_115200(path: &str) -> io::Result<File> {
    let file = OpenOptions::new().read(true).write(true).open(path)?;
    let fd = file.as_raw_fd();

    unsafe {
        let mut tio: libc::termios = std::mem::zeroed();
        if libc::tcgetattr(fd, &mut tio) != 0 {
            return Err(io::Error::last_os_error());
        }

        libc::cfmakeraw(&mut tio);
        libc::cfsetispeed(&mut tio, libc::B115200);
        libc::cfsetospeed(&mut tio, libc::B115200);

        tio.c_cflag |= libc::CLOCAL | libc::CREAD | libc::CS8;
        tio.c_cflag &= !(libc::PARENB | libc::CSTOPB | libc::CRTSCTS);
        tio.c_cc[libc::VMIN] = 1;
        tio.c_cc[libc::VTIME] = 0;

        if libc::tcsetattr(fd, libc::TCSANOW, &tio) != 0 {
            return Err(io::Error::last_os_error());
        }
        libc::tcflush(fd, libc::TCIOFLUSH);
    }

    Ok(file)
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn checksum_and_framing_roundtrip() {
        let pkt = encode_packet(EV_STATUS_REQ, &[0x01]);
        assert_eq!(&pkt[0..2], &[0xAA, 0x55]);
        let len = u16::from_be_bytes([pkt[2], pkt[3]]) as usize;
        assert_eq!(len, 2);
        assert_eq!(pkt[4], 0x01);
        assert_eq!(pkt[5], 0x02);
        let csum = u16::from_be_bytes([pkt[6], pkt[7]]);
        assert_eq!(csum, calc_checksum(&pkt[8..]));
    }
}
