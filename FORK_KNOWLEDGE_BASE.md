# Fcitx5-BibiKeyboard fork — 开发交接与知识库

> 最后更新：2026-12-21（Asia/Shanghai）
> 适用仓库：`D:\Project\fcitx5-android-bibi-keyboard`（`Iksutuy/fcitx5-android-bibi-keyboard`）
> 配套仓库：`D:\Project\BiBi-Keyboard`（BiBi Keyboard fork，最新 `v4.7.1-sui.3`）
> 当前 `origin/master`：`b6204c74`（PR #13 merge）；最新 Release：`v0.4.0`
> 给在其他终端/新会话开发新功能的人：先读本文第 0、4、7 节；详细上游流程见 [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md)。

## 0. 一分钟上手

```powershell
cd D:\Project\fcitx5-android-bibi-keyboard
git fetch origin --prune --tags
git switch -c feat/<topic> origin/master
# 开发 / 加测试；不要直接 push master，不要 force-push master
git push -u origin feat/<topic>
gh pr create --repo Iksutuy/fcitx5-android-bibi-keyboard --base master --head feat/<topic> --fill
```

- 构建环境：`JAVA_HOME=D:\Tools\jdk-21`、`ANDROID_HOME=D:\Android\Sdk`；Gradle wrapper 9.9.3（已缓存）；本地 release APK **不用于发布**。
- 当前测试包（用户真机测试用）：`D:\Project\dist\Fcitx5-BibiKeyboard-0.4.0-test-arm64-v8a.apk`，SHA-256 `01924ED82DC450B25E42181C7135796A876213999BD5BA4DE686CFAAF23445BA`。
- 发布：PR 合并后，常规用 `gh workflow run auto-release.yml --repo Iksutuy/fcitx5-android-bibi-keyboard --ref master -f release_version=<X.Y.Z>`；详见第 8 节。

## 1. 这个 fork 解决什么

Fork 基于 `BryceWG/fcitx5-android-bibi-keyboard` 与官方 `fcitx5-android/fcitx5-android`，让 Fcitx 与 BiBi Keyboard 搭配时可用。三个核心痛点：

1. **后台麦克风被 Android/MIUI AppOps 静音**：BiDi 退后台 idle 后 `AudioRecord` 被 while-in-use `RECORD_AUDIO` 策略静音（`App op 27 missing`/`AudioRecordImpl mute`）。Fcitx 检测“已就绪但无有效音频”的 SpeechRecognizer 会话并回退 AIDL（按键仍按住则就地回退，否则下次按下回退）。0.2.2 已真机确认。
2. **SpeechRecognizer/AIDL 生命周期竞态**：0.3.0 P2 加固（250ms preempt drain、token/requestId waiter、fail-closed、5s AIDL pending bind 超时、生命周期清理、过期 partial/final/error 回调校验、active-engine holding/路由清理）。
3. **跟随官方上游**：0.4.0 全量同步官方 `fcitx5-android` master `43ce62a6`（18 个提交、fcitx5/libime/chinese-addons/prebuilt 子模块、AGP/Kotlin/Gradle 工具链），并保留全部 fork 定制。

## 2. 当前状态（2026-12-21）

| 项目 | 值 |
|---|---|
| Fork `origin/master` | `b6204c74`（Merge PR #13，包含 v0.4.0 release prep） |
| 最新 Release / tag | `v0.4.0`；APK 大小 `54,575,312`；`versionName=0.4.0`、`versionCode=112`、测试签名 `5680202e...` |
| v0.4.0 CI 构建 | Auto Release run `50695899085`（`workflow_dispatch` `release_version=0.4.0`）成功 |
| 上一版 | `v0.3.0`（APK 46,007,131，SHA `D02A2E7D...`）；`v0.2.2`（46,001,307，SHA `E83AECA2...`） |
| 官方 upstream | `official/master` `43ce62a6`（已合并，`official-only` 0） |
| BryceWG upstream | `upstream/master` `df8e0324`（已包含） |
| fork 相对 official | 96 个提交、88 个文件（+9460/-26）；其中 61 个 fork 新增文件 |
| 自动同步 | `.github/workflows/upstream-sync.yml` 每周同步 official + BryceWG 两个上游 |
| 配套 BiBi | `4.7.1-sui.3`（APK SHA `E0BB31D9...`，见 `D:\Project\dist\README.txt`） |

Release：https://github.com/Iksutuy/fcitx5-android-bibi-keyboard/releases/tag/v0.4.0

## 3. 代码地图（按需求找文件）

