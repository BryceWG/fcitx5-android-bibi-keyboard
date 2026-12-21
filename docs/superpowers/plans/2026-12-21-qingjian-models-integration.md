# 青简双模型接入 fcitx5-android 实现计划

> **面向 AI 代理的工作者：** 必需子技能：使用 subagent-driven-development（推荐）或 executing-plans 逐任务实现此计划。步骤使用复选框（`- [ ]`）语法跟踪进度。

**目标：** 在 `Iksutuy/fcitx5-android-bibi-keyboard` 中内置青简引擎与“含章·通变 / 知意”两款本地模型，使用 fcitx5 自有键盘与候选栏，不接入青简自绘 UI、九宫格/14 键、滑行、语音、翻译、剪贴板、统计或同步。

**架构：** 青简 Rust Core 与模型保持独立；青简的 Linux `Router`/dispatch 作为无界面输入后端，经 C ABI 暴露给一个新建的 fcitx5 native addon。addon 只做事件、预编辑、候选和上屏映射。宿主只增加最小 hook：`SurroundingText`、`INTERNET` 和模型管理入口。所有新增文件放在新目录/新模块，不改 fcitx5 core、libime、现有语音/AIDL 与剪贴板桥接。

**技术栈：** Rust 1.100、fcitx5 Android native addon（C++20/CMake 3.31.6）、NDK 28.0.13004108、Kotlin、Gradle、Android SDK 36。

**规格：** 本计划；范围与约束依据 2026-12-21 对话结论。

## 全局约束

- 保留 `applicationId = "org.fcitx.fcitx5.android"`、现有 AIDL 语音链路、剪贴板桥接，以及 SyncClipboard 插件兼容性；不修改 `Fcitx5-SyncClipboard` 插件。
- 只做 QWERTY 拼音/双拼；模型为通变与知意三档；同一时间只启用一个模型；不接入其他青简功能。
- 不修改 fcitx5 core、libime 或自绘键盘；青简侧不引用 fcitx5 头文件，Rust 引擎不得依赖 Android/fcitx5 UI。
- 青简代码作为独立子树 `third_party/qingjian/` 固定到明确提交；只保留最小 Android 构建补丁（`qingjian-predict`/`qingjian-platform` 使用 rustls），补丁单独记录，便于同步上游。
- 许可证：青简代码与通变 GPL-3.0-or-later；知意 Apache-2.0；组合分发按 GPLv3 合规，保留 LICENSE/署名，不使用青简名称/logo 作为产品标识。
- 所有改动按 Conventional Commits 提交到 `feat/qingjian-models`，每个可验证单元独立提交，最后 push；最终 release 由 CI 构建，不用本地 release APK 作为结论。
- 不破坏 `UPSTREAM_SYNC.md` 记录的上游合并流程；宿主改动必须最小且集中记录。

## 审查重点

- 宿主包名、签名与语音/AIDL 绑定地址是否保持不变。
- 模型未就绪、加载失败、隐私输入框、失焦时是否安全降级且不丢按键。
- 知意的光标前文在 `SurroundingText` 不可用时是否降级到会话记忆。
- 模型切换/关闭时旧异步结果是否作废，候选页/高亮是否被错误替换。
- 新增 native 库是否会与 host 已打包的 `libc++_shared`/`libFcitx5` 冲突或增大到不可接受。

## 文件结构

- `third_party/qingjian/`：固定版本青简源码，仅构建补丁；不修改核心逻辑。
- `lib/qingjian/rust/`：新 Rust bridge crate，依赖青简 Core/neural/Linux dispatcher，提供 C ABI；不引用 fcitx5。
- `lib/qingjian/src/main/cpp/`：青简 fcitx5 native addon（事件/候选/预编辑/上屏映射）与 fcitx 配置；对应新的 `lib/qingjian` Android 模块。
- `lib/qingjian/build.gradle.kts`、`src/main/AndroidManifest.xml`：新增模块与 native 构建。
- `app/`：仅最小宿主改动——模块依赖、`INTERNET`、SurroundingText 桥、青简设置/模型管理入口。
- `docs/qingjian/`：集成说明、构建、许可证与上游同步；`docs/superpowers/plans/`：本计划。
- `app/src/test`：宿主纯逻辑与模型管理单元测试；`lib/qingjian/rust`：bridge/模型状态机测试。

## 任务

- [x] 1. 引入青简固定版本子树并记录许可证/构建补丁；确认 Android arm64 编译最小 bridge。  
  - 测试：`cargo check -p qingjian-linux-server --target aarch64-linux-android --locked`；`git diff -- third_party/qingjian` 只包含已记录补丁。
