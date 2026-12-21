// SPDX-License-Identifier: GPL-3.0-or-later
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
    let mut bridge = Bridge::new_with_settings(
        &sample_dict(),
        dir.path(),
        None,
        LocalModelConfig::default(),
        scheme,
        &general,
    )
    .unwrap();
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
    (bridge, dir)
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

    let selected = bridge.request(key("1", 0x31)).unwrap();
    assert_eq!(selected["KeyResult"]["commit"], "你");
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
