# BibiKeyboard Fcitx5 接入 Android SpeechRecognizer 设计

日期：2026-12-19
仓库：`D:\Project\fcitx5-android-bibi-keyboard`（`BryceWG/fcitx5-android-bibi-keyboard`，tag `0.1.3-2`）
目标分支：`feat/system-speech-recognizer`（从 tag `0.1.3-2` 创建）

## 1. 意图与为什么

用户希望尝试用 BibiKeyboard 修改版的 Fcitx5 作为主程序，并为它接入 Android
系统的 `SpeechRecognizer` API，让语音输入不依赖外部「BiBi Keyboard / 言犀」App。

BibiKeyboard 已经带有一套完整的语音输入：长按空格启动会话，再通过 AIDL
连接 `com.brycewg.asrkb` / `com.brycewg.asrkb.pro` 的
`ExternalSpeechService`，由外部 App 录音/识别，并通过回调把 partial/final 文本
写入当前输入框。它还保留了 `org.fcitx.fcitx5.android` 包名，因此与现有的
SyncClipboard 插件兼容。

这次不改外部语音链路，只在它旁边增加一个可切换的「系统语音识别」引擎。

## 2. 目标

- 在 BibiKeyboard 主程序中新增「语音输入引擎」设置，可在以下两者间切换：
  - BiBi / 言犀（SpeechRecognizer 标准接口，优先 BiBi，默认值；不可用时回退系统默认识别服务）
  - BiBi / 言犀（外部 AIDL，保留原有富功能链路）
- 复用现有长按空格 / 点击停止的语音输入手势和语音覆盖层 UI。
- 系统引擎支持 partial result 预览（`setComposingText`）和 final result 上屏
  （`finishComposing` + `commitText`）。
- 复用现有 `MicPermissionActivity` 请求 `RECORD_AUDIO`。
- 在 Android 11+ 的 `<queries>` 中声明 `android.speech.RecognitionService`，
  保证 `SpeechRecognizer.isRecognitionAvailable()` 能正确发现服务。
- 构建一个 arm64-v8a 测试包，用与 SyncClipboard 插件相同的测试签名签名；
  保持包名 `org.fcitx.fcitx5.android`，让现有插件继续绑定。
- 为纯逻辑（RMS 幅度映射、错误码到文案映射）补 JVM 单元测试，并记录真机验证
  步骤。

## 3. 非目标

- 不替换、不删除现有 BiBi Keyboard / 言犀 AIDL 语音链路。
- 不接入外部 App 的供应商选择、标点、流式、纠错、剪贴板同步等专有能力。
- 不改变工具栏里「语音输入按钮」（`show_voice_input_button` /
  `preferred_voice_input`，切换到已安装语音输入法 subtype）的现有行为。
- 不实现语音语言选择、离线模型管理、自动重试或语音命令。
- 不实现 Phase 2 的 SyncClipboard 功能（前台服务、SignalR、本地图片/文件上行）。
- 不修改 `Fcitx5-SyncClipboard` 插件代码；只验证相同签名下的兼容性。

## 4. 现状（已核对）

- `AsrkbSpeechClient` 是单例对象，暴露：
  - `startHoldSession(service)` / `stopHoldSession()` / `isHolding()`
  - 生命周期钩子：`onServiceDestroyed(service)`、`onStartInput(info, restarting)`、
    `onFinishInput()`、`onEditorAction()`、`onEditorEvent(service)`
- 触发点：
  - `CommonKeyActionListener.kt`：空格长按行为为 `VoiceInput` 时，先展示
    `KeyboardWindow.showVoiceOverlay()` 并注册 `VoiceOverlayUiBridge` 回调，
    再调用 `AsrkbSpeechClient.startHoldSession(service)`。
  - `KeyAction.StopVoiceInputAction`：隐藏覆盖层、清空 UI 桥，再调用
    `AsrkbSpeechClient.stopHoldSession()`。
  - `BaseKeyboard.kt`：空格抬起、点击停止逻辑通过 `AsrkbSpeechClient.isHolding()`
    决定是否发送 `StopVoiceInputAction`。
- `FcitxInputMethodService` 在 `onStartInput` / `onFinishInput` / `onEditorAction` /
  `onEditorEvent` / `onServiceDestroyed` 中直接调用 `AsrkbSpeechClient` 的对应钩子。
- `AppPrefs.kt` 的 keyboard 分类使用 `enumList`/`switch` 生成设置项；设置页
  由 `ManagedPreference` 自动生成。
- 清单已声明 `RECORD_AUDIO`，已有 `MicPermissionActivity`。
- 清单的 `<queries>` 目前只声明了 plugin MANIFEST、InputMethod、asrkb 包；
  **没有** `android.speech.RecognitionService`。
- 当前代码仓库中没有任何 `android.speech.*` 引用：系统 SpeechRecognizer 尚未接入。
- 当前环境无 adb 设备；模拟器因缺少硬件虚拟化无法启动。

## 5. 方案与取舍

### 方案 A（选定）：新增独立客户端 + 统一路由 facade

