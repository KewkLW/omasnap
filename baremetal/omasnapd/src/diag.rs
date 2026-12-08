use crate::sstp::MachineStatus;
use std::fs;
use std::path::Path;
use std::process::Command;

pub fn collect_diag(status: &MachineStatus) -> String {
    let mut out = String::new();
    out.push_str("=== OMASNAPD 0.5.0 BARE-METAL STAGE-0 DIAG ===\n");
    out.push_str(&format!("serialConnected: {}\n", status.connected));
    out.push_str(&format!(
        "nozzle: {}C/{}C  bed: {}C/{}C  pos: ({:.3}, {:.3}, {:.3})\n",
        status.nozzle, status.nozzle_target, status.bed, status.bed_target, status.x, status.y, status.z
    ));

    out.push_str("--- VERITY & BOOT ---\n");
    for prop in [
        "ro.boot.veritymode",
        "ro.boot.verifiedbootstate",
        "ro.boot.flash.locked",
    ] {
        if let Some(val) = run_cmd("getprop", &[prop]) {
            let trimmed = val.trim();
            if !trimmed.is_empty() {
                out.push_str(&format!("{}={}\n", prop, trimmed));
            }
        }
    }
    append_file(&mut out, "/proc/cmdline");

    out.push_str("--- PARTITIONS ---\n");
    append_file(&mut out, "/proc/partitions");

    out.push_str("--- MOUNTS (/system, /data, /persist) ---\n");
    if let Ok(mounts) = fs::read_to_string("/proc/mounts") {
        for line in mounts.lines() {
            if line.contains(" /system ")
                || line.contains(" /data ")
                || line.contains(" /persist ")
                || line.contains(" / ")
            {
                out.push_str(line);
                out.push('\n');
            }
        }
    }

    out.push_str("--- INIT & SYSTEM ---\n");
    list_dir(&mut out, "/system/etc/init");

    out.push_str("--- FB0 ---\n");
    for p in [
        "/sys/class/graphics/fb0/virtual_size",
        "/sys/class/graphics/fb0/bits_per_pixel",
        "/sys/class/graphics/fb0/modes",
        "/sys/class/graphics/fb0/stride",
    ] {
        if let Ok(v) = fs::read_to_string(p) {
            out.push_str(&format!("{}: {}", p, v.trim()));
            out.push('\n');
        }
    }

    out.push_str("--- I2C DEVICES ---\n");
    if let Ok(entries) = fs::read_dir("/sys/bus/i2c/devices") {
        for entry in entries.flatten() {
            let name_path = entry.path().join("name");
            if let Ok(name) = fs::read_to_string(name_path) {
                out.push_str(&format!(
                    "{}: {}\n",
                    entry.file_name().to_string_lossy(),
                    name.trim()
                ));
            }
        }
    }

    out.push_str("--- DEV NODES ---\n");
    for dev in [
        "/dev/graphics/fb0",
        "/dev/fb0",
        "/dev/ttyHSL1",
        "/dev/uinput",
    ] {
        out.push_str(&format!("{}: {}\n", dev, Path::new(dev).exists()));
    }
    list_dir(&mut out, "/dev/input");

    out
}

fn append_file(out: &mut String, path: &str) {
    match fs::read_to_string(path) {
        Ok(contents) => {
            out.push_str(&contents);
            if !contents.ends_with('\n') {
                out.push('\n');
            }
        }
        Err(e) => out.push_str(&format!("{} err: {}\n", path, e)),
    }
}

fn list_dir(out: &mut String, path: &str) {
    match fs::read_dir(path) {
        Ok(entries) => {
            let mut names: Vec<String> = entries
                .flatten()
                .map(|e| e.file_name().to_string_lossy().into_owned())
                .collect();
            names.sort();
            for n in names {
                out.push_str(&format!("{}/{}\n", path, n));
            }
        }
        Err(e) => out.push_str(&format!("{} err: {}\n", path, e)),
    }
}

fn run_cmd(bin: &str, args: &[&str]) -> Option<String> {
    let output = Command::new(bin).args(args).output().ok()?;
    Some(String::from_utf8_lossy(&output.stdout).into_owned())
}