| 想改什么 | 入口文件 | 相关测试/文档 |
|---|---|---|
| 语音按键/手势/浮层 | `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt`、`KeyboardWindow.kt`、`KeyAction.kt`、`CommonKeyActionListener.kt`、`SpaceLongPressBehavior.kt`、`VoiceInputEngine.kt`、`input/voice/WaveformView.kt` | `VoiceInputRoutingTest`、`SpeechPreemptGateTest`、`SystemSpeechRecognizerClientPolicyTest`、`AidlVoiceStartGateTest` |
| 引擎选择/回退/holding | `link/VoiceInputClient.kt`、`link/VoiceInputRouting.kt`、`link/BibiRecognitionServiceResolver.kt` | `VoiceInputRoutingTest`、`BibiRecognitionServiceResolverTest` |
| SpeechRecognizer 客户端 | `link/SystemSpeechRecognizerClient.kt`、`link/SystemSpeechRecognizerSupport.kt`、`link/SpeechPreemptGate.kt`、`link/SpeechSessionGate.kt` | `SystemSpeechRecognizerClientPolicyTest`、`SystemSpeechRecognizerSupportTest`、`SpeechPreemptGateTest`、`SpeechSessionGateTest` |
| AIDL 语音客户端/回调 | `link/AsrkbSpeechClient.kt`、`link/AidlVoiceStartGate.kt`、`link/AsrkbExternalInputSession.kt`、`link/AsrkbRecordingAudioFocusController.kt`、`app/src/main/aidl/com/brycewg/asrkb/aidl/*`、`app/src/main/java/com/brycewg/asrkb/aidl/SpeechConfig.kt` | `AidlVoiceStartGateTest`、`AsrkbExternalInputSessionTest`、`AsrkbRecordingAudioFocusControllerTest` |
| 剪贴板同步桥 | `link/AsrkbClipboardSyncBridge.kt`、`link/AsrkbClipboardSyncState.kt`、`FcitxInputMethodService.kt`、`ui/main/settings/behavior/ClipboardSettingsFragment.kt` | `AsrkbClipboardSyncStateTest` |
| 输入法服务入口 | `app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt`、`AndroidManifest.xml` | `StringEscapeTest` 等 |
| 设置/偏好 | `data/prefs/AppPrefs.kt`、`ui/main/settings/behavior/*`、`res/values*/strings.xml` | `StringEscapeTest` |
| 构建/版本 | `VERSION`、`build-logic/convention/src/main/kotlin/ProjectExtensions.kt`、`build-logic/settings.gradle.kts`、`gradle/libs.versions.toml` | `docs/repository-management.md` |
| 发布/CI | `.github/workflows/auto-release.yml`、`ci.yml`、`upstream-sync.yml`、`build-arm64.yml`、`scripts/auto_release.py`、`scripts/test_auto_release.py`、`release-config.json` | `docs/releases/*`、`CHANGELOG.md` |
| 上游同步 | `UPSTREAM_SYNC.md`、`.github/workflows/upstream-sync.yml` | `docs/superpowers/*` |

测试文件目录：`app/src/test/java/org/fcitx/fcitx5/android/link/`（10 个纯逻辑测试）与 `app/src/test/java/org/fcitx/fcitx5/android/{StringEscapeTest,ThemeSerializationTest}.kt`。

## 4. 防回归红线（改代码前必读）

### 4.1 语音回退与错误策略
- SpeechRecognizer 抢占必须先安装 drain listener 再 cancel；等待旧终态最多 **250ms**；超时/取消必须 **fail-closed**（不得在旧会话上直接 `startListening`）。
- drain waiter 必须绑定原 token/requestId；旧终态不能释放新 waiter；旧 drain 未清时后续按压 fail-closed。
- 同目标复用 recognizer；同目标启动失败要保留 recognizer（避免 BiDi 二次 bind hang）。
- 只对 `ERROR_RECOGNIZER_BUSY` / `ERROR_SERVER_DISCONNECTED` / `ERROR_AUDIO` 触发 cancel；**不要**递归 cancel `ERROR_CLIENT`（迟到 `ERROR_CLIENT` 不能命中新 listener）。
- muted-audio fallback（SpeechRecognizer 无声 → AIDL）与独立 ready watchdog 不能破坏。
- AIDL pending bind 5s 超时；`cancelPendingBindIfAny()` 只取消未建立的 bind；`onBindingDied/onNullBinding/onServiceDisconnected` 及 editor/input-view/service 生命周期要清理。
- `CB_onPartial`、`CB_onFinal`、`CB_onError` 必须二次校验 callback SID、连接代次、编辑器代次、service/remote binder/ServiceConnection、InputConnection；过期回调不能改新输入框/误 unbind/误 toast。
- 保留 post-final correction observation（不再 holding/awaitingResult 时 input view hidden 不取消纠错观察）。
- `isHolding()` 按 active engine 判断；路由切换/`route == null`/input view hidden 要清理 pending primary AIDL bind。
- 任何修改：同时检查/补充 `SpeechPreemptGate`、`AidlVoiceStartGate` 及其测试；不要只改 Android 客户端。