新增 `SystemSpeechRecognizerClient` 实现系统语音，新增 `VoiceInputClient` 作为
唯一入口，按偏好把 `startHoldSession` 路由到外部客户端或系统客户端；生命周期
钩子同时转发给两者，`isHolding()` 返回两者逻辑或。

优点：外部客户端保持原样，风险隔离；设置切换简单；未来可再加第三个引擎。
代价：多两个小文件，所有调用点从 `AsrkbSpeechClient` 改为 `VoiceInputClient`
（约 8 处引用）。

### 方案 B：把 SpeechRecognizer 分支塞进 `AsrkbSpeechClient`

优点：调用点不变，只改一个文件。
缺点：735 行外部 AIDL 状态机再加分支，容易引入会话/回调竞态；外部和系统的
停止语义不同（`stopSession` vs `stopListening`），维护风险高。

### 方案 C：用系统识别完全替换外部语音

优点：代码更少，UI 更简单。
缺点：丢失 BiBi/言犀已有能力，也不能保留用户现有使用方式；明确不符合「保留
外部语音」的要求，已排除。

**决定：方案 A。**

## 6. 设计细节

### 6.1 偏好与设置 UI

新增枚举：

```kotlin
enum class VoiceInputEngine(override val stringRes: Int) : ManagedPreferenceEnum {
    SystemSpeechRecognizer(R.string.voice_input_engine_system),
    ExternalAsrkb(R.string.voice_input_engine_external)
}
```

放在 `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/VoiceInputEngine.kt`。

`AppPrefs.kt` 的 keyboard 分类新增（放在 `spaceKeyLongPressBehavior` 之后、
`voiceInputTapToStop` / `asrkbDuckMediaOnRecord` 之前，供后续可见性条件引用）：

```kotlin
val voiceInputEngine = enumList(
    R.string.voice_input_engine,
    "voice_input_engine",
    VoiceInputEngine.SystemSpeechRecognizer
) { spaceKeyLongPressBehavior.getValue() == SpaceLongPressBehavior.VoiceInput }
```

- key：`voice_input_engine`
- 默认值：`SystemSpeechRecognizer`（空格键 → SpeechRecognizer；BiBi 的
  `AsrRecognitionService` 存在时显式指定它，否则回退系统默认识别服务）
- 仅当空格长按行为为 `VoiceInput` 时显示
- 现有 `asrkbDuckMediaOnRecord` 的 UI 显示条件增加
  `voiceInputEngine.getValue() == VoiceInputEngine.ExternalAsrkb`；
  `voiceInputTapToStop` 仍只依赖 `spaceKeyLongPressBehavior`；系统
  SpeechRecognizer 自己管理音频焦点，不使用该选项。
- 不新增语言设置：系统引擎使用 `Locale.getDefault()` 的 language tag。

字符串（`values/strings.xml` 英文，`values-zh-rCN`、`values-zh-rTW` 同步）：

- 现有 `space_behavior_voice_input` 文案从「Voice input (AIDL)」改为
  「Voice input」/「语音输入」/「語音輸入」（`values-ja` 同步去掉「（AIDL）」），
  因为该长按行为现在会按引擎设置路由，不再固定是 AIDL。
- `voice_input_engine`: "Voice input engine" / "语音输入引擎" / "語音輸入引擎"
- `voice_input_engine_external`: "BiBi Keyboard / Yanxi (external AIDL)" /
  "BiBi Keyboard / 言犀（外部 AIDL）" / "BiBi Keyboard / 言犀（外部 AIDL）"
- `voice_input_engine_system`: "BiBi / Yanxi via SpeechRecognizer (prefer BiBi)" /
  "BiBi / 言犀（SpeechRecognizer 标准接口，优先 BiBi）" /
  "BiBi / 言犀（SpeechRecognizer 標準介面，優先 BiBi）"
- `speech_engine_unavailable`: "No system speech recognition service is available"
  / "当前设备没有可用的系统语音识别服务" / "目前裝置沒有可用的系統語音辨識服務"
- `speech_engine_start_failed`: "Failed to start system speech recognition" /
  "系统语音识别启动失败" / "系統語音辨識啟動失敗"
- `speech_need_mic_permission`: "Microphone permission is required for voice input"
  / "语音输入需要麦克风权限" / "語音輸入需要麥克風權限"
- `speech_error_network`: "Speech recognition network error" / "语音识别网络错误" /
  "語音辨識網路錯誤"
- `speech_error_no_match`: "Didn't catch that; please try again" / "没有听清，请重试" /
  "沒有聽清楚，請重試"
- `speech_error_busy`: "Speech recognition service is busy; try again later" /
  "语音识别服务忙碌中，请稍后再试" / "語音辨識服務忙碌中，請稍後再試"
- `speech_error_permission`: "Microphone permission is required" / "需要麦克风权限" /
  "需要麥克風權限"
- `speech_error_audio`: "Speech recognition audio error" / "语音识别音频错误" /
  "語音辨識音訊錯誤"
- `speech_error_generic`: "Speech recognition failed (error %1$d)" /
  "语音识别失败（错误码 %1$d）" / "語音辨識失敗（錯誤碼 %1$d）"

