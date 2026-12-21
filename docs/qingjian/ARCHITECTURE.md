# 青简下载、模型与输入设置架构

状态：设计稿（2026-12-21，基于用户确认的三组选择）

## 1. 范围与已确认决策

本方案在现有“青简模型”集成上增加：

1. **模型下载前台服务 + 通知**：离开设置页/切后台仍继续下载；进度通知带取消；完成/失败通知；Android 13+ 首次下载前请求 `POST_NOTIFICATIONS`，用户拒绝时仍继续下载。
2. **完整设置页**：把当前 addon 实际生效的全部可调项，以及常用青简输入行为，集中到 `设置 → Fcitx → 青简`。
3. **下载管理与恢复**：下载源选择（自动 / GitHub / Gitee）、已安装模型删除、恢复默认输入/下载设置、通知权限状态入口。
4. **发布**：review + PR CI 全部通过后合并 PR，由仓库 auto-release 工作流生成 `v0.5.0` GitHub Release（签名 arm64 APK、tag、CHANGELOG/release notes）。

范围外：不接入青简自绘键盘、九宫格/滑行/语音/翻译/剪贴板/统计/云联想；青简上游只保留 `docs/qingjian/UPSTREAM.md` 记录的 rustls 构建补丁与只读模型参与/状态补丁；不改变 `applicationId`、语音/AIDL、SyncClipboard 兼容性。

## 2. 设置范围

### 2.1 集成设置（已有/本次补齐）

| 设置 | 存储 | 生效位置 | 默认 |
|---|---|---|---|
| 输入方案 scheme | `model.json.scheme` | Rust `engine.set_shuangpin` + RouterConfig | `pinyin` |
| 当前模型 | `model.json.enabled/name/zhiyi_model/zhiyi_tier` | Rust `LocalModelConfig` | 关闭（`enabled=false`） |
| 上下文记忆秒数 | `model.json.context_memory_seconds` | Rust `engine.set_context_memory` | `60`（0 = 一直保留） |
| 下载源 | `settings.json.download_source` | Android 下载器 hosts | `auto`（GitHub 优先、Gitee 回退） |
| 通知权限 | 系统权限，不落应用配置 | 前台服务通知 | 未授权也允许下载 |

### 2.2 常用输入行为（本次新增）

| 设置 | 存储 | Rust 应用 | 默认 |
|---|---|---|---|
| 每页候选数 `page_size` | `settings.json` | `Config.general.page_size` → `RouterConfig.page_size` | `9`（范围 1–10） |
| 预编辑显示 `preedit` | `settings.json` | `Config.general.preedit` → `RouterConfig.preedit` | `both` |
| 候选布局 `layout` | `settings.json` | `Config.general.layout` → `RouterConfig.layout` | `vertical` |
| 英文候选 `english_candidates` | `settings.json` | `RouterConfig.english_candidates` | `true` |
| 中文优先 `chinese_first` | `settings.json` | `engine.set_chinese_first` | `false` |
| 拼写纠错 `spelling_correction` | `settings.json` | `engine.set_spelling_correction` | `true` |
| 零声母简写 `zero_initial_abbreviation` | `settings.json` | `engine.set_zero_initial_abbreviation` | `false` |
| 中文全角标点 `full_width_punctuation` | `settings.json` | `RouterConfig.full_width` | `true` |
| 英文全角标点 `english_full_width_punctuation` | `settings.json` | `RouterConfig.english_full_width` | `false` |

“全角标点”拆成中文/英文两个开关，和青简 `GeneralConfig` 的两个字段一一对应；不暴露 renderer、主题、字体、云联想等与 Android 宿主无关或当前不生效的项。

## 3. 配置与数据流

### 3.1 文件

- `extData/data/qingjian/model.json`（沿用，`QingjianModelStore` 独占写入）：模型选择、scheme、`context_memory_seconds`。
- `extData/data/qingjian/settings.json`（新增，`QingjianSettingsStore` 写入）：上述常用输入行为和下载源；C++ 只读取已知输入字段，忽略 `download_source`。
- 两个文件都采用临时文件 + rename 原子写；读取失败或无文件时回退默认值，不破坏旧 `model.json`。

### 3.2 数据流

```
Settings UI
  ├─ QingjianModelStore ──> model.json ──┐
  ├─ QingjianSettingsStore ─> settings.json ─┤
  └─ QingjianDownloadService ──> QingjianModelDownloader ──> models/<id>/
                                             │
C++ Connection::config()                     │
  ├─ reads model.json + settings.json        │
  └─ qingjian_bridge_new(config_json)        │
        └─ Rust Bridge::new_with_settings    │
             ├─ Config { general, model }    │
             ├─ engine.set_*                 │
             └─ Router::new(engine, RouterConfig::from(&config))
```