### 4.2 构建/发布红线
- `ProjectExtensions.kt` 的 `buildVersionName` 必须优先读 `VERSION`（否则 release 版本名变成 git describe）。
- `VERSION`/`CHANGELOG.md`/`docs/releases/`、发布脚本、CI 工作流是 fork 定制资产；上游同步时保留。
- `lib/fcitx5-chinese-addons/.../CMakeLists.txt` 的 Windows Boost include fallback 保留。
- 不要用本地构建的 release APK 放 `dist`/Release；Fcitx 发布只使用 CI 资产（本地 native 重建曾不一致并崩溃）。
- 不要 force-push/rebase `master`；所有变更经 PR；上游只 forward-merge。
- 官方同步时保留 official 的 fix/feature；冲突规则见 [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md) 第 3 节。

### 4.3 与其他 fork 的关系
- Fcitx fork 的语音/AIDL 对端是 BiBi fork 的 `RecognitionService`/AIDL；改协议或行为前先看 `D:\Project\BiBi-Keyboard\FORK_KNOWLEDGE_BASE.md`。
- BiDi `4.7.1-sui.2` + Fcitx `0.2.2` 是**已真机确认**的主链路；0.3.0/0.4.0 的 P2/官方新特性尚待真机确认。

## 5. 功能与历史（PR 级别）

| 版本 | 内容 | PR / 提交 |
|---|---|---|
| 0.2.0 | SpeechRecognizer 语音引擎、BiDi RecognitionService 对接、版本/CI/发布基础 | PR #1、#2 |
| 0.2.1 | 复用 SpeechRecognizer 避免 BiDi rebind hang | PR #5 |
| 0.2.2 | SpeechRecognizer 无有效音频时回退 AIDL（真机确认） | PR #7；`f07f95ff` |
| 0.3.0 | P2 语音/AIDL 加固（drain/error/pending bind/回调/路由）+ 测试；docs 清理 | PR #8、#9；`50d040ed`..`fafe0ba8` |
| 0.4.0 | 全量同步官方 `43ce62a6`（18 commits + 子模块 + 工具链）；upstream 审计/自动同步；README 中文 | PR #11、#12、#13；`97ce73b3`、`990b991f`、`9559f654`、`b6204c74` |

细节：`CHANGELOG.md`、`docs/releases/v0.2.0.md`..`v0.4.0.md`、`docs/pr/`、`docs/superpowers/`。

## 6. 测试与验证

```powershell
cd D:\Project\fcitx5-android-bibi-keyboard
$env:JAVA_HOME='D:\Tools\jdk-21'; $env:ANDROID_HOME='D:\Android\Sdk'
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:testDebugUnitTest --tests '*Asrkb*Test*' --tests '*Speech*Test*' `
  --tests '*VoiceInputRoutingTest*' --tests '*BibiRecognitionServiceResolverTest*' `
  --tests '*StringEscapeTest*' --tests '*AidlVoiceStartGateTest*'
```

- 当前本地验证：`compileDebugKotlin` 成功；聚焦测试子集成功（P2 时 65 tests/0 fail；官方同步后再次通过）。
- PR #11 CI 全部通过：test、Ubuntu/Windows/macOS 构建、Nix、F-Droid 4 ABI。
- 历史已知基线：`ThemeSerializationTest.version2` 失败（上游/主题序列化旧问题）；全量测试不要据此误判新改动。
- **未验证**：真机语音时序/AIDL/官方新特性；不能仅凭 CI 声称设备通过。
- APK 校验（发布后必做）：
  ```powershell
  & 'D:\Android\Sdk\build-tools\36.1.0\aapt2.exe' dump badging <apk> | Select-String '^package:'
  & 'D:\Android\Sdk\build-tools\36.1.0\apksigner.bat' verify --print-certs <apk> | Select-String 'SHA-256 digest'
  Get-FileHash <apk> -Algorithm SHA256
  ```
  预期：`versionName=0.4.0`、`versionCode=112`、测试签名 `5680202e...`；24 个 arm64 native 库（0.4.0 相对 0.3.0 有 16 个库变化）。

## 7. 上游同步（务必在改上游共享文件前读）

- 官方：`https://github.com/fcitx5-android/fcitx5-android` master；BryceWG：`https://github.com/BryceWG/fcitx5-android-bibi-keyboard` master。
- 当前都已合并；`.github/workflows/upstream-sync.yml` 每周一 UTC 03:00 / 手动触发，同时检查并 merge 两者；冲突会中止。
- 详细：`UPSTREAM_SYNC.md`（审计、热点表、逐文件规则、标准流程、验证清单）；`docs/repository-management.md`。
- 同步后必须核对：official/upstream 均 ancestor；`git diff --stat official/master..HEAD` 中 fork 定制仍在；61 个 fork 新增文件仍在；`BaseKeyboard` 语音手势、`FcitxInputMethodService` bridge、`ProjectExtensions` VERSION 逻辑、CMake fallback；子模块/lib 版本与官方一致。
## 8. 构建与发布流程