### 6.2 统一路由：`VoiceInputClient`

新文件 `app/src/main/java/org/fcitx/fcitx5/android/link/VoiceInputClient.kt`：

```kotlin
object VoiceInputClient {
    fun startHoldSession(service: FcitxInputMethodService) {
        when (AppPrefs.getInstance().keyboard.voiceInputEngine.getValue()) {
            VoiceInputEngine.ExternalAsrkb -> AsrkbSpeechClient.startHoldSession(service)
            VoiceInputEngine.SystemSpeechRecognizer -> SystemSpeechRecognizerClient.startHoldSession(service)
        }
    }

    fun stopHoldSession() {
        SystemSpeechRecognizerClient.stopHoldSession()
        AsrkbSpeechClient.stopHoldSession()
    }

    fun isHolding(): Boolean =
        AsrkbSpeechClient.isHolding() || SystemSpeechRecognizerClient.isHolding()

    internal fun onServiceDestroyed(service: FcitxInputMethodService) {
        AsrkbSpeechClient.onServiceDestroyed(service)
        SystemSpeechRecognizerClient.onServiceDestroyed(service)
    }

    internal fun onStartInput(info: EditorInfo, restarting: Boolean) { ... }
    internal fun onFinishInput() { ... }
    internal fun onEditorAction() { ... }
    internal fun onReturnKey() { ... }
    internal fun onEditorEvent(service: FcitxInputMethodService) { ... }
    internal fun onInputViewHidden() { ... }
}
```

所有调用点改为 `VoiceInputClient`：

- `CommonKeyActionListener.kt`：`startHoldSession` / `stopHoldSession`
- `BaseKeyboard.kt`：`isHolding()`
- `FcitxInputMethodService.kt`：五个现有钩子，并在 `onWindowHidden()` 与
  `onFinishInputView()` 中调用 `VoiceInputClient.onInputViewHidden()`（放在现有
  `finishComposingText()` 之前）。`onInputViewHidden` 只转发给系统客户端，
  不改变外部客户端现有行为。
- `FcitxInputMethodService.performEditorAction()` 中，Enter 作为 key event 发送的
  两个分支（`TYPE_NULL` / `IME_FLAG_NO_ENTER_ACTION` 和
  `IME_ACTION_UNSPECIFIED` / `IME_ACTION_NONE`）调用 `VoiceInputClient.onReturnKey()`；
  该方法只取消系统会话，外部 AIDL 行为保持不变。`performEditorAction` 分支继续
  调用 `onEditorAction()`。

`stopHoldSession()` 同时调用两个客户端，保证切换引擎后不会残留会话；两个客户端
都应在非活动时快速返回。`isHolding()` 用逻辑或，保证手势判断不依赖引擎。

### 6.3 系统语音客户端状态机

新文件 `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerClient.kt`。

状态字段：

- `recognizer: SpeechRecognizer?`
- `serviceRef: FcitxInputMethodService?`
- `holding: Boolean`（`@Volatile`，对外 `isHolding()`）
- `editorGeneration = AsrkbEditorGenerationTracker()`（复用外部客户端的
  「同一输入框 restartInput 不打断」规则）
- `sessionToken: Long`（每次启动 +1；每次结束/取消再 +1；回调携带并校验 token，
  保证迟到的 `onResults` 不会在回车、切框、超时或手动取消后上屏）
- `sessionEditorGeneration: Long`
- `partialConnection: InputConnection?` / `partialShown: Boolean`（记录 partial
  写到了哪个连接，便于清理）
- `stopTimeout: Runnable?`（停止后 8 秒兜底清理）

`startHoldSession(service)`：

1. 若 `holding == true`（正在录音）：直接返回，重复长按不重启会话。
2. 若 `recognizer != null`（已停止但还在等 final，或上一个会话残留）：
   `endSession(clearPartial = true, cancel = true, notifyDone = false)`，丢弃旧会话
   的 pending final，再开始新会话（与外部客户端「stale session 先 unbind 再重开」
   一致）；`notifyDone = false` 保留本次长按刚显示的覆盖层，避免它被旧会话清理
   提前隐藏。
3. `sessionToken++`；`sessionEditorGeneration = editorGeneration.currentGeneration`；
   `holding = true`；清空 `partialConnection` / `partialShown`。
4. 检查 `RECORD_AUDIO`：未授权则启动 `MicPermissionActivity`，Toast
   `speech_need_mic_permission`，隐藏覆盖层，复位并返回。
5. 解析识别服务目标：`BibiRecognitionServiceResolver.find(service)` 通过
   `queryIntentServices(android.speech.RecognitionService)` 选择 BiBi
   `AsrRecognitionService`（Pro 优先，其次开源包）。若找到，记录目标组件；
   若没找到且 `SpeechRecognizer.isRecognitionAvailable(service)` 为 false，
   Toast `speech_engine_unavailable`，隐藏覆盖层，复位并返回。
