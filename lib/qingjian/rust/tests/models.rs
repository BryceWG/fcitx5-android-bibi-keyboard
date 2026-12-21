// SPDX-License-Identifier: GPL-3.0-or-later
use std::path::PathBuf;
use std::thread;
use std::time::Duration;

use qingjian_bridge::Bridge;
use qingjian_platform::{LocalModel, LocalModelConfig, ZhiyiTier};
use serde_json::{Value, json};

fn resources() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../lib/qingjian/data")
}

fn model_root() -> PathBuf {
    std::env::var_os("QINGJIAN_TEST_MODEL_ROOT")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("/tmp/qj-models"))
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

fn key_with_before(character: &str, virtual_key: u32, before: &str) -> Value {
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
                    "selection_supported": true,
                    "surrounding": {"before": before, "after": ""}
                }
            }
        }
    })
}

fn smoke(model: LocalModelConfig, tag: &str) {
    let root = model_root();
    if !root.join("downloads/models").exists() || !resources().join("dict.qj").is_file() {
        eprintln!("skipping {tag}: run tools/fetch-qingjian-data.sh and prepare {root:?}");
        return;
    }
    let mut bridge = Bridge::new(
        &resources().join("dict.qj"),
        &root,
        Some(&resources()),
        model,
    )
    .expect("bridge");
    let opened = bridge
        .request(json!({"OpenSession": {"session": 1, "app": "smoke", "protocol": 11}}))
        .expect("open");
    assert_eq!(opened["Update"]["session"], 1);
    bridge
        .request(json!({
            "LinuxHello": {"version": 3, "session": 1, "generation": 1, "context": "smoke-context"}
        }))
        .expect("hello");
    bridge
        .request(json!({
            "LinuxEvent": {
                "session": 1,
                "event": {"Capabilities": {"sensitive": false, "password": false, "disabled": false}}
            }
        }))
        .expect("capabilities");
    let mut status = Value::Null;
    for _ in 0..240 {
        thread::sleep(Duration::from_millis(50));
        bridge.tick();
        status = bridge.model_status();
        if status["sentence_loaded"] == true || status["choice_loaded"] == true {
            break;
        }
    }
    assert!(
        status["sentence_loaded"] == true || status["choice_loaded"] == true,
        "{tag}: model did not load: {status}"
    );
    if tag == "zhiyi-feather" {
        assert_eq!(status["choice_loaded"], true, "{tag}: {status}");
    } else {
        assert_eq!(status["sentence_loaded"], true, "{tag}: {status}");
        assert_eq!(status["generative"], true, "{tag}: {status}");
    }
    // Zhiyi with context must actually move the real first candidate (天 -> 甜); Tongbian
    // generates a sentence candidate and marks the frame.
    let (input, before) = if tag == "zhiyi-feather" {
        ("tian", "这个苹果很")
    } else {
        ("jintian", "")
    };
    for ch in input.chars() {
        let event = if before.is_empty() {
            key(&ch.to_string(), ch.to_ascii_uppercase() as u32)
        } else {
            key_with_before(&ch.to_string(), ch.to_ascii_uppercase() as u32, before)
        };
        bridge.request(event).expect("key");
    }
    let initial = bridge
        .request(json!({"Poll": {"session": 1}}))
        .expect("poll");
    let initial_first = initial["Update"]["frame"]["candidates"]["items"][0]["text"]
        .as_str()
        .unwrap_or("")
        .to_owned();
    let mut marker = false;
    let mut update = Value::Null;
    for _ in 0..400 {
        thread::sleep(Duration::from_millis(50));
        update = bridge
            .request(json!({"Poll": {"session": 1}}))
            .unwrap_or_else(|| panic!("no poll response for {tag}"));
        if update["Update"]["frame"]["model_rescored"] == true {
            marker = true;
            break;
        }
    }
    assert!(
        update["Update"]["frame"]["candidates"]["items"]
            .as_array()
            .is_some_and(|items| !items.is_empty()),
        "{tag}: no candidates after model load: {update}"
    );
    assert!(marker, "{tag}: model never marked model_rescored: {update}");
    let final_items = update["Update"]["frame"]["candidates"]["items"]
        .as_array()
        .expect("items");
    let final_first = final_items[0]["text"].as_str().unwrap_or("");
    if tag == "zhiyi-feather" {
        assert_eq!(initial_first, "天", "{tag}: initial first candidate");
        assert_eq!(
            final_first, "甜",
            "{tag}: model did not rerank first candidate"
        );
    } else {
        assert!(
            final_items.iter().any(|item| item["kind"] == "Generated"),
            "{tag}: no Generated candidate: {update}"
        );
    }
    eprintln!(
        "{tag}: model loaded, model_rescored reached; first {initial_first} -> {final_first}"
    );
}

#[test]
#[ignore = "requires fetched dict/LM and downloaded qingjian models"]
fn zhiyi_saver_attaches() {
    smoke(
        LocalModelConfig {
            enabled: true,
            name: LocalModel::Zhiyi,
            zhiyi_model: "zhiyi-feather".to_owned(),
            zhiyi_tier: ZhiyiTier::Saver,
            ..LocalModelConfig::default()
        },
        "zhiyi-feather",
    );
}

#[test]
#[ignore = "requires fetched dict/LM and downloaded qingjian models"]
fn tongbian_attaches() {
    smoke(
        LocalModelConfig {
            enabled: true,
            name: LocalModel::Tongbian,
            ..LocalModelConfig::default()
        },
        "hanzhang-tongbian",
    );
}
