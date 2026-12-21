// SPDX-License-Identifier: GPL-3.0-or-later
use std::ffi::{CStr, CString};
use std::path::PathBuf;

use qingjian_bridge::{
    qingjian_bridge_destroy, qingjian_bridge_free_string, qingjian_bridge_new,
    qingjian_bridge_request,
};
use serde_json::{Value, json};

fn c(value: &str) -> CString {
    CString::new(value).unwrap()
}

#[test]
fn c_abi_creates_session_and_returns_json() {
    let dict = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../third_party/qingjian/assets/sample/dict.tsv");
    let user = tempfile::tempdir().unwrap();
    let config = json!({
        "dict": dict,
        "user": user.path(),
        "model": {"enabled": false}
    });
    let config = c(&config.to_string());
    let handle = qingjian_bridge_new(config.as_ptr());
    assert!(!handle.is_null(), "bridge handle must be created");

    let request =
        c(&json!({"OpenSession": {"session": 1, "app": "ffi", "protocol": 11}}).to_string());
    let reply_ptr = qingjian_bridge_request(handle, request.as_ptr());
    assert!(!reply_ptr.is_null());
    let reply = unsafe { CStr::from_ptr(reply_ptr) }
        .to_str()
        .unwrap()
        .to_owned();
    let reply: Value = serde_json::from_str(&reply).unwrap();
    assert_eq!(reply["Update"]["session"], 1);
    assert_eq!(reply["Update"]["linux_ui"]["version"], 3);
    qingjian_bridge_free_string(reply_ptr);

    qingjian_bridge_destroy(handle);
}