6. 调用一次 `service.finishComposing()`，提交当前 Fcitx 预编辑文本。长按空格
   不会自动提交 Fcitx preedit；若不先清掉 Fcitx 内部 composing，后续 `handleCursorUpdate`
   可能把直接写入 `InputConnection` 的 partial 当成 preedit 提交，或 `finishComposing`
   重复提交 partial。紧接着 `service.postFcitxJob { reset() }` 让 Fcitx 引擎也丢弃
   自己的预编辑状态（`finishComposing()` 只清本地字段和 App 预编辑，不重置引擎；
   否则无 partial/错误/超时后，下一次按键会带出旧 preedit 前缀造成重复）。reset 产生
   的空 `ClientPreeditEvent` 在本地 `composingText` 已为空时是 no-op，不会清掉之后
   写入的系统 partial。
7. 在主线程创建识别器：有 BiBi 目标时使用
   `SpeechRecognizer.createSpeechRecognizer(service, bibiTarget)`，否则使用
   `SpeechRecognizer.createSpeechRecognizer(service)`（系统默认）；设置
   `RecognitionListener`（捕获本次 `sessionToken`），调用 `startListening(intent)`。
8. 构造 `RecognizerIntent`：
   - `ACTION_RECOGNIZE_SPEECH`
   - `EXTRA_LANGUAGE_MODEL = LANGUAGE_MODEL_FREE_FORM`
   - `EXTRA_LANGUAGE = Locale.getDefault().toLanguageTag()`
   - `EXTRA_PARTIAL_RESULTS = true`
   - `EXTRA_MAX_RESULTS = 1`
   - 不设置 `EXTRA_PREFER_OFFLINE`（让系统决定在线/离线）

`RecognitionListener` 行为：

- 所有回调先校验 `token == sessionToken`；不一致直接忽略（迟到回调）。
- `onReadyForSpeech` / `onBeginningOfSpeech`：调用
  `VoiceOverlayUiBridge.onRecordingStarted?.invoke()`（只触发一次）。
- `onRmsChanged(rmsdB)`：调用
  `VoiceOverlayUiBridge.onAmplitude?.invoke(amplitudeFromRms(rmsdB))`。
- `onPartialResults(bundle)`：取 `RESULTS_RECOGNITION` 第一项，非空时在主线程
  `service.currentInputConnection?.setComposingText(text, 1)`，记录
  `partialConnection`、`partialShown = true`；若 token 或 editor generation
  已变化则丢弃。
- `onResults(bundle)`：取第一项。
  - 若 token 已失效：忽略。
  - 若文本为空：Toast `speech_error_no_match`，`endSession(clearPartial = true,
    cancel = false)`。
  - 若 editor generation 已变化：`endSession(clearPartial = true, cancel = true)`，
    不上屏。
  - 否则主线程：**不要**调用 `service.finishComposing()`（它会提交 Fcitx composing，
    导致 partial 先被提交、final 再追加而重复）；直接 `service.commitText(text)`，
    `commitText` 会替换 InputConnection 中的 composing 文本。成功后
    `partialShown = false`，`endSession(clearPartial = false, cancel = false)`。
    提交异常则清 partial、Toast generic、结束。
- `onError(error)`：若 token 有效，先 `endSession(clearPartial = true,
  cancel = false)`，再按错误码 Toast 对应文案。
- `onEndOfSpeech` / `onBufferReceived` / `onEvent`：忽略；不提前隐藏覆盖层。

**partial 清理规则（关键）**：

- `endSession(clearPartial = true)` 必须显式清理 partial：优先用
  `partialConnection`（partial 实际写入的连接），否则用本次 start 时捕获的连接；
  主线程执行 `setComposingText("", 1)`，再 `finishComposingText()`。不清 Fcitx
  自己的 composing 状态（不调用 `service.finishComposing()`），避免误动 Fcitx
  原本的预编辑内容。
- 不能只依赖 `service.finishComposing()`：系统 partial 直接写入
  `InputConnection`，Fcitx 内部 `composing` 状态为空时该方法会 early-return
  （`FcitxInputMethodService.kt:996-1002`），不会清掉屏幕上的 partial。
- 清理使用捕获的 `partialConnection`，避免切到新输入框后误清空新框内容。

`stopHoldSession()`：

- 若 `!holding` 直接返回。
- `holding = false`；在主线程调用 `recognizer?.stopListening()`，由系统返回 final
  result 或 error。
- 启动 8 秒兜底：如果同一 token 仍无 final/error，则
  `endSession(clearPartial = true, cancel = true)`；兜底保护的是识别状态与
  partial 文本，不是覆盖层（覆盖层已在 `StopVoiceInputAction` 中立即隐藏，见下）。
- **覆盖层行为（保留现有交互）**：`StopVoiceInputAction` 在调用 stop 之前已经
  `hideVoiceOverlay()` 并 `VoiceOverlayUiBridge.clear()`；因此系统引擎与外部引擎
  一样，停止后覆盖层立即消失，final 文本随后到达并上屏。`endSession` 里的
  `onDone` 是幂等的兜底，不负责保持覆盖层到 final。

`endSession(clearPartial: Boolean, cancel: Boolean, notifyDone: Boolean = true)`：