- [x] 2. 建立 `lib/qingjian/rust` C ABI：创建/销毁 Router、发送协议消息、tick、模型配置；编写不依赖 fcitx 的 Rust 测试。  
  - 测试：pinyin 输入→候选→选词上屏；会话切换/释放；panic 边界不跨 FFI。
- [ ] 3. 建立 `lib/qingjian` Android/native 模块并接入 app：addon 注册、输入法条目、CMake/Gradle 构建；先验证 fcitx5 能列出青简输入法。
  - 状态：模块、addon 注册、CMake/Gradle 构建与 CI arm64 Release 已完成；真机输入法枚举待验证。  
  - 测试：模块编译、CI arm64 构建、宿主启动不崩溃。
- [ ] 4. 移植 Linux fcitx5 薄插件的键事件、预编辑、候选、上屏与隐私映射，IPC 改为 C ABI；实现 QWERTY 拼音/双拼。
  - 状态：C++ addon、C ABI 适配、全拼/九套双拼键位已实现；Rust 协议测试覆盖候选/选词/失焦/双拼；真机端到端回归待验证。  
  - 测试：Rust bridge 场景测试 + addon 端到端脚本/模拟 key 事件；候选选择、翻页、失焦提交。
- [ ] 5. 接入模型：通变复用 Linux 路径；知意从 Windows `rescore` 移植到 Linux Router/addon，支持三档与同一时间单模型；处理异步加载与结果作废。
  - 状态：通变/知意三档加载与模型配置已接入；知意模型文件校验、归档校验、失败清理有测试；真实模型 smoke test（ignored）通过；真机切换/结果作废/首键延迟待验证。  
  - 测试：加载/切换/关闭、未下载模型、隐私输入、翻页/高亮保护、旧结果不覆盖；模型文件可缺省。
- [x] 6. 宿主最小能力与模型管理：`SurroundingText`、`INTERNET`、模型下载/选择存储、fctix addon config；尽量把宿主改动集中在新文件。  
  - 测试：能力开关、下载状态、模型选择持久化、无网络降级；JVM 测试保持现有语音测试全绿。
- [ ] 7. 数据/模型分发、许可证与文档：青简词库/语言模型/模型文件按固定校验获取或随包；补充 GPL/Apache 声明；更新 `UPSTREAM_SYNC`/集成文档。
  - 状态：数据脚本/校验、文档、许可证清单已完成；根 LICENSE 选择与青简名称/logo 使用许可仍需发布前确认。  
  - 测试：CI 从干净树构建；许可证文件存在；无未授权品牌使用。
- [ ] 8. 性能/功耗冒烟：在真实设备上记录模型加载、P50/P95、内存、功耗增量；至少完成通变，知意按结果决定默认档位。
  - 状态：无可用真机/模拟器（无 adb 设备、无 /dev/kvm），尚未采集。  
  - 测试：记录设备/构建/模型哈希；不把桌面数据当手机数据。

## 验证

- 本地：Rust 测试、Gradle JVM/native 构建、addon 启动与输入法枚举。
- CI：现有语音/AIDL 测试 + 青简测试；`assembleRelease` arm64 通过。
- 真机：输入法可见、拼音/双拼候选、选词、翻页、失焦、模型切换、隐私输入、应用包名兼容。

## 进度记录（2026-12-21）

- 分支：`feat/qingjian-models`，基于 `origin/master` `0bcaf4f6`，已合并最新 master。
- 已推送提交：`4beda62`（计划）、`ca1e040b`（vendor + rustls）、`c22ff893`（bridge）、`2a2868e9`（addon）、`d1c008d8`（SurroundingText/INTERNET）、`9c94a002`（模型管理）、`88dec188`（CI）、`7ad3b66f`（feat 触发）、`94e39947`（CI 环境）、`63055e26`（文档/许可证）、`9959e87d`（merge master）、`14c26528`（C ABI/协议测试）、`66dd13e7`（解包校验）、`aee25127`（CI APK 路径）、`278f5838`（知意完整文件校验）、`714512d3`（全拼/双拼）、`e09cb84e`（下载失败清理测试，最新）。
- 自动验证：`cargo test`、JVM `Qingjian*` 测试、Debug/Release arm64 构建；CI `Build arm64-v8a APK` 成功并已核验 artifact（APK 含 `libqingjian.so`、词典/语言模型，manifest 含 `INTERNET`、原语音权限与 AIDL 权限）。
- 真机/模拟器：当前环境无设备，未执行输入法枚举、候选/翻页/失焦/隐私/模型切换/首键延迟/功耗；这些仍是发布前阻塞项。
- 版本：本分支为 v0.4.0 之后的向后兼容新功能，建议下一个版本 `v0.5.0`；未修改 `VERSION`、未发布。
