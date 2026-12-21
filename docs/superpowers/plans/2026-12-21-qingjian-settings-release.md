# 青简设置、下载通知与 v0.5.0 发布实现计划

> **面向 AI 代理的工作者：** 必需子技能：使用 subagent-driven-development（推荐）或 executing-plans 逐任务实现此计划。步骤使用复选框（`- [ ]`）语法来跟踪进度。

**目标：** 在现有青简集成上增加前台服务/通知模型下载、完整设置页（集成配置 + 推荐常用输入行为）、下载管理与设置恢复，review/CI 后合并并由 auto-release 发布 v0.5.0。

**架构：** 见 [docs/qingjian/ARCHITECTURE.md](../../qingjian/ARCHITECTURE.md)。配置拆为沿用 `model.json`（模型/scheme/上下文记忆）与新增 `settings.json`（常用输入行为/下载源）；C++ 读取后经 C ABI 传给 Rust，Rust 构造 `Config` 并应用 engine/RouterConfig。下载由 `QingjianDownloadService` 前台服务执行，`StateFlow` 驱动设置页，通知带进度/取消。设置入口为 `设置 → Fcitx → 青简`。

**技术栈：** Kotlin/AndroidX Preference、Foreground Service、Coroutines/StateFlow、C++20/CMake、Rust 1.100、Serde、现有 Gradle/CI。

**规格：** [docs/qingjian/ARCHITECTURE.md](../../qingjian/ARCHITECTURE.md)

## 全局约束

- 不改变 `applicationId`、语音/AIDL、SyncClipboard/剪贴板桥；不做青简自绘键盘或额外输入方式。
- 所有 UI 文案、枚举标签进 `values` 与 `values-zh-rCN` 资源；不写硬编码 UI 字符串或空占位。
- 不改 `third_party/qingjian`（vendored）；只改 `lib/qingjian` bridge/addon 与 app。
- 先写失败测试再实现纯逻辑；Android Service/UI 至少保证编译与可测纯逻辑测试。
- 先 commit 再 push；PR CI 全绿后合并；发布只走仓库 auto-release 工作流，不本地伪造。

## 审查重点

- 设置/模型写入是否原子、旧 `model.json` 是否仍兼容（无 context 字段、无 settings 文件）。
- C++/Rust 读取的每个设置是否真的改变 Router/engine 行为；非法值是否安全回退。
- 前台服务是否立即 `startForeground`、取消/失败/进程销毁是否清理通知和任务；拒绝通知权限仍下载。
- 设置页入口、返回、离开/重进页面时下载状态与模型选中状态是否正确。
- 删除当前模型/恢复默认是否清空选择并重启 fcitx；是否误删模型文件。

## 任务

- [x] 1. 设置存储与下载源纯逻辑：新增 `QingjianSettingsStore`、`QingjianDownloadSource`，给 `QingjianModelStore` 增加 `context_memory_seconds`；先写单测覆盖默认值、读写、旧文件兼容、source 映射。
  - 测试：`QingjianSettingsStoreTest`、`QingjianDownloadSourceTest`、更新 `QingjianModelStoreTest`。
- [x] 2. Rust/C++ 配置传递：`GeneralSettings`、`Bridge::new_with_settings`、engine setters/context memory；`Connection::config` 读取 `settings.json` 并传 `general`；先写 Rust 配置测试。
  - 测试：`cargo test` protocol/ffi，新增 general/context 验证；`assembleDebug`。
- [x] 3. 前台下载服务：manifest 权限/服务、`QingjianDownloadState`、`QingjianDownloadNotifications`、`QingjianDownloadService`；下载源接入 `QingjianModelDownloader`；测试状态/source helper 与编译。
  - 测试：JVM 可测逻辑 + 本地 `assembleDebug`。
- [x] 4. 设置页重构：`QingjianSettingsFragment` 替换旧 fragment；新路由 `SettingsRoute.Qingjian`、主入口改名；分类（输入方案/模型/常用输入行为/下载与通知/模型管理）；通知权限请求、下载观察、取消、删除、恢复默认；字符串资源。
  - 测试：JVM 测试编译；本地 debug 构建。
- [ ] 5. 文档、完整验证、review、push：更新 README/UPSTREAM_SYNC/docs；运行选定 JVM 测试、Rust 测试、构建；请求独立 review 并修复；commit/push；PR #15 更新。
- [ ] 6. 合并与发布：等待 PR CI 全绿，合并 master；监控 auto-release 生成 v0.5.0；验证 GitHub Release、tag、签名 APK 资产。