- 先捕获 `oldService` / `oldRecognizer` / `oldPartial`，再 `gate.end()` 让所有迟到
  回调失效；`holding = false`；取消 8 秒兜底；同步清空 `partialConnection`、
  `partialShown`、`recognizer`、`serviceRef`。
- 若 `clearPartial` 且 `partialShown`：按上面的 partial 清理规则清理。
- 主线程清理 `oldPartial`；若 `cancel` 对 `oldRecognizer` 调用 `cancel()`，随后
  `destroy()`；不会读取/销毁之后新会话的 recognizer。
- 仅当 `notifyDone && gate.activeToken == 0L` 时调用
  `VoiceOverlayUiBridge.onDone?.invoke()`，避免旧清理隐藏新会话的覆盖层。
  仅 `startHoldSession` 清理旧会话时传 `notifyDone = false`。

生命周期：

- `onStartInput(info, restarting)`：用 `AsrkbEditorGenerationTracker` 的规则
  （同一输入框 `restarting=true` 不递增）；仅当 generation 变化时
  `endSession(clearPartial = true, cancel = true)`，防止把结果/partial 写进新框。
- `onFinishInput()`：`editorGeneration.onFinishInput()`；若在会话则
  `endSession(clearPartial = true, cancel = true)`。
- `onEditorAction()`：若在会话则先 `endSession(clearPartial = true,
  cancel = true)`，让 token 失效并在回车发送前清掉 partial；迟到的 final 不会
  在发送后追加。
- 回车作为 key event 发送的分支：`onReturnKey()` 只取消系统会话（token 失效 +
  partial 清理），不调用外部 `AsrkbSpeechClient.onEditorAction()`，保持外部路径原行为。
- `onEditorEvent(service)`：无操作（系统引擎无纠错观察）。
- `onInputViewHidden()`：若在会话则 `endSession(clearPartial = true,
  cancel = true)`；在 `onWindowHidden()` 和 `onFinishInputView()` 中都调用，
  防止隐藏键盘后麦克风继续录音、`finishComposingText()` 把 partial 提交后再
  追加 final 造成重复文本。
- `onServiceDestroyed(service)`：若 `serviceRef === service`，
  `endSession(clearPartial = true, cancel = true)`（连接若仍有效则尽量清 partial）。

线程约定：

- 统一用 `runOnMain(service, block)`：当前已在主线程则直接执行，否则投递到
  `ContextCompat.getMainExecutor(service)`，避免回调顺序被无谓打乱。
- `SpeechRecognizer.createSpeechRecognizer`、`startListening`、`stopListening`、
  `destroy` 全部通过 `ContextCompat.getMainExecutor(service)` 执行。
- 回调里访问 `service.currentInputConnection` / `commitText` 也切主线程。
- `holding` 与 `editorGeneration` 在回调线程/主线程间使用 `@Volatile` 或
  `@Synchronized`；状态变化以主线程为主。

### 6.4 纯逻辑辅助与单测

新文件 `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupport.kt`：

```kotlin
internal object SystemSpeechRecognizerSupport {
    fun amplitudeFromRms(rmsDb: Float): Float {
        // SpeechRecognizer rmsdB 常见范围约 -2..10，映射到覆盖层期望的 0..1
        return ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    }

    @StringRes
    fun errorMessageRes(error: Int): Int = when (error) {
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> R.string.speech_error_network
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.speech_error_no_match
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> R.string.speech_error_busy
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.speech_error_permission
        SpeechRecognizer.ERROR_AUDIO -> R.string.speech_error_audio
        else -> R.string.speech_error_generic
    }
}
```

`SystemSpeechRecognizerSupportTest.kt`（JVM JUnit）：

- RMS 映射：-100dB→0，-2dB→0，4dB→0.5，10dB→1，100dB→1。
- 错误码映射：network/timeout/server/server_disconnected → network；
  no_match/speech_timeout → no_match；busy/too_many_requests → busy；
  insufficient_permissions → permission；audio → audio；未知码 → generic。
- 断言 `res != 0`（`@StringRes` 存在）。

### 6.5 清单与权限

在 `app/src/main/AndroidManifest.xml` 的 `<queries>` 中增加：

```xml
<intent>
    <action android:name="android.speech.RecognitionService" />
</intent>
```

其余权限不变：`RECORD_AUDIO` 已存在；复用 `MicPermissionActivity`。不新增危险
权限。

## 7. 文件变更清单

新增：

- `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/VoiceInputEngine.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/link/VoiceInputClient.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerClient.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupport.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/link/SpeechSessionGate.kt`
- `app/src/test/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupportTest.kt`
- `app/src/test/java/org/fcitx/fcitx5/android/link/SpeechSessionGateTest.kt`

修改：

- `app/src/main/java/org/fcitx/fcitx5/android/data/prefs/AppPrefs.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/CommonKeyActionListener.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values-zh-rCN/strings.xml`
- `app/src/main/res/values-zh-rTW/strings.xml`
- `app/src/main/AndroidManifest.xml`
- `docs/superpowers/verification/2026-12-19-bibi-keyboard-speech-recognizer-verification.md`（新建）
- `README` 或新增 `docs/` 说明（记录 BibiKeyboard 修改版与测试包信息）