1. 改动 PR 合并进 `master`；PR 必需检查：`pr-title`、`test`（全量构建矩阵也建议等待）。
2. 发布前：更新 `VERSION`、`CHANGELOG.md`、`docs/releases/vX.Y.Z.md`、README 的当前版本说明；提交 PR（`chore(release): prepare vX.Y.Z`），合并。
3. 触发发布（当无 `feat:`/`fix:` 常规提交不会自动 bump 时用 manual dispatch）：
   ```powershell
   gh workflow run auto-release.yml --repo Iksutuy/fcitx5-android-bibi-keyboard --ref master -f release_version=0.4.0
   ```
   Auto Release 会构建签名 arm64-v8a APK、打 `vX.Y.Z` tag、发布 Release；notes 使用 `docs/releases/vX.Y.Z.md`。
4. 下载并校验 CI 资产（不要用本地 APK）：
   - GitHub API `releases/tags/vX.Y.Z` 获取 asset id；用 `curl.exe -L -H "Authorization: Bearer $(gh auth token)" -H "Accept: application/octet-stream"` 到 `_research\...`。
   - `aapt2`/`apksigner`/SHA-256/native 库对照；复制到 `D:\Project\dist\Fcitx5-BibiKeyboard-X.Y.Z-test-arm64-v8a.apk`。
5. 更新 `D:\Project\dist\README.txt`（版本、hash、大小、Release 链接、风险）；必要时 `gh release edit` 补充 APK 校验。
6. 回退：保留旧 APK/Release；不要删除旧 tag；需要恢复时发布新的 patch 版本或指导安装旧 APK。

## 9. 已知问题 / 待办

- **设备未验证**：0.4.0 的 official 新特性与 P2 真机路径尚未确认；用户 2026-12-21 刚拿到测试包。
- **`Build ARM64-v8a APK` workflow 在 master 失败**（既有问题）：`.github/workflows/build-arm64.yml` 用 `android-actions/setup-android@v3`，内部 `sdkmanager tools` 已被移除；与 Auto Release 无关。可改为 `@v4`/JDK 21 并验证。相关失败 run：`50695738135`。
- `UPSTREAM_SYNC.md` 快照 commit 未更新到最新；下次同步/文档 PR 可刷新。
- 本地 `docs/releases/v0.4.0.md` 不含最终 APK SHA（校验信息在 Release body 与 dist README）。
- BiBi 仓库的 Python→Kotlin 重写仅做了研究，未改代码；见 BiBi 知识库。
- 官方同步带入 AGP 9.5.3 / Kotlin 2.4.21 / Gradle 9.9.3；本地若用旧缓存/旧 Android Studio 需确认兼容。

## 10. 多终端开发约定

- 新功能分支命名：`feat/<topic>`、`fix/<topic>`、`docs/<topic>`；基于 `origin/master`。
- 一次 PR 只做一件事；**上游同步 PR 与功能/发布 PR 分开**。
- 改语音状态机/回退/路由必须补/改对应纯逻辑测试；改上游共享文件前先看 `UPSTREAM_SYNC.md` 冲突规则。
- 不提交本地 APK、`app/build`、`.superpowers/`、临时日志；不 force-push master。
- 重要决策/验证结果更新本文件或 `UPSTREAM_SYNC.md`/`CHANGELOG.md`，方便下个终端/会话检索。
- 关联 BiBi fork 改动时同步检查 `BiBi-Keyboard\FORK_KNOWLEDGE_BASE.md` 与版本配对。

## 11. 文档索引

- [README_ZH.md](README_ZH.md) / [README.md](README.md) — 痛点、P2、0.4.0 同步、CI 注意
- [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md) — 上游审计与同步手册（最重要）
- [docs/repository-management.md](docs/repository-management.md) — 分支/发布/上游约定
- [CHANGELOG.md](CHANGELOG.md)、[docs/releases/](docs/releases/) — 版本历史
- [docs/superpowers/plans/](docs/superpowers/plans/)、[specs/](docs/superpowers/specs/) — P2/语音设计
- `D:\Project\dist\README.txt` — 测试包交付说明与 SHA
- `D:\Project\hindsight\` — 供 Hindsight 导入的记忆包（见 `hindsight/README.md`）
- BiBi：`D:\Project\BiBi-Keyboard\FORK_KNOWLEDGE_BASE.md`、`UPSTREAM_SYNC.md`
