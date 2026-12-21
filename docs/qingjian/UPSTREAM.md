# 青简上游同步说明

青简源码位于 `third_party/qingjian/`，是 git subtree（squash），固定自
`qingjian-team/qingjian` 的 `e5467ebc`（v0.4.2-dev，基于上游 `main`）。
`tools/release/models.lock` 与 `tools/release/dicts.lock` 记录随包模型/词库版本。

## 已记录的最小补丁

Android 交叉编译时 `qingjian-predict` 默认走 `native-tls` / OpenSSL，会失败。因此只改了 2 行依赖声明，改用 rustls：

- `third_party/qingjian/crates/qingjian-platform/Cargo.toml`
- `third_party/qingjian/apps/linux/server/Cargo.toml`

```toml
qingjian-predict = { path = "...", default-features = false, features = ["rustls"] }
```

另有一个只读诊断补丁（不改变候选生成行为）：

- `third_party/qingjian/crates/qingjian-core/src/engine/query/mod.rs`：增加 `Engine::last_model_used()`，返回最近一次查询是否有本地模型参与（重排、选词或生成）。
- `third_party/qingjian/apps/linux/server/src/dispatch/rescore/mod.rs`：增加 `Router::last_model_used()` 转发该状态；另加 `has_generative_sentence_model()` 供诊断。
- `lib/qingjian/rust/src/lib.rs` 在响应帧里附加 `model_rescored` 字段，Android addon 据此在候选前显示 `✦模型`；Linux 客户端会忽略未知字段。

其余青简源码保持不变。升级上游时：

```bash
git subtree pull --prefix third_party/qingjian https://github.com/qingjian-team/qingjian.git main --squash
# 重新应用上述 rustls 补丁与 last_model_used 诊断补丁，然后：
cd third_party/qingjian
RUSTUP_TOOLCHAIN=1.100.0 cargo check -p qingjian-linux-server --target aarch64-linux-android --locked
```

## 我们新增的部分

- `lib/qingjian/rust`：新 crate，C ABI 包装 Linux `Router`/`handle_linux`；不改青简协议。
- `lib/qingjian/src/main/cpp`：从 `apps/linux/fcitx5/src` 移植的薄插件。主要差异：
  - IPC 从 Unix socket 改为进程内 C ABI（`ipc/connection.cpp`）。
  - key 事件强制同步路径（Android 无 Linux D-Bus 前端）。
  - 去掉 socket 监视器；移除未使用的异步队列/native 路径，按键走同步进程内 bridge。
  - 支持全拼/双拼、模型与常用输入行为设置（`settings.json`）；C++ 读取后经 `general` 传给 Rust，再由 engine/RouterConfig 应用。
  - 数据路径使用 fcitx `StandardPaths`：系统资源 `usr/share/qingjian`，用户目录 `XDG_DATA_HOME/qingjian`。
- 模型加载/重排/知意三档全部复用上游 Linux `dispatch/rescore`，未在 addon 中另写推理。

## 更新检查清单

1. 先跑 `cargo test --manifest-path lib/qingjian/rust/Cargo.toml --test protocol`，再跑被忽略的模型 smoke（需先下载通变/知意）。
2. 检查 `LocalModelConfig` / `ZhiyiTier` / `LocalModel` 的序列化字段是否改名；`model.json` 由宿主写入。
3. 检查 Linux 插件协议版本（当前 `PROTOCOL_VERSION=11`、`LINUX_UI_PROTOCOL=3`）；如果上游升级，addon 的 `OpenSession`/`LinuxHello` 常量需同步。
4. 重新执行 `lib/qingjian/src/main/cpp` diff，避免把上游未审的 IPC/异步路径带进 Android；同步核对 `GeneralSettings` 字段与 `Connection::config`。
5. 上游若新增模型目录布局（如知意目录名），同步修改 `app/.../qingjian/QingjianModelStore.kt` 与 `res/raw/qingjian_models.json`。
6. 同步核对 `Engine::last_model_used()` / `Router::last_model_used()` 诊断补丁，以及 addon 的 `model_rescored` → `✦模型` 候选标记。