## 8. 构建与签名

- 从 tag `0.1.3-2` 建分支 `feat/system-speech-recognizer`。
- 初始化 19 个 git submodule；使用已安装的 NDK/CMake 或安装 build-logic
  默认版本（`compileSdk 36`、build-tools 36.1.0、NDK 28.0.13004108、CMake 3.31.6）。
  可用环境变量覆盖：`NDK_VERSION`、`CMAKE_VERSION`、`BUILD_TOOLS_VERSION`、
  `BUILD_ABI`。
- 先用最小变更构建 arm64-v8a：`BUILD_ABI=arm64-v8a`，避免一次编全部 4 个 ABI。
- 签名使用现有测试 keystore：
  - `SIGN_KEY_FILE=D:\Project\signing\syncclipboard-test.jks`
  - `SIGN_KEY_PWD=syncclipboard-test`
  - `SIGN_KEY_ALIAS=syncclipboard-test`
  - 或构建后用 `zipalign` + `apksigner` 重签。
- 输出到 `D:\Project\dist\Fcitx5-BibiKeyboard-0.1.3-2-test-arm64-v8a.apk`，
  并更新 `dist\README.txt` 的说明与校验和。
- 现有 SyncClipboard 插件无需重建；确认与主程序同证书即可共存。
- 不推送分支、不提交 keystore。

## 9. 测试与验证

自动化：

1. `.\gradlew.bat testDebugUnitTest --no-daemon --console=plain`：现有测试 +
   新增 Support 测试通过。
2. `.\gradlew.bat assembleDebug --no-daemon --console=plain`：编译通过。
3. `.\gradlew.bat assembleRelease --no-daemon --console=plain`：生成测试签名包。
4. `apksigner verify --print-certs`：证书 SHA-256 为
   `5680202e2ba174362f49f12be0fa9e1babf31677e653f7a92b90348eea07d007`。
5. `aapt2 dump badging` / `apkanalyzer manifest print`：确认
   `package: name='org.fcitx.fcitx5.android'`，且存在 `RECORD_AUDIO` 与
   `android.speech.RecognitionService` query。
6. 对比插件与主程序的 `applicationId`、IPC/PLUGIN 权限名、签名一致；在代码层面
   确认 `BuildConfig.MAIN_APPLICATION_ID` 可绑定。

无设备时的限制：

- 无 adb 设备、模拟器无硬件虚拟化；无法验证系统 SpeechRecognizer 服务是否可用、
  中文识别效果、真实 bind 生命周期、与插件联调。
- 不声称真机已通过。

真机手动清单：

- [ ] 卸载旧 Fcitx5/插件，安装 BibiKeyboard 测试包 + SyncClipboard 插件。
- [ ] 设置空格长按为「语音输入」，引擎选「系统语音识别」。
- [ ] 首次触发弹麦克风权限；授权后再触发可录音。
- [ ] 说话时覆盖层出现波形；partial 文本进入输入框 composing；停止后 final 文本上屏。
- [ ] 点击/长按停止、切换输入框、回车发送、隐藏键盘、服务销毁时不会把结果写进错误输入框，覆盖层能消失。
- [ ] 识别失败/超时/无匹配后，已显示的 partial 文本被清除，不会残留在输入框。
- [ ] 回车发送或隐藏键盘后，即使有迟到的 final 回调，也不会再上屏。
- [ ] 同一输入框内 `restartInput`（例如应用刷新文本）不会打断正在进行的语音会话。
- [ ] 设备无识别服务时提示不可用；无网络/无匹配时提示对应错误。
- [ ] 切回「BiBi Keyboard / 言犀（外部 AIDL）」仍走原链路（如装有对应 App）。
- [ ] 中文/emoji 文本通过 SyncClipboard 插件同步正常。

## 10. 风险与限制

- **SpeechRecognizer 服务可用性**：BiBi `AsrRecognitionService` 存在时显式
  指定它；没有时使用系统默认识别服务。两者都没有时在启动前回退外部 AIDL；
  识别中途的错误（网络/无匹配等）不自动切换，避免要求用户重复说话。
- **识别质量/延迟**：由系统服务决定，可能弱于 BiBi/言犀的专用供应商；不保证
  标点、流式、修正能力。
- **网络/离线**：默认不强制离线；无网络可能报 network 错误。
- **线程与生命周期**：SpeechRecognizer 要求主线程创建/销毁；用主线程执行器
  统一调度，并通过 generation 防止换输入框后误上屏。
- **构建成本**：Fcitx5 原生库首次构建耗时较长；需要下载/安装 SDK 组件。
- **插件兼容**：只做静态检查（包名/权限/签名）与代码路径确认；真正 binder 联调
  需真机。BibiKeyboard 保留 `org.fcitx.fcitx5.android`，预期兼容。
- **debug 变体**：debug 构建会加 `.debug` applicationId（见
  `AndroidAppConventionPlugin.kt`），不能与插件联调；交付物必须是 release 变体。
