# 上游同步审计与操作手册（UPSTREAM_SYNC）

> 对象：fork `Iksutuy/fcitx5-android-bibi-keyboard`（origin）
> - 官方最上游：`fcitx5-android/fcitx5-android`（本文简称 **official**）
> - BryceWG 语音 fork：`BryceWG/fcitx5-android-bibi-keyboard`（远程名 `upstream`）
>
> 最近一次全量同步：2026-12-20，合并 official master `43ce62a6`（PR #11，合并提交 `990b991f`）。

## 1. 当前状态（2026-12-20 全量同步后）

| 项目 | 值 |
|---|---|
| 最新发布 | `v0.4.0`（2026-12-21，包含本次 official 全量同步 + fork 语音/AIDL/P2 定制） |
| fork `origin/master` | `b6204c74`（PR #13 merge；包含 PR #11 同步 `990b991f` 与 PR #12 审计 `9559f654`） |
| official 已同步到 | `43ce62a6`（`Emulate metaState changes when sendCombinationKeyEvents`，2026-12-19） |
| BryceWG upstream 已包含 | `df8e0324`（`feat(clipboard): Enhance clipboard sync activation logic`） |
| 官方与 fork 的共同基线 | `048f581c`（`Bump 0.1.3`） |
| 本次合并带入 | official 18 个提交 + fcitx5/libime/chinese-addons/prebuilt 及插件子模块更新 |
| fork 相对 official 的差异 | 86 个文件，+9253 / -26（**59 个 fork 新增文件全部保留**） |
| 构建工具链 | 已同步为 official：AGP 9.5.3、Kotlin 2.4.21、KSP 2.3.13、Gradle wrapper 9.9.3 |
| 自动同步工作流 | `.github/workflows/upstream-sync.yml` 同时检查 official 与 BryceWG 两个上游 |

**结论：目前 fork 是 official + BryceWG 的超集；未来 official 或 BryceWG 有新提交时，按第 4 节流程合并即可。**

## 2. 合并后保留的 fork 定制（不要被上游覆盖）

### 2.1 语音 / AIDL 核心（Kotlin 为主）

- AIDL 协议与配置：`app/src/main/aidl/com/brycewg/asrkb/aidl/*`、`app/src/main/java/com/brycewg/asrkb/aidl/SpeechConfig.kt`
- 外部/系统语音客户端与门控：`app/src/main/java/org/fcitx/fcitx5/android/link/`（`AsrkbSpeechClient`、`SystemSpeechRecognizerClient`、`VoiceInputClient`、`VoiceInputRouting`、`SpeechPreemptGate`、`AidlVoiceStartGate`、`AsrkbClipboardSync*` 等）
- 键盘语音入口：`BaseKeyboard.kt` 的 `voiceInputTapToStop` / `GestureType.Up` / `VoiceInputClient` 手势；`KeyAction.kt`、`CommonKeyActionListener.kt`、`KeyboardWindow.kt`、`SpaceLongPressBehavior.kt`、`VoiceInputEngine.kt`、`WaveformView.kt`
- 服务与桥接：`FcitxInputMethodService.kt` 中的 `AsrkbClipboardSyncBridge`、`VoiceInputClient.onInputViewHidden()`；`app/src/main/AndroidManifest.xml` 的语音服务/权限；5 个 locale 的 `strings` 新增文案
- 既有 Java 波形控件与 AIDL 生成文件：`jaygoo/widget/wlv/*`、`com/brycewg/asrkb/aidl/*`（保留原样）
- 新增测试：`app/src/test/java/org/fcitx/fcitx5/android/link/*`（10 个测试文件，覆盖语音路由、AIDL gate、drain waiter、剪贴板桥等）

### 2.2 Fork 构建/发布基础设施

- `VERSION`、`CHANGELOG.md`、`docs/releases/*`、`docs/pr/*`、`docs/superpowers/*`
- `scripts/auto_release.py`、`scripts/test_auto_release.py`、`release-config.json`
- `.github/workflows/auto-release.yml`、`build-arm64.yml`、`ci.yml`、`upstream-sync.yml`、`.github/pull_request_template.md`
- `build-logic/settings.gradle.kts` 与根 `settings.gradle.kts`/`build.gradle.kts` 的仓库镜像、Ktlint 配置（本地/CI 使用不同镜像）
- `build-logic/convention/src/main/kotlin/ProjectExtensions.kt`：`buildVersionName` 优先读取 `VERSION`，无文件时回退 `git describe`（与官方行为不同，必须保留）
- `lib/fcitx5-chinese-addons/src/main/cpp/CMakeLists.txt`：Windows 下 Boost ABI include 的 fallback（保留）
- `README.md` / `README_ZH.md`：fork 痛点与 P2 说明

