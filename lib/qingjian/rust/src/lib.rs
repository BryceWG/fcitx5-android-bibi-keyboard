// SPDX-License-Identifier: GPL-3.0-or-later
//! In-process bridge between the fcitx5 Android addon and qingjian's Linux router.
//!
//! The wire format deliberately matches the Linux fcitx5 plugin's JSON messages. That keeps the
//! addon thin and lets the engine-side protocol stay in qingjian instead of being reimplemented
//! in C++.

use std::collections::HashMap;
use std::ffi::{CStr, CString};
use std::fs;
use std::os::raw::c_char;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use std::process;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use qingjian_core::ShuangpinScheme;
use qingjian_linux_server::{
    AssemblySpec, LanguageModelFiles, ModelDirs, Router, RouterConfig, assembly,
};
use qingjian_platform::protocol::linux::LINUX_UI_PROTOCOL;
use qingjian_platform::protocol::{Frame, PROTOCOL_VERSION};
use qingjian_platform::{
    Config, LayoutMode, LocalModelConfig, MAX_PAGE_SIZE, PreeditMode, UserDirs,
};
use serde::Deserialize;
use serde_json::{Value, json};

struct Session {
    identity: Option<Value>,
    capabilities: bool,
}

pub struct Bridge {
    router: Router,
    sessions: HashMap<u64, Session>,
    zero_initial_abbreviation: bool,
    model: LocalModelConfig,
    status_path: std::path::PathBuf,
    last_status: Option<String>,
    last_status_write: Option<Instant>,
}

impl Bridge {
    /// Build a self-contained engine instance from a dictionary, a private user directory and the
    /// selected local model configuration.
    pub fn new(
        dict: &Path,
        user: &Path,
        bundled_root: Option<&Path>,
        model: LocalModelConfig,
    ) -> Result<Self, String> {
        Self::new_with_scheme(dict, user, bundled_root, model, "pinyin")
    }

    /// Same as [`Self::new`], with a qingjian pinyin scheme key (`pinyin`, `xiaohe`, ...).
    pub fn new_with_scheme(
        dict: &Path,
        user: &Path,
        bundled_root: Option<&Path>,
        model: LocalModelConfig,
        scheme: &str,
    ) -> Result<Self, String> {
        Self::new_with_settings(
            dict,
            user,
            bundled_root,
            model,
            scheme,
            &GeneralSettings::default(),
        )
    }

    /// Build with a scheme plus the Android-exposed qingjian input settings.
    pub fn new_with_settings(
        dict: &Path,
        user: &Path,
        bundled_root: Option<&Path>,
        model: LocalModelConfig,
        scheme: &str,
        general: &GeneralSettings,
    ) -> Result<Self, String> {
        let user_dirs = UserDirs::at(user.to_path_buf());
        user_dirs.prepare();
        let mut spec = AssemblySpec::new(dict);
        spec.user = Some(user_dirs.clone());
        if let Some(root) = bundled_root {
            spec.language_model = LanguageModelFiles::find_lite(root);
            let english = root.join("english.qj");
            if english.is_file() {
                spec.english = Some(english);
            }
        }
        let mut engine = assembly::assemble(&spec).map_err(|error| error.to_string())?;
        engine.set_shuangpin(shuangpin_scheme(scheme));
        engine.set_context_memory(model.context_memory_seconds);
        engine.set_chinese_first(general.chinese_first);
        engine.set_spelling_correction(general.spelling_correction);
        qingjian_core::parser::set_zero_initial_abbreviation(general.zero_initial_abbreviation);
        let mut config = Config::default();
        config.general.scheme = scheme.to_owned();
        config.general.page_size = general.page_size.clamp(1, MAX_PAGE_SIZE);
        config.general.preedit = preedit_mode(&general.preedit);
        config.general.layout = layout_mode(&general.layout);
        config.general.english_candidates = general.english_candidates;
        config.general.chinese_first = general.chinese_first;
        config.general.spelling_correction = general.spelling_correction;
        config.general.zero_initial_abbreviation = general.zero_initial_abbreviation;
        config.general.full_width_punctuation = general.full_width_punctuation;
        config.general.english_full_width_punctuation = general.english_full_width_punctuation;
        let mut router = Router::new(engine, RouterConfig::from(&config));
        router.configure_local_model(
            ModelDirs {
                downloaded: Some(user_dirs.models()),
                bundled_root: bundled_root.unwrap_or(Path::new("")).to_path_buf(),
            },
            &model,
        );
        let model_for_status = model.clone();
        let mut bridge = Self {
            router,
            sessions: HashMap::new(),
            zero_initial_abbreviation: general.zero_initial_abbreviation,
            model: model_for_status,
            status_path: user.join("model-status.json"),
            last_status: None,
            last_status_write: None,
        };
        bridge.write_model_status(true);
        Ok(bridge)
    }