- **外部剪贴板同步**：BibiKeyboard 自带的 `AsrkbClipboardSyncBridge` 与本插件
  互不影响；若用户同时启用外部 BiBi Keyboard 剪贴板同步，可能有两套同步，需
  用户自行关闭其一（文档说明）。

## 11. 已做的默认决定（供审阅）

- 默认引擎改为 `SystemSpeechRecognizer`：空格键 → SpeechRecognizer；BiBi
  `AsrRecognitionService` 存在时由它完成识别（即 recon 委托 BiBi），否则
  系统默认识别服务。`ExternalAsrkb` 仍保留为可选的 AIDL 富功能链路。
- 系统引擎只接长按空格的语音路径；不改工具栏的语音输入法切换按钮。
- 语言使用系统默认 locale，不新增语言选择器。
- 启动前不可用时只做一次跨引擎委托（选中引擎不可用 → 另一个可用引擎）；
  两个都不可用则 Toast 无可用引擎。识别开始后的错误只 Toast + 清理 partial，
  不自动重试/不自动切换。
- 停止后覆盖层立即消失（保留现有 `StopVoiceInputAction` 行为）；8 秒无 final
  则兜底清理识别器和 partial。
- 每次启动/结束都递增 session token；回车、切框、隐藏键盘、超时和错误都会让
  迟到回调失效。
- 同一输入框的 `restartInput` 不打断会话；只有输入框 identity/generation 变化才取消。
- 正在录音时重复长按不重启；已停止但 final 未到时再次长按，丢弃旧 final 并开始新会话。
- 清理旧会话时不触发 `onDone`，避免快速重按时隐藏新会话的覆盖层。

## 12. 追加优化：空格键 → SpeechRecognizer → BiBi RecognitionService

### 12.1 调查结论

- 外部 `BiBi-Keyboard` App（`com.brycewg.asrkb` / `.pro`）自 v3.9.1 起实现了
  标准 Android `RecognitionService`：
  `com.brycewg.asrkb.api.AsrRecognitionService`，在 App manifest 中导出并带
  `android.speech.RecognitionService` intent-filter。其源码在
  `BryceWG/BiBi-Keyboard` 的 `app/src/main/java/com/brycewg/asrkb/api/AsrRecognitionService.kt`。
- 因此 `SpeechRecognizer.createSpeechRecognizer(context, ComponentName)` 可以
  **显式指定 BiBi 的识别服务**，不需要 BiBi 是系统默认识别服务；也不需要
  AIDL 的「允许外部输入法联动」开关。Android 11+ 所需的
  `android.speech.RecognitionService` `<queries>` 已在清单中。
- BibiKeyboard Fcitx fork 本身没有“对外暴露 SpeechRecognizer API”；它只是
  **消费**外部 BiBi 的识别服务（之前消费 AIDL，这次增加消费标准
  RecognitionService）。`IExternalSpeechService` 仍是可选 AIDL 富功能链路。
- 系统 `SpeechRecognizer` 不能把识别委托给任意自定义 AIDL 服务；可行方式是
  BiBi 自己实现 `RecognitionService` 并由 IME 显式指定组件，这已经具备。

### 12.2 实现

- 新增 `BibiRecognitionServiceResolver`：查询 `android.speech.RecognitionService`
  intent，按 `com.brycewg.asrkb.pro` → `com.brycewg.asrkb` 顺序选择导出的
  `AsrRecognitionService` 组件；找不到时返回 null。纯选择规则有 JVM 测试。
- `SystemSpeechRecognizerClient`：
  - `startOnMain` 解析 BiBi 组件；有目标时调用
    `SpeechRecognizer.createSpeechRecognizer(service, bibiTarget)`，否则
    `createSpeechRecognizer(service)`。
  - `isAvailable(context)` = BiBi RecognitionService 存在 || 系统默认
    `isRecognitionAvailable`。
- `VoiceInputRouting`（纯逻辑 + 8 例测试）：
  - 选中 `SystemSpeechRecognizer`：可用则用它（BiBi 优先，其次系统默认），
    不可用则委托 `ExternalAsrkb`，两者都不可用返回 null。
  - 选中 `ExternalAsrkb`：可用则用它，不可用则委托 `SystemSpeechRecognizer`，
    两者都不可用返回 null。
- `VoiceInputClient`：
  - 启动前解析可用性并路由；无可用引擎 → 隐藏覆盖层 + 无引擎 Toast，不请求麦克风。
  - 缺少 `RECORD_AUDIO` → 隐藏覆盖层 + 权限 Toast + `MicPermissionActivity`，
    不做引擎回退（两个引擎都需要该权限）。
  - 发生回退时显示一条短 Toast（`voice_input_fallback_to_system` /
    `voice_input_fallback_to_external`），保留覆盖层。
  - 记住 fallback 是否为外部 AIDL；当 fallback 外部 AIDL 活跃时，
    `onReturnKey`/`onEditorAction`/`onInputViewHidden`/`onFinishInput` 会调用
    `AsrkbSpeechClient.cancelHoldSession()` 并隐藏覆盖层，避免旧会话在回车/
    隐藏键盘后继续提交。