- 输入方案、模型、常用输入行为的修改：写文件后**去抖重启 fcitx**（约 500 ms 内多次修改只重启一次），保证 addon 重新读取配置；不要求用户手动点应用。
- 下载源修改：只影响下一次下载，不重启 fcitx。
- C++ `Connection::config()` 读取两个 JSON，构造 C ABI 配置：
  - `model` 对象（保持现有 `LocalModelConfig` 序列化字段）；
  - `scheme`；
  - `general` 对象（上表 9 个输入字段）。
- Rust `CreateConfig` 增加 `general`；`Bridge::new_with_settings(...)` 用 `Config::default()` 覆盖字段后创建 engine/Router，并设置 `context_memory_seconds`。现有 `Bridge::new`/`new_with_scheme` 保留为默认 general 的兼容包装，测试不回归。

### 3.3 设置写入/默认值

- `QingjianSettingsStore` 提供 `read()`、`write()`、`reset()`、`downloadSource()`，默认值集中在一处，与上表一致。
- `QingjianModelStore` 给 `QingjianSelection` 增加 `context_memory_seconds: Long = 60`；`writeSelection`/`writeScheme` 保留该字段。
- 旧 `model.json`（无 context 字段）读取时按 60 处理；旧 `settings.json`（无字段）按默认值补齐。
- 恢复默认设置：重置 `settings.json`、scheme 为 `pinyin`、上下文记忆为 60，**不删除已下载模型**，并重启 fcitx。

## 4. Android 下载服务与通知

### 4.1 组件

- `QingjianDownloadState`：进程内单例，`StateFlow<QingjianDownloadSnapshot>`（`modelId`、`downloaded`、`total`、`Status`、`error`）。
- `QingjianDownloadService : Service`：
  - `ACTION_DOWNLOAD`（带 model id）与 `ACTION_CANCEL`；
  - 在 `onStartCommand` 立即 `startForeground`；
  - 用 `CoroutineScope(SupervisorJob() + Dispatchers.IO)` 执行 `QingjianModelDownloader`；
  - 进度更新 `StateFlow` 并节流更新通知（距上次通知至少 500 ms，或下载完成时立即更新，避免高频 binder）；
  - 完成后写 `model.json`（沿用现有自动选中行为）、重启 fcitx、发完成通知；失败发失败通知；取消清理临时目录并移除通知；
  - 同一时刻只允许一个下载；服务销毁时取消任务并清理通知。
- `QingjianDownloadSource`（纯 Kotlin helper）：`auto` → GitHub 后 Gitee；`github`/`gitee` → 仅对应源；供服务、UI 和单元测试复用。
- 通知渠道 `qingjian_downloads`（`IMPORTANCE_LOW` 进度，完成后可更新），小图标使用现有 `ic_baseline_keyboard_24`；通知点击打开 `MainActivity` 的 `SettingsRoute.Qingjian`；取消 action 走 `ACTION_CANCEL`。
- 通知文案全部走 strings 资源；进度用 `NotificationCompat.Builder.setProgress`，不硬编码 UI 文本。

### 4.2 权限

- 已有：`POST_NOTIFICATIONS`（manifest + `MainActivity` 运行时请求；本次不重复声明）。
- 新增 manifest 权限：`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`。
- 新增 `<service android:name=".qingjian.QingjianDownloadService" android:exported="false" android:foregroundServiceType="dataSync" />`。
- 下载点击时：Android 13+ 且未授权则用 `ActivityResultContracts.RequestPermission` 请求；**无论授权或拒绝都启动下载**；用户拒绝时服务仍运行、通知不显示（符合选择）。
- 设置页“通知权限”行显示当前状态；点击未授权时请求权限，已授权时打开系统通知设置；Android < 13 显示“系统无需授权”。

### 4.3 UI 状态

- 模型行状态：未安装（显示大小，点击确认并下载）、已安装未选中（点击选择）、已选中（显示已选中）、下载中（显示进度/可取消）。
- 设置页收集 `QingjianDownloadState`；离开再返回仍能看到运行中/完成/失败状态；完成时刷新模型列表和选中状态。
- 下载确认对话框显示模型大小与“下载/取消”；当前没有移动网络专用开关，下载按系统网络策略进行。

## 5. 设置页信息架构

位置：`设置 → Fcitx → 青简`（替换原“青简模型”入口；路由 `SettingsRoute.Qingjian`，页面 `QingjianSettingsFragment`，旧 `QingjianModelsFragment` 删除）。

分类：

1. **输入方案**
   - 输入方案（全拼 / 9 套双拼；`ListPreference`）
2. **模型**
   - 关闭模型（`Preference`）
   - 通变 / 知意三档（`Preference`；安装状态、选中状态）
   - 上下文记忆秒数（`EditTextPreference`，数字校验 ≥ 0）
