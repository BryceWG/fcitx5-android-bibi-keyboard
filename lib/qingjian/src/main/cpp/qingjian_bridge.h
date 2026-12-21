// SPDX-License-Identifier: GPL-3.0-or-later
//! C ABI exported by the Rust qingjian bridge (libqingjian_bridge.a).
#pragma once
#ifdef __cplusplus
extern "C" {
#endif

struct QjHandle;

QjHandle *qingjian_bridge_new(const char *config_json);
char *qingjian_bridge_request(QjHandle *handle, const char *request_json);
void qingjian_bridge_tick(QjHandle *handle);
void qingjian_bridge_free_string(char *value);
void qingjian_bridge_destroy(QjHandle *handle);

#ifdef __cplusplus
}
#endif
