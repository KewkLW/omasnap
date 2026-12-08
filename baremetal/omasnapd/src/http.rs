use crate::diag;
use crate::sstp::SstpClient;
use crate::theme::ThemeStore;
use std::fs;
use std::io::{self, BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;

const MAX_BODY_BYTES: usize = 4 * 1024 * 1024;

pub struct HttpState {
    pub sstp: Arc<SstpClient>,
    pub theme: Mutex<ThemeStore>,
    pub state_dir: PathBuf,
}

pub fn serve(bind_addr: &str, state: Arc<HttpState>) -> io::Result<()> {
    let listener = TcpListener::bind(bind_addr)?;
    state
        .sstp
        .push_log(format!("HTTP API listening on {}", bind_addr));

    for stream in listener.incoming() {
        match stream {
            Ok(sock) => {
                let st = Arc::clone(&state);
                thread::spawn(move || {
                    let _ = handle_client(sock, st);
                });
            }
            Err(e) => {
                state.sstp.push_log(format!("HTTP accept err: {}", e));
            }
        }
    }
    Ok(())
}

fn handle_client(sock: TcpStream, state: Arc<HttpState>) -> io::Result<()> {
    let _ = sock.set_read_timeout(Some(Duration::from_secs(15)));
    let _ = sock.set_write_timeout(Some(Duration::from_secs(15)));

    let mut writer = sock.try_clone()?;
    let mut reader = BufReader::new(sock);

    let mut req_line = String::new();
    if reader.read_line(&mut req_line)? == 0 {
        return Ok(());
    }
    let parts: Vec<&str> = req_line.split_whitespace().collect();
    if parts.len() < 2 {
        return Ok(());
    }
    let method = parts[0];
    let path = parts[1];

    let mut content_length: usize = 0;
    loop {
        let mut line = String::new();
        let n = reader.read_line(&mut line)?;
        if n == 0 || line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            if k.trim().eq_ignore_ascii_case("content-length") {
                if let Ok(len) = v.trim().parse::<usize>() {
                    content_length = len.min(MAX_BODY_BYTES);
                }
            }
        }
    }

    let mut body = vec![0u8; content_length];
    if content_length > 0 {
        reader.read_exact(&mut body)?;
    }

    match (method, path) {
        ("GET", "/ping") => {
            send_response(
                &mut writer,
                200,
                "application/json",
                "{\"ok\":true,\"app\":\"OmaSnap\",\"version\":\"0.5.0\",\"mode\":\"baremetal\"}\n",
            )?;
        }
        ("GET", "/status") => {
            let st = state.sstp.status();
            let json = serde_json::to_string(&st).unwrap_or_else(|_| "{}".into());
            send_response(&mut writer, 200, "application/json", &(json + "\n"))?;
        }
        ("GET", "/logs") => {
            let logs = state.sstp.recent_logs();
            let json = serde_json::to_string(&logs).unwrap_or_else(|_| "[]".into());
            send_response(&mut writer, 200, "application/json", &(json + "\n"))?;
        }
        ("POST", "/gcode") => {
            let text = String::from_utf8_lossy(&body);
            let mut queued = 0usize;
            for line in text.lines() {
                if state.sstp.enqueue_gcode(line) {
                    queued += 1;
                }
            }
            send_response(
                &mut writer,
                200,
                "application/json",
                &format!("{{\"ok\":true,\"queued\":{}}}\n", queued),
            )?;
        }
        ("GET", "/theme") => {
            let t = state.theme.lock().unwrap().current();
            let json = serde_json::to_string(&t).unwrap_or_else(|_| "{}".into());
            send_response(&mut writer, 200, "application/json", &(json + "\n"))?;
        }
        ("POST", "/theme") => {
            let text = String::from_utf8_lossy(&body);
            match state.theme.lock().unwrap().update_from_json(&text) {
                Ok(t) => {
                    state.sstp.push_log(format!("Theme synced: {}", t.name));
                    let resp = serde_json::json!({
                        "ok": true,
                        "theme": t.name,
                        "revision": t.revision,
                    });
                    send_response(
                        &mut writer,
                        200,
                        "application/json",
                        &(resp.to_string() + "\n"),
                    )?;
                }
                Err(e) => {
                    let resp = serde_json::json!({ "ok": false, "error": e });
                    send_response(
                        &mut writer,
                        400,
                        "application/json",
                        &(resp.to_string() + "\n"),
                    )?;
                }
            }
        }
        ("GET", "/diag") => {
            let st = state.sstp.status();
            let report = diag::collect_diag(&st);
            send_response(&mut writer, 200, "text/plain", &report)?;
        }
        ("POST", "/screensaver") => {
            let _ = fs::create_dir_all(&state.state_dir);
            let dest = state.state_dir.join("custom-saver.ttfx.gz");
            match fs::write(&dest, &body) {
                Ok(()) => {
                    state.sstp.push_log(format!(
                        "Custom ttfx screensaver saved ({} B)",
                        body.len()
                    ));
                    send_response(
                        &mut writer,
                        200,
                        "application/json",
                        &format!("{{\"ok\":true,\"bytes\":{}}}\n", body.len()),
                    )?;
                }
                Err(e) => {
                    let resp = serde_json::json!({ "ok": false, "error": e.to_string() });
                    send_response(
                        &mut writer,
                        500,
                        "application/json",
                        &(resp.to_string() + "\n"),
                    )?;
                }
            }
        }
        ("POST", "/focus") => {
            send_response(&mut writer, 200, "application/json", "{\"ok\":true}\n")?;
        }
        _ => {
            send_response(&mut writer, 404, "text/plain", "Not found\n")?;
        }
    }

    Ok(())
}

fn send_response(out: &mut TcpStream, code: u16, content_type: &str, body: &str) -> io::Result<()> {
    let reason = match code {
        200 => "OK",
        400 => "Bad Request",
        404 => "Not Found",
        _ => "Internal Server Error",
    };
    let bytes = body.as_bytes();
    let header = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: {}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        code,
        reason,
        content_type,
        bytes.len()
    );
    out.write_all(header.as_bytes())?;
    out.write_all(bytes)?;
    out.flush()
}
