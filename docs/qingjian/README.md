# 青简本地模型接入（知意 / 含章·通变）

本 fork 内置一个 fcitx5 native addon，复用青简 Rust Core 作为**无界面后端**，只保留：

- QWERTY 全拼 / 双拼（设置页可选小鹤、自然码、微软、搜狗、智能 ABC、小浪、首道、拼音加加、紫光；`model.json` 的 `scheme` 字段）
- 含章·通变：整句生成
- 知意：前文重排，轻量（saver）/ 均衡（balanced）/ 高精（accurate）三档

不接入青简自绘键盘、九宫格、滑行、语音、翻译、剪贴板、统计、同步等功能。输入法列表、键盘、候选栏、预编辑和上屏仍由 fcitx5 与宿主提供。

## 结构

```text
third_party/qingjian/          固定提交的青简源码（git subtree，GPL-3.0-or-later）
lib/qingjian/rust/             Rust bridge：C ABI 包装青简 Linux Router
lib/qingjian/src/main/cpp/     fcitx5 addon：键事件 / 预编辑 / 候选 / 上屏适配
lib/qingjian/data/             词库与语言模型（大文件由脚本获取，不入库）
app/                           宿主：模型设置页、SurroundingText、INTERNET
```

数据流：`FcitxInputMethodService` → fcitx5 addon → C ABI → 青简 `Router`（进程内）→ 候选帧 → fcitx5 默认候选栏。

## 构建

前置：JDK 21、Android SDK 36、NDK 28.0.13004108、CMake 3.31.6、Rust 1.100.0（含 Android target）、`extra-cmake-modules`、`gettext`、Python 3。

```bash
rustup toolchain install 1.100.0 --profile minimal --target aarch64-linux-android
./tools/fetch-qingjian-data.sh
CI=1 ./gradlew :app:assembleDebug -PbuildABI=arm64-v8a
```

- 词库 / 语言模型来自青简 v0.4.1 Android 发布包，按 SHA-256 固定；脚本会下载约 75 MB 的 APK 并提取 `dict.qj`、`english.qj`、`zhangju-lite.qjm`。提取结果不入 git。
- `lib/qingjian/src/main/cpp/CMakeLists.txt` 在 native 构建时调用 cargo 交叉编译 Rust bridge；需要 `cargo` 在 `PATH` 中。
- 若本地不跑 `fetch-qingjian-data.sh`，CMake 会退回仓库内的极小样例词库，只用于构建自测，不能作为正常输入法使用。
- CI 见 `.github/workflows/build-arm64.yml` 与 `ci.yml`；发布仍以 CI 构建的 APK 为准。

## 模型管理

主设置 → **青简模型**：

0. “输入方案”选择全拼或双拼键位；更换后重启 fcitx。双拼键位由青简 Core 处理，addon 不自行展开。
1. 选择通变或知意的一档；首次点击会确认并下载（约 42 MB / 43 MB / 175 MB / 204 MB）。
2. 下载逐块校验 SHA-256，合并后再校验整包，解压到应用私有目录 `extData/data/qingjian/downloads/models/<id>/`。
3. 切换模型写入 `model.json` 并重启 fcitx；下一次打开青简时加载。
4. 选“不使用本地模型”时只用词库与章句轻量语言模型。

模型文件不随 APK 分发；由用户主动下载到应用私有目录。隐私输入框不读取、不上传前文；本地推理不联网。

## 隐私与降级

- 密码 / `Sensitive` 输入框：宿主不读取前文；青简侧丢弃组句与学习记录，且不请求云端。
- 取不到前文时：青简退回本会话历史（`context_memory_seconds` 默认 30 秒，见上游配置）。
- 模型未下载 / 加载失败 / 内存不足：继续用词库与语言模型，不影响基本拼音输入。
- 网络只用于模型下载；没有账号、没有遥测。

## 已知限制 / 待真机验证

- 当前环境没有 Android 真机或模拟器，尚未做完整输入链路真机回归。
- 首次打开青简时同步加载词库与 43 MB 语言模型；真机上需测量首键延迟与内存增量。
- 青简模型名/logo 属于上游品牌，发布前需确认名称使用；代码许可见 `LICENSES.md`。
