// SPDX-License-Identifier: GPL-3.0-or-later
use std::fs;
use std::path::PathBuf;

use qingjian_bridge::{Bridge, GeneralSettings};
use qingjian_platform::LocalModelConfig;
use serde_json::{Value, json};

fn sample_dict() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../third_party/qingjian/assets/sample/dict.tsv")
}

fn key(character: &str, virtual_key: u32) -> Value {
    json!({
        "LinuxEvent": {
            "session": 1,
            "event": {
                "Key": {
                    "event": {
                        "virtual_key": virtual_key,
                        "character": character,
                        "modifiers": {
                            "ctrl": false, "shift": false, "alt": false, "win": false,
                            "caps": false, "english_mode": false
                        }
                    },
                    "release": false,
                    "selection_supported": true
                }
            }
        }
    })
}

fn opened() -> (Bridge, tempfile::TempDir) {
    opened_with_scheme("pinyin")
}

fn opened_with_scheme(scheme: &str) -> (Bridge, tempfile::TempDir) {
    opened_with_settings(scheme, GeneralSettings::default())
}

fn opened_with_settings(scheme: &str, general: GeneralSettings) -> (Bridge, tempfile::TempDir) {
    let dir = tempfile::tempdir().unwrap();
    let bridge = Bridge::new_with_settings(
        &sample_dict(),
        dir.path(),
        None,
        LocalModelConfig::default(),
        scheme,
        &general,
    )
    .unwrap();
    (handshake(bridge), dir)
}

fn handshake(mut bridge: Bridge) -> Bridge {
    let opened = bridge
        .request(json!({"OpenSession": {"session": 1, "app": "test", "protocol": 11}}))
        .unwrap();
    assert_eq!(opened["Update"]["session"], 1);
    assert_eq!(opened["Update"]["linux_ui"]["version"], 3);
    let hello = bridge
        .request(json!({
            "LinuxHello": {"version": 3, "session": 1, "generation": 1, "context": "0123456789abcdef"}
        }))
        .unwrap();
    assert_eq!(hello["LinuxHello"]["version"], 3);
    bridge
        .request(json!({
            "LinuxEvent": {
                "session": 1,
                "event": {"Capabilities": {"sensitive": false, "password": false, "disabled": false}}
            }
        }))
        .unwrap();
    bridge
}

#[test]
fn pinyin_candidates_are_rendered_and_first_candidate_commits() {
    let (mut bridge, _dir) = opened();
    let first = bridge.request(key("n", 0x4e)).unwrap();
    assert_eq!(first["KeyResult"]["outcome"], "Consumed");
    let second = bridge.request(key("i", 0x49)).unwrap();
    let frame = &second["KeyResult"]["frame"];
    assert_eq!(frame["candidates"]["items"][0]["text"], "你");
    assert_eq!(frame["page"], 0);
    assert_eq!(frame["model_rescored"], false);

    let selected = bridge.request(key("1", 0x31)).unwrap();
    assert_eq!(selected["KeyResult"]["commit"], "你");
}

#[test]
fn writes_runtime_model_status_file() {
    let (mut bridge, dir) = opened();
    let path = dir.path().join("model-status.json");
    let status: Value = serde_json::from_str(&fs::read_to_string(&path).unwrap()).unwrap();
    assert_eq!(status["enabled"], false);
    assert_eq!(status["sentence_loaded"], false);
    assert_eq!(status["choice_loaded"], false);
    assert!(status["updated_at"].as_u64().unwrap() > 0);
    bridge.tick();
    let again: Value = serde_json::from_str(&fs::read_to_string(&path).unwrap()).unwrap();
    assert_eq!(again["enabled"], false);
}

#[test]
fn focus_out_commits_raw_pinyin_and_resets_frame() {
    let (mut bridge, _dir) = opened();
    bridge.request(key("n", 0x4e)).unwrap();
    bridge.request(key("i", 0x49)).unwrap();
    let response = bridge
        .request(json!({
            "LinuxEvent": {
                "session": 1,
                "event": {"Deactivate": {"focus_out": true, "client_preedit": false, "capability_changed": false}}
            }
        }))
        .unwrap();
    assert_eq!(response["KeyResult"]["commit"], "ni");
    assert!(
        response["KeyResult"]["frame"]["candidates"]["items"]
            .as_array()
            .is_some_and(Vec::is_empty)
    );
}

#[test]
fn xiaohe_shuangpin_keys_produce_expected_syllables() {
    let (mut bridge, _dir) = opened_with_scheme("xiaohe");
    for (character, virtual_key) in [("n", 0x4e), ("i", 0x49), ("h", 0x48), ("c", 0x43)] {
        bridge.request(key(character, virtual_key)).unwrap();
    }
    let response = bridge.request(json!({"Poll": {"session": 1}})).unwrap();
    let items = &response["Update"]["frame"]["candidates"]["items"];
    assert_eq!(
        items[0]["text"], "你好",
        "xiaohe nihc should become ni'hao: {response}"
    );
}

#[test]
fn unknown_session_event_is_ignored() {
    let (mut bridge, _dir) = opened();
    let response = bridge
        .request(json!({"LinuxEvent": {"session": 99, "event": {"Focus": {"focused": true}}}}))
        .unwrap();
    assert_eq!(response["Ignored"]["session"], 99);
}

#[test]
fn bridge_can_cross_threads() {
    fn assert_send<T: Send>() {}
    assert_send::<Bridge>();
}

#[test]
fn general_settings_apply_page_size_to_candidates() {
    let general = GeneralSettings {
        page_size: 1,
        preedit: "window".to_owned(),
        layout: "horizontal".to_owned(),
        english_candidates: false,
        chinese_first: true,
        spelling_correction: false,
        zero_initial_abbreviation: true,
        full_width_punctuation: false,
        english_full_width_punctuation: true,
    };
    let (mut bridge, _dir) = opened_with_settings("pinyin", general);
    let first = bridge.request(key("n", 0x4e)).unwrap();
    assert_eq!(first["KeyResult"]["outcome"], "Consumed");
    let second = bridge.request(key("i", 0x49)).unwrap();
    let items = &second["KeyResult"]["frame"]["candidates"]["items"];
    assert_eq!(
        items.as_array().map(Vec::len),
        Some(1),
        "page_size=1 must render one item: {second}"
    );
}

#[test]
fn zero_initial_abbreviation_is_applied_on_the_request_thread() {
    let dir = tempfile::tempdir().unwrap();
    let dict = dir.path().join("dict.tsv");
    fs::write(&dict, "安全\tan quan\t1000\n啊全\ta quan\t1\n").unwrap();
    let general = GeneralSettings {
        zero_initial_abbreviation: true,
        ..GeneralSettings::default()
    };
    let bridge = Bridge::new_with_settings(
        &dict,
        &dir.path().join("user"),
        None,
        LocalModelConfig::default(),
        "pinyin",
        &general,
    )
    .unwrap();
    let response = std::thread::spawn(move || {
        let mut bridge = handshake(bridge);
        for (character, virtual_key) in [
            ("a", 0x41),
            ("q", 0x51),
            ("u", 0x55),
            ("a", 0x41),
            ("n", 0x4e),
        ] {
            bridge.request(key(character, virtual_key)).unwrap();
        }
        bridge.request(json!({"Poll": {"session": 1}})).unwrap()
    })
    .join()
    .unwrap();
    assert_eq!(
        response["Update"]["frame"]["candidates"]["items"][0]["text"], "安全",
        "zero-initial setting must apply on the fcitx request thread: {response}"
    );
}
