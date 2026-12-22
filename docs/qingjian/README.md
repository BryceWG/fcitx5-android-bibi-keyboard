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

## 设置与管理

路径：**设置 → Fcitx → 青简**（`QingjianSettingsFragment`）。页面分组：

1. **输入方案**：全拼 / 9 套双拼键位；双拼由青简 Core 处理，addon 不自行展开。
2. **模型**：关闭模型 / 通变 / 知意三档；首次点击确认并下载（约 42 MB / 43 MB / 175 MB / 204 MB）；上下文记忆秒数（0 = 一直保留，默认 60）。
3. **常用输入行为**：每页候选数（1–10）、预编辑显示（行内+候选窗 / 仅行内 / 仅候选窗）、候选布局（竖排/横排）、英文候选、中文优先、拼写纠错、零声母简写、中文/英文全角标点。
4. **下载与通知**：下载源（自动 / GitHub / Gitee）、通知权限状态与系统设置入口。
5. **模型管理**：已安装模型占用、删除已安装模型（当前模型会先清除选择）、恢复默认输入/下载设置（保留已下载模型）。

输入/模型/方案修改会写入 `model.json` 或 `settings.json`，去抖约 500 ms 后重启 fcitx；下载源只影响下一次下载。

### 输入法选择（模型生效前提）

青简模型只在 **青简** 输入法中运行，内置 **拼音** 输入法不会调用 `libqingjian`。安装包让 `qingjian` addon 随 fcitx 启动加载（`OnDemand=False`），Android 配置的 `Library` 必须是 `libqingjian`（加载器按 `Library + .so` 查找 APK 内 `lib/arm64-v8a/libqingjian.so`）；新建中文配置默认输入法为青简。已有拼音配置在选择模型后，键盘服务在输入框聚焦时若当前仍是 `pinyin` 会尝试迁移到青简（不覆盖英文等显式选择）。空格键标签应显示「青简」；若仍显示「拼音」，重新打开键盘或在 设置 → 输入法 中启用并选择「青简」。

## 模型测试与介入提示

本地模型只在中文输入框组句时运行，**停键约 0.3–0.5 秒后**结果才到达，且只重排第一页候选；短词看起来常常没变化。

- **知意**：读光标前文重排第一页候选。先上屏不同前文（如“今天天气”/“明天开会”），再输入同一串拼音，比较首选。
- **含章·通变**：给整句候选重排，词库拼不出整句时补出候选。输入 6 个音节以上的长拼音并停顿，观察整句首选。
- 设置页“模型”分组新增 **模型工作状态** 与 **如何测试模型**：显示当前选择、文件是否安装，以及 Rust bridge 写入的**实际加载状态**（`model-status.json`，60 秒内有效；`模型已在 fcitx 中加载 / 等待加载 / 未确认加载`）。模型未加载时不再显示“当前使用”。
- 通变对少于 6 个字母的输入不会调用生成；长句请耐心等模型结果（2 秒超时丢弃结果的旧行为已移除）。知意选词重排通常需停顿后下一拍生效。
- 候选前出现 `✦模型` 表示该轮经过本地模型（重排、选词、生成或 `Generated` 直出）；`☁` 仍表示云联想。
- 模型加载状态由 `lib/qingjian/rust/src/lib.rs` 在模型标志变化时写入 `model-status.json`（5 秒心跳刷新时间戳），C++ 只在候选栏真正画出 `✦` 后置位同帧补画状态，避免假标记或丢标记。
- 修改/下载模型会自动重启 fcitx；切换测试时可用“不使用本地模型”对比。

模型下载由 `QingjianDownloadService` 前台服务执行：

- 离开设置页/切后台仍继续下载；进度通知带取消 action；完成/失败通知保留。
- Android 13+ 首次下载前请求 `POST_NOTIFICATIONS`；拒绝后仍继续下载，但通知不可见。
- 下载逐块校验 SHA-256，合并后再校验整包，解压到应用私有目录 `extData/data/qingjian/downloads/models/<id>/`；安装采用 backup + rename 原子切换。
- 下载源由 `QingjianDownloadSource` 映射：`auto` 为 GitHub 优先、Gitee 回退；`github`/`gitee` 只用对应源。
- 模型文件不随 APK 分发；由用户主动下载到应用私有目录。隐私输入框不读取、不上传前文；本地推理不联网。

## 隐私与降级

- 密码 / `Sensitive` 输入框：宿主不读取前文；青简侧丢弃组句与学习记录，且不请求云端。
- 取不到前文时：青简退回本会话历史（`context_memory_seconds` 默认 60 秒，可在设置页调整；0 = 一直保留）。
- 模型未下载 / 加载失败 / 内存不足：继续用词库与语言模型，不影响基本拼音输入。
- 网络只用于模型下载；没有账号、没有遥测。

## 已知限制 / 待真机验证

- 当前环境没有 Android 真机或模拟器，尚未做完整输入链路真机回归。
- 首次打开青简时在后台预加载词库与 43 MB 语言模型；真机上需测量首键延迟与内存增量。
- 青简模型名/logo 属于上游品牌，发布前需确认名称使用；代码许可见 `LICENSES.md`。