- `AsrkbSpeechClient`：
  - 提取 `externalServiceComponents` 并提供 `isAvailable(context)`
    （`getServiceInfo(...).exported && enabled`，applicationInfo 未禁用）。
  - 新增 `cancelHoldSession()`：取消会话、停止录音、解绑，不提交 final。
  - 新增 `awaitingResult` / `isVoiceSessionPending()`：语音会话在录音、绑定、
    等待 final 期间为 true；final 到达进入纠错观察时清为 false。fallback 外部
    AIDL 只有在 `isVoiceSessionPending()` 为 true 时才会被取消，避免把已提交
    final 后的纠错报告提前 cancel 掉。
  - `onStartInput` 返回“editor generation 是否变化”；fallback 外部 AIDL 只在
    真正切输入框时清 fallback 状态，同输入框 `restartInput` 不清。
  - `onServiceConnected` 用 `connectionGeneration` 校验连接身份：旧连接迟到回调
    只解绑旧连接，不碰新会话；当前连接在 `!holding` 时 `unbind()`。
  - 绑定/启动失败路径调用 `onDone` 隐藏覆盖层，避免 fallback 外部失败后覆盖层
    残留。
- 默认引擎改为 `SystemSpeechRecognizer`；显示标签改为
  「BiBi / 言犀（SpeechRecognizer 标准接口，优先 BiBi）」。
- 新增 `voice_input_fallback_to_system` / `voice_input_fallback_to_external` /
  `voice_input_no_engine_available` 文案（en/zh-rCN/zh-rTW/ja）；
  `speech_error_permission` 更新为提示同时检查本应用与 BiBi/言犀的麦克风权限。

### 12.3 明确不做

- 不修改外部 BiBi App；不实现 IME 自己的桥接 `RecognitionService`。
- 不在识别已经开始（onReady/已录音）后自动切换引擎；不自动重试。
- 不改变外部 AIDL 的富功能（输入上下文、纠错、音频焦点等）；选择
  `ExternalAsrkb` 时仍走原链路。
- 不新增 AIDL 接口或对外 API；这是 IME 内部路由与平台 API 的组合。
- 未构建纯系统默认引擎的独立选项；BiBi RecognitionService 存在时
  `SystemSpeechRecognizer` 优先使用它，否则回退系统默认。

### 12.4 真机待验证（新增）

- [ ] 安装 BiBi-Keyboard（≥ v3.9.1）并授予其与 IME 麦克风权限；选择默认引擎；
  长按空格，确认识别由 BiBi 完成（日志 `Targeting BiBi RecognitionService`）。
- [ ] 只装旧版 BiBi（有 AIDL、无 RecognitionService）时，确认回退 AIDL 并出现
  回退 Toast。
- [ ] 不装 BiBi 时，确认回退系统默认识别服务。
- [ ] 都不装/不可用时，确认无引擎 Toast 且不请求麦克风。
- [ ] 回退外部 AIDL 后按回车/隐藏键盘，确认不会留下录音或迟到上屏。

## 13. 0.2.1 修正：SpeechRecognizer 复用，避免 BiBi 二次 bind 卡死

真机（BiBi 4.7.1 OSS）复现：第一次语音正常，之后每次按空格都只有浮层、
无波形、无麦克风隐私提示、无结果。日志显示客户端每次都执行了
`Targeting BiBi RecognitionService`，第二次没有再触发 `bindService`，也没有
任何 `onReadyForSpeech`/`onError`；只读 `dumpsys activity services` 显示
`AsrRecognitionService` 记录停在 `executeNesting=2`、`binder=null`、
`requested=true received=false` 超过 11 分钟。结论：上一版每次会话结束都
`SpeechRecognizer.destroy()`，下一按重新 bind；BiBi 4.7.1 的 RecognitionService
在第二次 bind 时服务创建/onBind 未返回，系统永远收不到 binder。与签名无关，
也不是 AIDL 开关。

修正：

- `SystemSpeechRecognizerClient` 跨会话保留一个 `SpeechRecognizer`；目标
  （BiBi 组件或系统默认）与 IME service 未变时复用，只 `setRecognitionListener`
  + `startListening`，不重复 bind。仅在目标变化、IME 销毁、创建/启动异常时
  `destroy()`。
- 新增 6 秒 ready watchdog：无 `onReadyForSpeech`/`onBeginningOfSpeech` 时取消
  本次会话并提示 `speech_engine_start_failed`，避免静默卡住。
- 新增 `Reusing SpeechRecognizer for ...` 日志。
- 证据与验证见
  `docs/superpowers/verification/2026-12-19-speech-recognizer-rebind-hang.md`。
- 开始语音前先 `service.finishComposing()` 提交已有 Fcitx 预编辑；final 提交时不再
  调用 `service.finishComposing()`，只用 `commitText` 替换直接写入的 partial。
- 开始语音时同时 `postFcitxJob { reset() }` 重置 Fcitx 引擎，保证无 partial/错误/
  超时路径后下次按键不会重复旧 preedit 前缀。
- 回车以 key event 发送时也取消系统会话（`onReturnKey`），外部 AIDL 不改。
- 先只构建 arm64-v8a；如果真机是其他 ABI 再补。