    /// Current loaded-model state; also used by the status file writer and model smoke tests.
    pub fn model_status(&self) -> Value {
        json!({
            "version": 1,
            "enabled": self.model.enabled,
            "name": self.model.name.key(),
            "zhiyi_model": self.model.zhiyi_model,
            "zhiyi_tier": self.model.zhiyi_tier.key(),
            "sentence_loaded": self.router.has_sentence_scorer(),
            "generative": self.router.has_generative_sentence_model(),
            "choice_loaded": self.router.has_choice_model(),
        })
    }

    /// Write a truthful runtime model state for the Android settings page. The file is rewritten
    /// when the loaded flags change or every 5 seconds as a heartbeat; readers check updated_at.
    fn write_model_status(&mut self, force: bool) {
        let status = self.model_status();
        let fingerprint = status.to_string();
        let due = self
            .last_status_write
            .is_none_or(|at| at.elapsed() >= Duration::from_secs(5));
        if !force && self.last_status.as_deref() == Some(fingerprint.as_str()) && !due {
            return;
        }
        let updated = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|duration| duration.as_secs())
            .unwrap_or(0);
        let mut file = status;
        if let Some(object) = file.as_object_mut() {
            object.insert("updated_at".to_owned(), json!(updated));
        }
        let Some(parent) = self.status_path.parent() else {
            return;
        };
        if fs::create_dir_all(parent).is_err() {
            return;
        }
        let temporary = parent.join(format!("model-status.{}.part", process::id()));
        if fs::write(&temporary, file.to_string()).is_err() {
            let _ = fs::remove_file(&temporary);
            return;
        }
        if fs::rename(&temporary, &self.status_path).is_err() {
            let _ = fs::remove_file(&temporary);
            return;
        }
        self.last_status = Some(fingerprint);
        self.last_status_write = Some(Instant::now());
    }

    fn open_session(&mut self, body: &Value) -> Option<Value> {
        let local = body.get("session")?.as_u64()?;
        if self.sessions.contains_key(&local) {
            return None;
        }
        if body.get("protocol").and_then(Value::as_u64) != Some(u64::from(PROTOCOL_VERSION)) {
            return None;
        }
        self.router.handle_linux(json!({
            "OpenSession": {
                "session": local,
                "app": body.get("app").cloned().unwrap_or(Value::Null),
                "protocol": PROTOCOL_VERSION,
            }
        }));
        self.sessions.insert(
            local,
            Session {
                identity: None,
                capabilities: false,
            },
        );
        Some(json!({
            "Update": {
                "session": local,
                "frame": Frame::default(),
                "linux_ui": self.router.display_settings(),
            }
        }))
    }

    fn hello(&mut self, body: &Value) -> Option<Value> {
        let local = body.get("session")?.as_u64()?;
        if body.get("version").and_then(Value::as_u64) != Some(u64::from(LINUX_UI_PROTOCOL)) {
            return None;
        }
        let context = body.get("context")?.as_str()?;
        if context.is_empty() || context.len() > 64 {
            return None;
        }
        let generation = body
            .get("generation")?
            .as_u64()
            .filter(|value| *value > 0)?;
        let session = self.sessions.get(&local)?;
        if session.identity.is_some() {
            return None;
        }
        if self.sessions.values().any(|session| {
            session.identity.as_ref().is_some_and(|identity| {
                identity["context"].as_str() == Some(context)
                    || identity["generation"].as_u64() != Some(generation)
            })
        }) {
            return None;
        }
        let identity = json!({
            "generation": generation,
            "context": context,
            "revision": 0,
        });
        self.router.handle_linux(json!({
            "DisplayReporting": {"session": local, "identity": identity}
        }));
        self.sessions.get_mut(&local)?.identity = Some(identity);
        let mut settings = self.router.display_settings();
        settings["session"] = json!(local);
        Some(json!({"LinuxHello": settings}))
    }

    fn linux_event(&mut self, body: &Value) -> Option<Value> {
        let local = body.get("session")?.as_u64()?;
        let event = body.get("event")?;
        let capabilities = event.get("Capabilities").is_some();
        let session = self.sessions.get_mut(&local)?;
        if session.identity.is_none() || (!session.capabilities && !capabilities) {
            return None;
        }
        session.capabilities |= capabilities;
        self.router.handle_linux(json!({
            "LinuxEvent": {"session": local, "event": event}
        }))
    }

    /// Handle one JSON request, exactly like the Linux server's IPC connection does.
    pub fn request(&mut self, request: Value) -> Option<Value> {
        // The parser flag is thread-local. The bridge may be assembled on the preload worker
        // thread, but requests run on fcitx's event thread, so restore it on every request.
        qingjian_core::parser::set_zero_initial_abbreviation(self.zero_initial_abbreviation);
        let response = if let Some(body) = request.get("OpenSession") {
            self.open_session(body)
        } else if let Some(body) = request.get("LinuxHello") {
            self.hello(body)
        } else if let Some(body) = request.get("LinuxEvent") {
            let local = body.get("session").and_then(Value::as_u64).unwrap_or(0);
            match self.linux_event(body) {
                Some(response) => Some(response),
                None => Some(json!({"Ignored": {"session": local}})),
            }
        } else if request.get("Poll").is_some() {
            let local = request.get("Poll")?.get("session")?.as_u64()?;
            let session = self.sessions.get(&local)?;
            if session.identity.is_none() {
                return None;
            }
            self.router.handle_linux(json!({
                "Poll": {"session": local}
            }))
        } else if let Some(body) = request.get("CloseSession") {
            let local = body.get("session")?.as_u64()?;
            self.sessions.remove(&local);
            self.router.handle_linux(json!({
                "CloseSession": {"session": local}
            }))
        } else {
            // DisplayAcknowledged and any future client messages already use global session ids.
            self.router.handle_linux(request)
        };
        self.write_model_status(false);
        response
    }

    /// Drive loading / rescoring / prediction timers. The addon calls this from its poll timer.
    pub fn tick(&mut self) {
        qingjian_core::parser::set_zero_initial_abbreviation(self.zero_initial_abbreviation);
        self.router.tick();
        self.write_model_status(false);
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(default)]
pub struct GeneralSettings {
    pub page_size: usize,
    pub preedit: String,
    pub layout: String,
    pub english_candidates: bool,
    pub chinese_first: bool,
    pub spelling_correction: bool,
    pub zero_initial_abbreviation: bool,
    pub full_width_punctuation: bool,
    pub english_full_width_punctuation: bool,
}

