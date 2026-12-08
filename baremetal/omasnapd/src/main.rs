mod diag;
mod http;
mod sstp;
mod theme;

use http::HttpState;
use sstp::{SstpClient, DEFAULT_DEVICE};
use std::env;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use theme::ThemeStore;

fn main() {
    let device = env::var("OMASNAP_SERIAL_DEV").unwrap_or_else(|_| DEFAULT_DEVICE.to_string());
    let bind_addr = env::var("OMASNAP_BIND").unwrap_or_else(|_| "0.0.0.0:8081".to_string());
    let state_dir = env::var("OMASNAP_STATE_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|_| PathBuf::from("/data/local/tmp/omasnap"));

    eprintln!(
        "omasnapd 0.5.0 starting (serial={}, bind={}, state={})",
        device,
        bind_addr,
        state_dir.display()
    );

    let sstp = SstpClient::start(device);
    let theme = ThemeStore::load(&state_dir);

    let state = Arc::new(HttpState {
        sstp,
        theme: Mutex::new(theme),
        state_dir,
    });

    if let Err(e) = http::serve(&bind_addr, state) {
        eprintln!("omasnapd fatal HTTP error: {}", e);
        std::process::exit(1);
    }
}
