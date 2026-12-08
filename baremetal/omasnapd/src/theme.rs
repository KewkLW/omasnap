use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ThemeTokens {
    pub name: String,
    pub background: String,
    pub surface: String,
    pub foreground: String,
    pub accent: String,
    pub muted: String,
    pub selection: String,
    pub red: String,
    pub green: String,
    #[serde(default)]
    pub revision: u64,
}

impl Default for ThemeTokens {
    fn default() -> Self {
        Self {
            name: "retro-82".into(),
            background: "#05182e".into(),
            surface: "#031222".into(),
            foreground: "#f6dcac".into(),
            accent: "#faa968".into(),
            muted: "#2a6b78".into(),
            selection: "#134e5a".into(),
            red: "#f85525".into(),
            green: "#028391".into(),
            revision: 1,
        }
    }
}

pub struct ThemeStore {
    path: PathBuf,
    current: ThemeTokens,
}

impl ThemeStore {
    pub fn load(state_dir: &Path) -> Self {
        let path = state_dir.join("theme.json");
        let current = fs::read_to_string(&path)
            .ok()
            .and_then(|s| serde_json::from_str::<ThemeTokens>(&s).ok())
            .unwrap_or_default();
        Self { path, current }
    }

    pub fn current(&self) -> ThemeTokens {
        self.current.clone()
    }

    pub fn update_from_json(&mut self, json_str: &str) -> Result<ThemeTokens, String> {
        let val: serde_json::Value =
            serde_json::from_str(json_str).map_err(|e| format!("invalid theme json: {}", e))?;

        let mut next = self.current.clone();
        if let Some(s) = val.get("name").and_then(|v| v.as_str()) {
            next.name = s.to_string();
        }
        if let Some(s) = val.get("background").and_then(|v| v.as_str()) {
            next.background = s.to_string();
        }
        if let Some(s) = val
            .get("surface")
            .or_else(|| val.get("dark_background"))
            .and_then(|v| v.as_str())
        {
            next.surface = s.to_string();
        }
        if let Some(s) = val.get("foreground").and_then(|v| v.as_str()) {
            next.foreground = s.to_string();
        }
        if let Some(s) = val.get("accent").and_then(|v| v.as_str()) {
            next.accent = s.to_string();
        }
        if let Some(s) = val.get("muted").and_then(|v| v.as_str()) {
            next.muted = s.to_string();
        }
        if let Some(s) = val.get("selection").and_then(|v| v.as_str()) {
            next.selection = s.to_string();
        }
        if let Some(s) = val.get("red").and_then(|v| v.as_str()) {
            next.red = s.to_string();
        }
        if let Some(s) = val.get("green").and_then(|v| v.as_str()) {
            next.green = s.to_string();
        }
        next.revision = next.revision.saturating_add(1);

        if let Some(parent) = self.path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if let Ok(serialized) = serde_json::to_string_pretty(&next) {
            let _ = fs::write(&self.path, serialized);
        }

        self.current = next.clone();
        Ok(next)
    }
}