impl Default for GeneralSettings {
    fn default() -> Self {
        Self {
            page_size: 9,
            preedit: "both".to_owned(),
            layout: "vertical".to_owned(),
            english_candidates: true,
            chinese_first: false,
            spelling_correction: true,
            zero_initial_abbreviation: false,
            full_width_punctuation: true,
            english_full_width_punctuation: false,
        }
    }
}

fn preedit_mode(value: &str) -> PreeditMode {
    match value {
        "inline" => PreeditMode::Inline,
        "window" => PreeditMode::Window,
        _ => PreeditMode::Both,
    }
}

fn layout_mode(value: &str) -> LayoutMode {
    match value {
        "horizontal" => LayoutMode::Horizontal,
        _ => LayoutMode::Vertical,
    }
}

fn shuangpin_scheme(key: &str) -> Option<ShuangpinScheme> {
    match key {
        "xiaohe" => Some(ShuangpinScheme::Xiaohe),
        "ziranma" => Some(ShuangpinScheme::Ziranma),
        "microsoft" => Some(ShuangpinScheme::Microsoft),
        "sogou" => Some(ShuangpinScheme::Sogou),
        "abc" => Some(ShuangpinScheme::Abc),
        "xiaolang" => Some(ShuangpinScheme::Xiaolang),
        "shoudao" => Some(ShuangpinScheme::Shoudao),
        "jiajia" => Some(ShuangpinScheme::Jiajia),
        "ziguang" => Some(ShuangpinScheme::Ziguang),
        _ => None,
    }
}