### 2.3 青简本地模型（知意 / 含章·通变）

- `third_party/qingjian/`：git subtree 固定的青简源码；保留 `qingjian-predict` 改用 rustls 的 2 行构建补丁，以及只读诊断补丁 `Engine::last_model_used()`/`Router::last_model_used()`（用于候选前 `✦模型` 模型介入标记），详见 `docs/qingjian/UPSTREAM.md`。
- `lib/qingjian/rust/`：新 Rust bridge crate（C ABI，进程内调用青简 Linux Router）；不引用 fcitx/Android UI。
- `app/.../qingjian/` 与 `ui/main/settings/qingjian/`：模型目录/下载服务/通知/设置存储；FGS 下载与全部可调输入设置，见 `docs/qingjian/ARCHITECTURE.md`。
- `lib/qingjian/src/main/cpp/`：从青简 Linux fcitx5 插件移植的 native addon；IPC 改为进程内 C ABI，数据路径改为 fcitx `StandardPaths`。
- `lib/qingjian/data/`、`tools/fetch-qingjian-data.sh`：按 SHA-256 固定的词库/语言模型；大文件不入库。
- 宿主最小改动：`SurroundingText` 能力与 JNI（`CapabilityFlag.kt`、`Fcitx.kt`、`FcitxAPI.kt`、`androidfrontend*`、`native-lib.cpp`、`FcitxInputMethodService.kt`）、`INTERNET` 权限、`qingjian` 模型设置页（`app/.../qingjian/`、`ui/main/settings/qingjian/`、`SettingsRoute.kt`、`MainFragment.kt`）。
- 模型配置 `model.json` 由宿主写入 `extData/data/qingjian/`；模型下载到 `downloads/models/<id>/`。切换模型会重启 fcitx。
- 不修改 `applicationId`、语音/AIDL、剪贴板桥、SyncClipboard 插件与 `packages`/`queries` 中既有项。

## 3. 冲突热点清单（未来同步时优先检查）

| 文件/区域 | Fork 侧内容 | 处理规则 |
|---|---|---|
| `app/.../input/FcitxInputMethodService.kt` | `AsrkbClipboardSyncBridge` 生命周期、`VoiceInputClient` 输入视图隐藏、`VoiceInputClient` 回调；`asrkbClipboardSyncBridge.windowShown()` | 保留 bridge/voice 调用；官方 `sendCombinationKeyEvents`、`styledColorOrDefault`、`lastKnownConfig` 复制等改动逐项合入；不要整文件取官方 |
| `app/.../input/keyboard/BaseKeyboard.kt` | `voiceInputTapToStop`、`VoiceInputClient.isHolding()`、`GestureType.Up` 语音手势 | 保留语音手势；官方触摸事件分发重构/取消手势关闭 popup 合入；每次合并后回归长按空格、松手、tap-to-stop |
| `build-logic/convention/.../ProjectExtensions.kt` | `buildVersionName` 读取 `VERSION` | 保留 VERSION 逻辑；官方构建元数据改动可合入，但不替换版本名来源 |
| `lib/fcitx5-chinese-addons/src/main/cpp/CMakeLists.txt` | Windows Boost include fallback | 保留 fallback，同时接受官方 CMake 变更 |
| `gradle/libs.versions.toml`、`gradle/wrapper/gradle-wrapper.properties` | 已与 official 同步（AGP 9.5.3 / Kotlin 2.4.21 / Gradle 9.9.3） | 默认跟随 official；若本地/CI 构建失败，单独评估工具链回退，不要与功能合并混在一起 |
| `app/src/main/AndroidManifest.xml`、`app/src/main/res/values*/strings.xml` | 语音服务/权限、语音浮层与提示文案 | 保留 fork 新增项；合并 official 新 service/permission/字符串 |
| `build-logic/settings.gradle.kts`、`settings.gradle.kts`、`build.gradle.kts` | 仓库镜像与构建配置 | 保留 fork 镜像/发布配置，合并 official 构建逻辑 |
| 子模块（`fcitx5`、`libime`、`fcitx5-chinese-addons`、`prebuilt`、插件） | 跟随 official 指针（2026-12-20 同步后与 official 一致） | 合并后执行 `git submodule update --init --recursive`；需 CI 原生构建验证；不要提交本地生成的 `.so`/APK |
| `README.md`、`README_ZH.md`、`CHANGELOG.md` | fork 痛点、P2/同步说明 | 中英文同步；保留 fork 段落与 upstream 内容 |

## 4. 标准同步流程

