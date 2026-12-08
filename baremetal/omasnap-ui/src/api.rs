use crate::theme::ThemeJson;
use serde::Deserialize;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::time::Duration;

#[allow(dead_code)]
#[derive(Debug, Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrinterStatus {
    pub connected: bool,
    pub nozzle: i16,
    pub nozzle_target: i16,
    pub bed: i16,
    pub bed_target: i16,
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub printer_status: u8,
    pub last_update_ms: u64,
}

pub struct DaemonClient {
    addr: String,
}

impl DaemonClient {
    pub fn new(addr: String) -> Self {
        Self { addr }
    }

    pub fn fetch_status(&self) -> Option<PrinterStatus> {
        let body = self.request("GET", "/status", None)?;
        serde_json::from_str(&body).ok()
    }

    pub fn fetch_theme(&self) -> Option<ThemeJson> {
        let body = self.request("GET", "/theme", None)?;
        serde_json::from_str(&body).ok()
    }

    pub fn fetch_logs(&self) -> Option<Vec<String>> {
        let body = self.request("GET", "/logs", None)?;
        serde_json::from_str(&body).ok()
    }

    pub fn send_gcode(&self, gcode: &str) -> bool {
        self.request("POST", "/gcode", Some(gcode)).is_some()
    }

    fn request(&self, method: &str, path: &str, body: Option<&str>) -> Option<String> {
        let mut sock = TcpStream::connect(&self.addr).ok()?;
        let _ = sock.set_read_timeout(Some(Duration::from_millis(250)));
        let _ = sock.set_write_timeout(Some(Duration::from_millis(250)));

        let payload = body.unwrap_or("");
        let req = format!(
            "{} {} HTTP/1.1\r\nHost: localhost\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
            method,
            path,
            payload.len(),
            payload
        );
        sock.write_all(req.as_bytes()).ok()?;

        let mut resp = String::new();
        sock.read_to_string(&mut resp).ok()?;
        let (_, body_part) = resp.split_once("\r\n\r\n")?;
        Some(body_part.to_string())
    }
}