#[derive(Debug, Deserialize)]
struct CreateConfig {
    dict: String,
    user: String,
    #[serde(default)]
    bundled_root: Option<String>,
    #[serde(default)]
    model: LocalModelConfig,
    #[serde(default)]
    scheme: Option<String>,
    #[serde(default)]
    general: GeneralSettings,
}

#[repr(C)]
pub struct QjHandle {
    bridge: Bridge,
}

fn c_string(value: impl AsRef<str>) -> *mut c_char {
    CString::new(value.as_ref())
        .unwrap_or_else(|_| CString::new("<invalid utf-8>").expect("constant string"))
        .into_raw()
}

/// Create a bridge from a JSON config: `{dict, user, bundled_root?, model?}`.
///
/// Returns null on invalid config or when the dictionary cannot be loaded.
#[unsafe(no_mangle)]
pub extern "C" fn qingjian_bridge_new(config: *const c_char) -> *mut QjHandle {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if config.is_null() {
            return None;
        }
        let bytes = unsafe { CStr::from_ptr(config) }.to_str().ok()?;
        let config: CreateConfig = serde_json::from_str(bytes).ok()?;
        let bridge = Bridge::new_with_settings(
            Path::new(&config.dict),
            Path::new(&config.user),
            config.bundled_root.as_deref().map(Path::new),
            config.model,
            config.scheme.as_deref().unwrap_or("pinyin"),
            &config.general,
        )
        .ok()?;
        Some(Box::into_raw(Box::new(QjHandle { bridge })))
    }));
    result.ok().flatten().unwrap_or(std::ptr::null_mut())
}

/// Send one JSON request. The returned string is owned by the caller and must be released with
/// [`qingjian_bridge_free_string`]. A null pointer means malformed input or an internal error;
/// the JSON string `"null"` is a valid "no response" (display acknowledgements, close session).
#[unsafe(no_mangle)]
pub extern "C" fn qingjian_bridge_request(
    handle: *mut QjHandle,
    request: *const c_char,
) -> *mut c_char {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if handle.is_null() || request.is_null() {
            return None;
        }
        let bytes = unsafe { CStr::from_ptr(request) }.to_str().ok()?;
        let request: Value = serde_json::from_str(bytes).ok()?;
        let bridge = unsafe { &mut (*handle).bridge };
        let response = bridge.request(request);
        Some(response.unwrap_or(Value::Null).to_string())
    }));
    match result {
        Ok(Some(response)) => c_string(response),
        _ => std::ptr::null_mut(),
    }
}

/// Advance background model / learning work.
#[unsafe(no_mangle)]
pub extern "C" fn qingjian_bridge_tick(handle: *mut QjHandle) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(handle) = unsafe { handle.as_mut() } {
            handle.bridge.tick();
        }
    }));
}

#[unsafe(no_mangle)]
pub extern "C" fn qingjian_bridge_free_string(value: *mut c_char) {
    if !value.is_null() {
        unsafe {
            drop(CString::from_raw(value));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn qingjian_bridge_destroy(handle: *mut QjHandle) {
    if !handle.is_null() {
        let _ = catch_unwind(AssertUnwindSafe(|| unsafe {
            drop(Box::from_raw(handle));
        }));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn general_settings_defaults_are_stable() {
        let general = GeneralSettings::default();
        assert_eq!(general.page_size, 9);
        assert_eq!(general.preedit, "both");
        assert_eq!(general.layout, "vertical");
        assert!(general.english_candidates);
        assert!(!general.chinese_first);
        assert!(general.spelling_correction);
        assert!(!general.zero_initial_abbreviation);
        assert!(general.full_width_punctuation);
        assert!(!general.english_full_width_punctuation);
    }

    #[test]
    fn invalid_general_enums_fall_back_to_defaults() {
        assert_eq!(preedit_mode("window"), PreeditMode::Window);
        assert_eq!(preedit_mode("inline"), PreeditMode::Inline);
        assert_eq!(preedit_mode("bogus"), PreeditMode::Both);
        assert_eq!(layout_mode("horizontal"), LayoutMode::Horizontal);
        assert_eq!(layout_mode("bogus"), LayoutMode::Vertical);
    }
}