3. **常用输入行为**
   - 每页候选数（`ListPreference` 1–10）
   - 预编辑显示（`ListPreference`：行内+候选窗 / 仅行内 / 仅候选窗）
   - 候选布局（`ListPreference`：竖排 / 横排）
   - 英文候选、中文优先、拼写纠错、零声母简写（`SwitchPreferenceCompat`）
   - 中文全角标点、英文全角标点（`SwitchPreferenceCompat`）
4. **下载与通知**
   - 下载源（`ListPreference`：自动 / GitHub / Gitee）
   - 通知权限（状态 + 请求/系统设置入口）
   - 已安装模型占用/管理入口（显示总占用）
5. **模型管理**
   - 已安装模型列表：每项删除（确认；若为当前模型则先清除选择并重启 fcitx）
   - 恢复默认输入/下载设置（确认；不删除模型；重启 fcitx）

交互约定：

- 输入设置变更后 toast 提示“设置已保存，fcitx 将重启”；去抖后调用 `FcitxDaemon.restartFcitx()`。
- 模型选择沿用现有“写入 `model.json` 并重启”；模型下载走前台服务。
- 所有新字符串在 `values/strings.xml` 与 `values-zh-rCN/strings.xml` 对称添加；枚举值用代码常量/资源，不在布局/代码里散落魔法字符串。

## 6. 文件变更清单（预计）

- 新增：`app/.../qingjian/QingjianSettingsStore.kt`、`QingjianDownloadService.kt`、`QingjianDownloadState.kt`、`QingjianDownloadSource.kt`、`QingjianDownloadNotifications.kt`、`ui/main/settings/qingjian/QingjianSettingsFragment.kt`
- 修改：`QingjianModelsFragment.kt`（由新页面替换）、`QingjianModelStore.kt`、`QingjianModelDownloader.kt`（hosts helper 接入）、`SettingsRoute.kt`、`MainFragment.kt`、`AndroidManifest.xml`、strings 资源
- Rust：`lib/qingjian/rust/src/lib.rs`（`GeneralSettings`、`new_with_settings`、engine setters）、`tests/protocol.rs` 等测试
- C++：`lib/qingjian/src/main/cpp/ipc/connection.cpp`（读取 `settings.json`、传 `general`；`model.json` 透传 context memory）
- 文档：`docs/qingjian/README.md`、`docs/qingjian/ARCHITECTURE.md`、`docs/qingjian/README` 设置位置
- 测试：`QingjianSettingsStoreTest.kt`、`QingjianModelStoreTest.kt`（context 保留）、`QingjianDownloadSourceTest.kt`、`QingjianModelDownloaderTest.kt`、`QingjianModelStateTest.kt`（下载状态 attempt）、Rust bridge 配置/模型 smoke 测试

## 7. 测试与验收

- JVM：settings 默认/读写/兼容旧文件；下载源 hosts；模型/设置字段互相保留；取消/失败/成功状态（可测的纯逻辑）；现有 Qingjian/语音/AIDL/能力位回归。
- Rust：现有 protocol/ffi 测试；新增默认配置与 general 配置（page_size、preedit、layout、english_candidates 等）验证；`context_memory_seconds` 生效；模型/方案 smoke 保持 ignored。
- Build：本地 arm64 debug；CI PR 全平台 + arm64 release artifact 核验（含新 service manifest 权限/声明）。
- 真机/模拟器（如可用）：通知权限请求/拒绝、前台服务后台下载、取消、完成通知、点击通知回设置、设置重启 fcitx、模型切换、删除模型、旧配置兼容；无设备则记录为未验证。
- 文档/许可：README 来源声明、LICENSES、UPSTREAM_SYNC、设置页说明同步更新。

## 8. 发布流程

1. 实现、测试、review、PR CI 全部通过。
2. `gh pr merge 15 --merge`（按仓库现有 merge 约定）到 `master`；auto-release 工作流在 master push 上运行。
3. auto-release 计算版本：`v0.4.0` 后存在 `feat` → **`v0.5.0`**；构建签名 arm64 APK，提交 `VERSION`/`CHANGELOG`/release notes，推 `v0.5.0` tag，发布 GitHub Release。
4. 验证 `gh release view v0.5.0`、APK 资产、tag 与 master 状态；若失败，读取 auto-release 日志修复后重新触发，不手工伪造签名产物。

## 9. 风险与待验证

- 无真机/模拟器：前台服务、通知权限、后台下载、重启 fcitx 行为只能靠 CI/单元测试和代码审查；发布前需要真机验证。
- Android 13+ 通知权限被拒时 FGS 仍允许，但通知不可见；属于用户确认的行为。
- 大模型下载期间应用被系统杀死：FGS 降低概率，但不能完全保证；临时文件在下次下载开始时清理。
- `dataSync` 前台服务类型在 Android 14+ 的时长/电量限制需真机确认。
- 青简上游配置字段若变化，需同步 `GeneralSettings` 与 `Connection::config`；`docs/qingjian/UPSTREAM.md` 更新检查清单中补充。