1. 拉取两个上游（可直接用仓库已配置的 `upstream` 与临时 `official`）：
   ```sh
   git fetch https://github.com/fcitx5-android/fcitx5-android.git master:refs/remotes/official/master
   git fetch upstream --prune
   ```
2. 从 `origin/master` 建同步分支：
   ```sh
   git switch -c sync/official-YYYYMMDD origin/master
   ```
3. 先合 official，再合 BryceWG（后者通常是语音功能来源）：
   ```sh
   git merge --no-ff official/master
   git merge --no-ff upstream/master
   git submodule update --init --recursive
   ```
   - 如果 `git merge-base --is-ancestor <ref> HEAD` 成立则跳过该 ref。
   - 冲突时按第 3 节规则逐 hunk 处理；**禁止整文件 `--ours/--theirs`**；`git checkout --conflict=diff3 <file>`、`git diff --cc`、`git log --merge -p` 可用于辅助。
4. 本地验证（Windows 示例）：
   ```sh
   gradlew.bat :app:compileDebugKotlin
   gradlew.bat :app:testDebugUnitTest --tests '*Asrkb*Test*' --tests '*Speech*Test*' \
     --tests '*VoiceInputRoutingTest*' --tests '*BibiRecognitionServiceResolverTest*' \
     --tests '*StringEscapeTest*' --tests '*AidlVoiceStartGateTest*'
   ```
   完整测试可能仍受既有 `ThemeSerializationTest.version2` 基线失败影响；以 PR CI 的 `test` 与各平台 `build_pull_request`（含原生构建）为准。
5. 提交、推送同步分支并开 PR；**不要直接 force-push `master`**。合并前确认 PR CI（`pr-title`、`test`、Ubuntu/Windows/macOS 构建、Nix/F-Droid 若启用）通过。
6. 合并后确认 Auto Release 行为：`chore(sync)`/`docs` 提交不会自动发版；如需发布新版本，再单独按发布流程处理 `VERSION`/CHANGELOG/Release Notes，并只使用 CI 构建的 APK。
7. 同步后做一次全量审计：
   ```sh
   git diff --stat official/master..HEAD          # fork 仍保留的差异
   git diff --name-status official/master..HEAD   # 应有全部 fork 新增文件
   git merge-base --is-ancestor official/master HEAD
   git merge-base --is-ancestor upstream/master HEAD
   git submodule status
   ```
   重点核对：59 个 fork 新增文件仍在、`VERSION` 逻辑仍在、`BaseKeyboard` 语音手势仍在、`Asrkb*`/`SystemSpeechRecognizer*`/`VoiceInput*` 仍在、子模块/构建工具链与 official 一致。

## 5. 自动同步工作流说明

`.github/workflows/upstream-sync.yml` 每周一（UTC 03:00）及手动触发时：

- 拉取 `official/master` 与 BryceWG `upstream/master`；
- 若 fork 已包含两者则直接退出；
- 否则新建 `chore/sync-upstream-YYYYMMDD` 分支，依次 merge 两个上游；
- 有冲突则中止并提示本地解决（不会强行提交）；
- 无冲突则推送分支、创建/复用同步 PR，等待 CI 与人工审核后合并。

## 6. 本次全量合并的审计结论（2026-12-20）

- 官方 18 个提交全部进入 fork：locale 回退、zip 导入兼容、组合键 metaState、主题颜色回退、popup 关闭、BaseKeyboard 分发重构、协程/配置复制修复、build metadata、子模块/依赖升级。
- 冲突仅 2 处并已解决：
  - `FcitxInputMethodService.kt`：保留 `asrkbClipboardSyncBridge.windowShown()`，采用 official `styledColorOrDefault`（`DefaultHighlightColor`）。
  - `gradle/libs.versions.toml`：采用 official 版本；wrapper 同步至 9.9.3。
- 自动合并并核对保留：`ProjectExtensions.kt` 的 VERSION 逻辑、`BaseKeyboard.kt` 的语音手势、`CMakeLists.txt` 的 Windows Boost fallback。
- 本地验证：`compileDebugKotlin` 成功（4m14s）；聚焦测试子集成功（30s）。
- PR #11 CI 全部通过：`pr-title`、`test`（4m40s）、build_pull_request（Ubuntu 12m59s / Windows 17m50s / macOS 15 18m24s / macOS 26 15m43s）、Nix（10m23s）、F-Droid 4 个 ABI（11–14m）。
- PR #11 已合并为 `990b991f`；Auto Release 检查后**未生成新 release**（最新仍为 v0.3.0，符合 `chore(sync)` 不发版的预期）。
- 未在本机做真机验证；未使用本地 release APK。
