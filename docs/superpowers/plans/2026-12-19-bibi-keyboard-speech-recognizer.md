# BibiKeyboard System SpeechRecognizer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use subagent-driven-development (recommended) or executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a selectable Android `SpeechRecognizer` voice engine to the BibiKeyboard-modified Fcitx5 IME while preserving the existing external BiBi Keyboard/言犀 AIDL voice path, and produce a signed arm64-v8a release APK that stays compatible with the SyncClipboard plugin.

**Architecture:** A new `VoiceInputClient` facade routes the existing long-press voice gestures and editor lifecycle hooks either to the untouched `AsrkbSpeechClient` (external AIDL) or to a new `SystemSpeechRecognizerClient`. The system client owns a per-session token, partial composing text, a stop timeout, and explicit partial cleanup; pure support code (`SpeechSessionGate`, RMS/error mapping) is unit tested.

**Tech Stack:** Kotlin, Android `android.speech.SpeechRecognizer`/`RecognizerIntent`, Fcitx5 Android Gradle build (AGP 9.2.1, compileSdk 36, NDK/CMake native app), JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-19-bibi-keyboard-speech-recognizer-design.md`

## Global Constraints

- Work in `D:\Project\fcitx5-android-bibi-keyboard`, branch `feat/system-speech-recognizer` (already created from tag `0.1.3-2`). Do not push.
- Keep `applicationId = "org.fcitx.fcitx5.android"`; keep the external AIDL path and its default (`ExternalAsrkb`).
- Deliverable must be the **release** variant (debug gets `.debug` applicationId and cannot bind the plugin).
- Build target: `BUILD_ABI=arm64-v8a`; compileSdk 36, build-tools 36.1.0, NDK 28.0.13004108, CMake 3.31.6 (build-logic defaults).
- Signing: test keystore `D:\Project\signing\syncclipboard-test.jks`, store/key password `syncclipboard-test`, alias `syncclipboard-test`; never commit keystore.
- No new dangerous permissions; reuse existing `RECORD_AUDIO` and `MicPermissionActivity`.
- Do not modify `Fcitx5-SyncClipboard` plugin source. No claims of on-device verification; no device is connected.
- Use TDD for the pure helper classes; run `testDebugUnitTest` after each code task. Do not commit while tests fail.

## Review Focus

1. **Partial text cleanup:** on error/empty result/timeout/onEditorAction/field switch/keyboard hide, partial composing text written directly to `InputConnection` must be cleared with `setComposingText("", 1)` + `finishComposingText()`; `service.finishComposing()` alone is a no-op when Fcitx internal composing is empty.
2. **Late callbacks:** every start/end increments the session token; `onResults`/`onPartialResults`/`onError` from an old token must be ignored even if queued on the main handler after Enter/keyboard hide/timeout.
3. **Hide keyboard / editor restart:** `onWindowHidden` and `onFinishInputView` cancel the system session; same-editor `restartInput` must not cancel (use `AsrkbEditorGenerationTracker` rule).
4. **Permission/availability failures:** no recognizer leak, overlay hidden via `onDone`, holding reset; missing recognizer service shows the dedicated toast rather than crashing.
5. **Main-thread contract and resource cleanup:** `SpeechRecognizer` create/start/stop/cancel/destroy all on main; recognizer destroyed once, stop timeout removed on end.

## File Structure

New files:

- `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/VoiceInputEngine.kt` — engine enum with string labels.
- `app/src/main/java/org/fcitx/fcitx5/android/link/VoiceInputClient.kt` — routing facade for start/stop/isHolding and all lifecycle hooks.
- `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerClient.kt` — Android SpeechRecognizer session state machine.
- `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupport.kt` — pure RMS/error mapping helpers.
- `app/src/main/java/org/fcitx/fcitx5/android/link/SpeechSessionGate.kt` — pure session token helper.
- `app/src/test/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupportTest.kt`
- `app/src/test/java/org/fcitx/fcitx5/android/link/SpeechSessionGateTest.kt`
- `docs/superpowers/verification/2026-12-19-bibi-keyboard-speech-recognizer-verification.md`

Modified files:

- `app/src/main/java/org/fcitx/fcitx5/android/data/prefs/AppPrefs.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/CommonKeyActionListener.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt`
- `app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values-zh-rCN/strings.xml`
- `app/src/main/res/values-zh-rTW/strings.xml`
- `app/src/main/res/values-ja/strings.xml`
- `D:\Project\dist\README.txt` (outside repo)
- `D:\Project\_research\bibi-keyboard-speech-recognizer-report.md` (outside repo)

## Task 0: Build environment and baseline

**Files:** none (environment only).

- [ ] **Step 0.1: Verify submodules are initialized.**

Run:
```powershell
git -C D:\Project\fcitx5-android-bibi-keyboard submodule status
```
Expected: every line starts with a space (no leading `-` or `+`). Earlier `git submodule update --init --depth 1` completed; all 19 submodules were at their recorded commits on the last check.

- [ ] **Step 0.2: Install missing SDK components.**

Currently installed: `platforms/android-34`, `platforms/android-37.0`, `build-tools/34.0.0`, `build-tools/36.0.0`, `ndk/28.2.13676358`, `cmake/3.22.1`. Build-logic defaults need platform 36, build-tools 36.1.0, NDK 28.0.13004108, CMake 3.31.6.

```powershell
$env:JAVA_HOME='D:\Tools\jdk-21'
$env:ANDROID_HOME='D:\Android\Sdk'
& 'D:\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat' 'platforms;android-36' 'build-tools;36.1.0' 'ndk;28.0.13004108' 'cmake;3.31.6'
```
Accept licenses if prompted (`y`). If downloads are too slow/blocked, fallback overrides are:
`NDK_VERSION=28.2.13676358`, `CMAKE_VERSION=3.22.1`, `BUILD_TOOLS_VERSION=36.0.0` — but platform 36 is still required unless compileSdk is changed (do not change compileSdk in this plan).

- [ ] **Step 0.3: Run baseline unit tests.**

```powershell
cd D:\Project\fcitx5-android-bibi-keyboard
$env:JAVA_HOME='D:\Tools\jdk-21'
$env:ANDROID_HOME='D:\Android\Sdk'
.\gradlew.bat testDebugUnitTest --no-daemon --console=plain
```
Expected: `BUILD SUCCESSFUL` (existing tests include `AsrkbExternalInputSessionTest`, `AsrkbClipboardSyncStateTest`, `StringEscapeTest`, `ThemeSerializationTest`). Gradle 9.6.1 may download on first run.

- [ ] **Step 0.4: Baseline native debug compile.**

```powershell
$env:BUILD_ABI='arm64-v8a'
.\gradlew.bat assembleDebug --no-daemon --console=plain
```
Expected: `BUILD SUCCESSFUL`; this proves Fcitx5 native build works before edits. It may take several minutes on first run. Do not proceed to code tasks if this fails; report the exact error.

## Task 1: Strings and pure support helpers

**Files:**
- Create `app/src/test/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupportTest.kt`
- Create `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupport.kt`
- Modify `app/src/main/res/values/strings.xml`, `values-zh-rCN/strings.xml`, `values-zh-rTW/strings.xml`, `values-ja/strings.xml`

- [ ] **Step 1.1: Write failing tests.**

```kotlin
package org.fcitx.fcitx5.android.link

import android.speech.SpeechRecognizer
import org.fcitx.fcitx5.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSpeechRecognizerSupportTest {
    @Test
    fun rmsMapsToOverlayAmplitude() {
        assertEquals(0f, SystemSpeechRecognizerSupport.amplitudeFromRms(-100f), 0.0001f)
        assertEquals(0f, SystemSpeechRecognizerSupport.amplitudeFromRms(-2f), 0.0001f)
        assertEquals(0.5f, SystemSpeechRecognizerSupport.amplitudeFromRms(4f), 0.0001f)
        assertEquals(1f, SystemSpeechRecognizerSupport.amplitudeFromRms(10f), 0.0001f)
        assertEquals(1f, SystemSpeechRecognizerSupport.amplitudeFromRms(100f), 0.0001f)
    }

    @Test
    fun errorCodesMapToStableMessages() {
        assertEquals(R.string.speech_error_network, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(R.string.speech_error_network, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_NETWORK_TIMEOUT))
        assertEquals(R.string.speech_error_network, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_SERVER))
        assertEquals(R.string.speech_error_network, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_SERVER_DISCONNECTED))
        assertEquals(R.string.speech_error_no_match, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(R.string.speech_error_no_match, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(R.string.speech_error_busy, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertEquals(R.string.speech_error_busy, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_TOO_MANY_REQUESTS))
        assertEquals(R.string.speech_error_permission, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(R.string.speech_error_audio, SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(R.string.speech_error_generic, SystemSpeechRecognizerSupport.errorMessageRes(123456))
        assertTrue(SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_CLIENT) != 0)
    }
}
```

- [ ] **Step 1.2: Run tests to confirm failure.**

```powershell
.\gradlew.bat testDebugUnitTest --tests "*SystemSpeechRecognizerSupportTest*" --no-daemon --console=plain
```
Expected: compilation failure for missing `SystemSpeechRecognizerSupport` / strings.

- [ ] **Step 1.3: Add strings.**

In `values/strings.xml`, near the voice strings:
```xml
<string name="space_behavior_voice_input">Voice input</string>
<string name="voice_input_engine">Voice input engine</string>
<string name="voice_input_engine_external">BiBi Keyboard / Yanxi (external AIDL)</string>
<string name="voice_input_engine_system">System speech recognition (SpeechRecognizer)</string>
<string name="speech_engine_unavailable">No system speech recognition service is available</string>
<string name="speech_engine_start_failed">Failed to start system speech recognition</string>
<string name="speech_need_mic_permission">Microphone permission is required for voice input</string>
<string name="speech_error_network">Speech recognition network error</string>
<string name="speech_error_no_match">Didn\'t catch that; please try again</string>
<string name="speech_error_busy">Speech recognition service is busy; try again later</string>
<string name="speech_error_permission">Microphone permission is required</string>
<string name="speech_error_audio">Speech recognition audio error</string>
<string name="speech_error_generic">Speech recognition failed (error %1$d)</string>
```

In `values-zh-rCN/strings.xml`:
```xml
<string name="space_behavior_voice_input">语音输入</string>
<string name="voice_input_engine">语音输入引擎</string>
<string name="voice_input_engine_external">BiBi Keyboard / 言犀（外部 AIDL）</string>
<string name="voice_input_engine_system">系统语音识别（SpeechRecognizer）</string>
<string name="speech_engine_unavailable">当前设备没有可用的系统语音识别服务</string>
<string name="speech_engine_start_failed">系统语音识别启动失败</string>
<string name="speech_need_mic_permission">语音输入需要麦克风权限</string>
<string name="speech_error_network">语音识别网络错误</string>
<string name="speech_error_no_match">没有听清，请重试</string>
<string name="speech_error_busy">语音识别服务忙碌中，请稍后再试</string>
<string name="speech_error_permission">需要麦克风权限</string>
<string name="speech_error_audio">语音识别音频错误</string>
<string name="speech_error_generic">语音识别失败（错误码 %1$d）</string>
```

In `values-zh-rTW/strings.xml`:
```xml
<string name="space_behavior_voice_input">語音輸入</string>
<string name="voice_input_engine">語音輸入引擎</string>
<string name="voice_input_engine_external">BiBi Keyboard / 言犀（外部 AIDL）</string>
<string name="voice_input_engine_system">系統語音辨識（SpeechRecognizer）</string>
<string name="speech_engine_unavailable">目前裝置沒有可用的系統語音辨識服務</string>
<string name="speech_engine_start_failed">系統語音辨識啟動失敗</string>
<string name="speech_need_mic_permission">語音輸入需要麥克風權限</string>
<string name="speech_error_network">語音辨識網路錯誤</string>
<string name="speech_error_no_match">沒有聽清楚，請重試</string>
<string name="speech_error_busy">語音辨識服務忙碌中，請稍後再試</string>
<string name="speech_error_permission">需要麥克風權限</string>
<string name="speech_error_audio">語音辨識音訊錯誤</string>
<string name="speech_error_generic">語音辨識失敗（錯誤碼 %1$d）</string>
```

In `values-ja/strings.xml`:
```xml
<string name="space_behavior_voice_input">音声入力</string>
<string name="voice_input_engine">音声入力エンジン</string>
<string name="voice_input_engine_external">BiBi Keyboard / 言犀（外部 AIDL）</string>
<string name="voice_input_engine_system">システム音声認識（SpeechRecognizer）</string>
<string name="speech_engine_unavailable">利用可能なシステム音声認識サービスがありません</string>
<string name="speech_engine_start_failed">システム音声認識を開始できませんでした</string>
<string name="speech_need_mic_permission">音声入力にはマイク権限が必要です</string>
<string name="speech_error_network">音声認識のネットワークエラー</string>
<string name="speech_error_no_match">聞き取れませんでした。もう一度お試しください</string>
<string name="speech_error_busy">音声認識サービスが混雑しています。後でもう一度お試しください</string>
<string name="speech_error_permission">マイク権限が必要です</string>
<string name="speech_error_audio">音声認識のオーディオエラー</string>
<string name="speech_error_generic">音声認識に失敗しました（エラー %1$d）</string>
```

Do not duplicate existing keys; replace the existing `space_behavior_voice_input` line in each file.

- [ ] **Step 1.4: Implement helper.**

```kotlin
package org.fcitx.fcitx5.android.link

import android.speech.SpeechRecognizer
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal object SystemSpeechRecognizerSupport {
    fun amplitudeFromRms(rmsDb: Float): Float = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)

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

- [ ] **Step 1.5: Run tests and commit.**

```powershell
.\gradlew.bat testDebugUnitTest --tests "*SystemSpeechRecognizerSupportTest*" --no-daemon --console=plain
git add app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupport.kt app/src/test/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerSupportTest.kt app/src/main/res/values/strings.xml app/src/main/res/values-zh-rCN/strings.xml app/src/main/res/values-zh-rTW/strings.xml app/src/main/res/values-ja/strings.xml docs/superpowers/specs/2026-12-19-bibi-keyboard-speech-recognizer-design.md
git commit -m "feat: add speech recognition support helpers and strings"
```

## Task 2: Session token helper

**Files:**
- Create `app/src/test/java/org/fcitx/fcitx5/android/link/SpeechSessionGateTest.kt`
- Create `app/src/main/java/org/fcitx/fcitx5/android/link/SpeechSessionGate.kt`

- [ ] **Step 2.1: Write failing tests.**

```kotlin
package org.fcitx.fcitx5.android.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSessionGateTest {
    @Test
    fun beginIssuesFreshActiveTokenAndEndInvalidatesIt() {
        val gate = SpeechSessionGate()
        assertEquals(0L, gate.activeToken)
        val first = gate.begin()
        assertEquals(first, gate.activeToken)
        assertTrue(gate.isActive(first))
        assertFalse(gate.isActive(0L))
        assertFalse(gate.isActive(first + 1))

        gate.end()
        assertEquals(0L, gate.activeToken)
        assertFalse(gate.isActive(first))

        val second = gate.begin()
        assertTrue(second != first)
        assertTrue(gate.isActive(second))
        assertFalse(gate.isActive(first))
    }

    @Test
    fun doubleEndIsSafeAndStaleTokensStayInactive() {
        val gate = SpeechSessionGate()
        val first = gate.begin()
        gate.end()
        gate.end()
        assertFalse(gate.isActive(first))
        val second = gate.begin()
        assertTrue(gate.isActive(second))
    }
}
```

- [ ] **Step 2.2: Run tests, expect missing class failure.**

```powershell
.\gradlew.bat testDebugUnitTest --tests "*SpeechSessionGateTest*" --no-daemon --console=plain
```

- [ ] **Step 2.3: Implement gate.**

```kotlin
package org.fcitx.fcitx5.android.link

internal class SpeechSessionGate {
    private var nextToken = 0L

    var activeToken: Long = 0L
        private set

    @Synchronized
    fun begin(): Long {
        activeToken = ++nextToken
        return activeToken
    }

    @Synchronized
    fun end() {
        nextToken++
        activeToken = 0L
    }

    @Synchronized
    fun isActive(token: Long): Boolean = token != 0L && token == activeToken
}
```

- [ ] **Step 2.4: Run tests and commit.**

```powershell
.\gradlew.bat testDebugUnitTest --tests "*SpeechSessionGateTest*" --no-daemon --console=plain
git add app/src/main/java/org/fcitx/fcitx5/android/link/SpeechSessionGate.kt app/src/test/java/org/fcitx/fcitx5/android/link/SpeechSessionGateTest.kt
git commit -m "feat: add speech session token guard"
```

## Task 3: Engine preference, manifest query, and call-site routing

**Files:**
- Create `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/VoiceInputEngine.kt`
- Create `app/src/main/java/org/fcitx/fcitx5/android/link/VoiceInputClient.kt`
- Modify `AppPrefs.kt`, `AndroidManifest.xml`, `BaseKeyboard.kt`, `CommonKeyActionListener.kt`

- [ ] **Step 3.1: Add engine enum.**

```kotlin
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class VoiceInputEngine(override val stringRes: Int) : ManagedPreferenceEnum {
    ExternalAsrkb(R.string.voice_input_engine_external),
    SystemSpeechRecognizer(R.string.voice_input_engine_system)
}
```

- [ ] **Step 3.2: Add preference in `AppPrefs.kt`.**

Import `VoiceInputEngine`. Put this immediately after `spaceKeyLongPressBehavior`:
```kotlin
val voiceInputEngine = enumList(
    R.string.voice_input_engine,
    "voice_input_engine",
    VoiceInputEngine.ExternalAsrkb
) { spaceKeyLongPressBehavior.getValue() == SpaceLongPressBehavior.VoiceInput }
```
Update `asrkbDuckMediaOnRecord`'s `enableUiOn` to:
```kotlin
) {
    spaceKeyLongPressBehavior.getValue() == SpaceLongPressBehavior.VoiceInput &&
        voiceInputEngine.getValue() == VoiceInputEngine.ExternalAsrkb
}
```
Leave `voiceInputTapToStop` condition unchanged (it applies to both engines).

- [ ] **Step 3.3: Add manifest query.**

In `app/src/main/AndroidManifest.xml` inside `<queries>`, after the InputMethod intent:
```xml
<intent>
    <action android:name="android.speech.RecognitionService" />
</intent>
```

- [ ] **Step 3.4: Create facade and route call sites.**

`VoiceInputClient.kt`:
```kotlin
package org.fcitx.fcitx5.android.link

import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine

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

    internal fun onStartInput(info: EditorInfo, restarting: Boolean) {
        AsrkbSpeechClient.onStartInput(info, restarting)
        SystemSpeechRecognizerClient.onStartInput(info, restarting)
    }

    internal fun onFinishInput() {
        AsrkbSpeechClient.onFinishInput()
        SystemSpeechRecognizerClient.onFinishInput()
    }

    internal fun onEditorAction() {
        AsrkbSpeechClient.onEditorAction()
        SystemSpeechRecognizerClient.onEditorAction()
    }

    internal fun onEditorEvent(service: FcitxInputMethodService) {
        AsrkbSpeechClient.onEditorEvent(service)
        SystemSpeechRecognizerClient.onEditorEvent(service)
    }

    internal fun onInputViewHidden() {
        SystemSpeechRecognizerClient.onInputViewHidden()
    }
}
```
(`SystemSpeechRecognizerClient` will be created in Task 4; this task will not compile until Task 4 is complete. If committing separately, create a minimal stub with the same functions in Task 3, then flesh it out in Task 4; or fold Task 3 and 4 into one commit. Recommended: create stub first, compile, commit preference/manifest/facade; then replace stub in Task 4.)

- [ ] **Step 3.5: Update call sites.**

- `BaseKeyboard.kt`: replace `import org.fcitx.fcitx5.android.link.AsrkbSpeechClient` with `VoiceInputClient`; replace both `AsrkbSpeechClient.isHolding()` with `VoiceInputClient.isHolding()`.
- `CommonKeyActionListener.kt`: replace fully qualified `org.fcitx.fcitx5.android.link.AsrkbSpeechClient.startHoldSession(service)` with `org.fcitx.fcitx5.android.link.VoiceInputClient.startHoldSession(service)`; same for `stopHoldSession()`; update comment to "先显示语音占位覆盖层，并注册 UI 桥接回调，再按引擎启动会话".
- `FcitxInputMethodService.kt`: replace import `AsrkbSpeechClient` with `VoiceInputClient`; replace all `AsrkbSpeechClient.` calls with `VoiceInputClient.`; add `VoiceInputClient.onInputViewHidden()`:
  - in `onWindowHidden()` before `asrkbClipboardSyncBridge.windowHidden()` or after;
  - in `onFinishInputView()` before `currentInputConnection?.apply { finishComposingText() ... }`.

- [ ] **Step 3.6: Compile, test, commit.**

```powershell
.\gradlew.bat testDebugUnitTest --no-daemon --console=plain
git add app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/VoiceInputEngine.kt app/src/main/java/org/fcitx/fcitx5/android/link/VoiceInputClient.kt app/src/main/java/org/fcitx/fcitx5/android/data/prefs/AppPrefs.kt app/src/main/AndroidManifest.xml app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/CommonKeyActionListener.kt app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt
git commit -m "feat: wire voice input engine selection"
```
If Task 3+4 are combined, commit once after Task 4 tests and build pass.

## Task 4: System SpeechRecognizer client

**Files:**
- Create/replace `app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerClient.kt`

Implement the state machine from spec §6.3 with these exact decisions:

- `private const val TAG = "SystemSpeech"`
- `private const val STOP_TIMEOUT_MS = 8_000L`
- `private val mainHandler = Handler(Looper.getMainLooper())`
- `private val gate = SpeechSessionGate()`
- `private val editorGeneration = AsrkbEditorGenerationTracker()`
- `@Volatile private var holding = false`
- `private var serviceRef: FcitxInputMethodService? = null`
- `private var recognizer: SpeechRecognizer? = null`
- `private var sessionGeneration = 0L`
- `private var partialConnection: InputConnection? = null`
- `private var partialShown = false`
- `private var stopTimeout: Runnable? = null`

Key functions:

```kotlin
fun startHoldSession(service: FcitxInputMethodService) {
    if (holding) return
    if (recognizer != null || serviceRef != null) {
        endSession(clearPartial = true, cancel = true)
    }
    serviceRef = service
    gate.begin()
    sessionGeneration = editorGeneration.currentGeneration
    holding = true
    partialConnection = null
    partialShown = false
    if (!hasMicPermission(service)) {
        toast(service, service.getString(R.string.speech_need_mic_permission))
        requestMicPermission(service)
        endSession(clearPartial = false, cancel = false)
        return
    }
    if (!SpeechRecognizer.isRecognitionAvailable(service)) {
        toast(service, service.getString(R.string.speech_engine_unavailable))
        endSession(clearPartial = false, cancel = false)
        return
    }
    val token = gate.activeToken
    runOnMain(service) {
        if (!gate.isActive(token)) return@runOnMain
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(service)
            recognizer = r
            r.setRecognitionListener(listener(service, token))
            r.startListening(recognizerIntent(service))
        } catch (t: Throwable) {
            Log.w(TAG, "start failed", t)
            toast(service, service.getString(R.string.speech_engine_start_failed))
            endSession(clearPartial = false, cancel = false)
        }
    }
}
```

`stopHoldSession()`:
```kotlin
fun stopHoldSession() {
    if (!holding) return
    holding = false
    val token = gate.activeToken
    val service = serviceRef ?: return
    runOnMain(service) {
        if (!gate.isActive(token)) return@runOnMain
        runCatching { recognizer?.stopListening() }.onFailure {
            Log.w(TAG, "stopListening failed", it)
            endSession(clearPartial = true, cancel = true)
        }
    }
    val timeout = Runnable {
        if (gate.isActive(token)) endSession(clearPartial = true, cancel = true)
    }
    stopTimeout = timeout
    mainHandler.postDelayed(timeout, STOP_TIMEOUT_MS)
}
```

`endSession(clearPartial: Boolean, cancel: Boolean)`:
```kotlin
private fun endSession(clearPartial: Boolean, cancel: Boolean) {
    if (serviceRef == null && recognizer == null && !holding && gate.activeToken == 0L) return
    val service = serviceRef
    gate.end()
    holding = false
    stopTimeout?.let { mainHandler.removeCallbacks(it) }
    stopTimeout = null
    val partial = if (clearPartial && partialShown) partialConnection else null
    partialConnection = null
    partialShown = false
    runOnMain(service) {
        if (partial != null) {
            runCatching { partial.setComposingText("", 1) }
            runCatching { partial.finishComposingText() }
        }
        recognizer?.let { r ->
            if (cancel) runCatching { r.cancel() }
            runCatching { r.destroy() }
        }
        recognizer = null
        VoiceOverlayUiBridge.onDone?.invoke()
        serviceRef = null
    }
}
```
`runOnMain(service: FcitxInputMethodService?, block: () -> Unit)`:
```kotlin
private fun runOnMain(service: FcitxInputMethodService?, block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block()
    else if (service != null) ContextCompat.getMainExecutor(service).execute(block)
    else mainHandler.post(block)
}
```

`listener(service, token)`:
- Every callback starts with `if (!gate.isActive(token)) return`.
- `onReadyForSpeech` / `onBeginningOfSpeech`: invoke `VoiceOverlayUiBridge.onRecordingStarted?.invoke()` (guard a `notifiedStart` local flag or field reset per session; once per session is enough).
- `onRmsChanged(rmsdB)`: `VoiceOverlayUiBridge.onAmplitude?.invoke(SystemSpeechRecognizerSupport.amplitudeFromRms(rmsdB))`.
- `onPartialResults`: if `sessionGeneration != editorGeneration.currentGeneration` → `endSession(clearPartial = true, cancel = true)`; else extract first result; if non-empty, `runOnMain(service) { if (!gate.isActive(token)) return@runOnMain; val ic = service.currentInputConnection ?: return@runOnMain; runCatching { ic.setComposingText(text, 1) }.onSuccess { partialConnection = ic; partialShown = true } }`.
- `onResults`: if generation changed → `endSession(clearPartial = true, cancel = true)`; extract first; if blank → toast `speech_error_no_match`, `endSession(clearPartial = true, cancel = false)`; else `runOnMain(service) { if (!gate.isActive(token)) return@runOnMain; if (service.currentInputConnection == null) { endSession(clearPartial = true, cancel = false); return@runOnMain }; try { service.finishComposing(); service.commitText(text); partialShown = false; endSession(clearPartial = false, cancel = false) } catch (t: Throwable) { Log.w(TAG, "commit failed", t); toast(service, service.getString(R.string.speech_error_generic, SpeechRecognizer.ERROR_CLIENT)); endSession(clearPartial = true, cancel = false) } }`.
- `onError(error)`: `val res = SystemSpeechRecognizerSupport.errorMessageRes(error); val msg = if (res == R.string.speech_error_generic) service.getString(res, error) else service.getString(res); toast(service, msg); endSession(clearPartial = true, cancel = true)`.
- `onEndOfSpeech`, `onBufferReceived`, `onEvent`: no-op.

Lifecycle:
```kotlin
internal fun onStartInput(info: EditorInfo, restarting: Boolean) {
    val previous = editorGeneration.currentGeneration
    val current = editorGeneration.onStartInput(info.asEditorIdentity(), restarting)
    if (current != previous) endSession(clearPartial = true, cancel = true)
}
internal fun onFinishInput() {
    editorGeneration.onFinishInput()
    endSession(clearPartial = true, cancel = true)
}
internal fun onEditorAction() {
    endSession(clearPartial = true, cancel = true)
}
internal fun onEditorEvent(service: FcitxInputMethodService) { }
internal fun onInputViewHidden() {
    endSession(clearPartial = true, cancel = true)
}
internal fun onServiceDestroyed(service: FcitxInputMethodService) {
    if (serviceRef === service) endSession(clearPartial = false, cancel = true)
}
```
`asEditorIdentity`:
```kotlin
private fun EditorInfo.asEditorIdentity() =
    AsrkbEditorIdentity(packageName, fieldId, inputType, imeOptions)
```
Helpers:
```kotlin
private fun hasMicPermission(service: FcitxInputMethodService): Boolean =
    ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

private fun requestMicPermission(service: FcitxInputMethodService) {
    val intent = Intent(service, MicPermissionActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { service.startActivity(intent) }.onFailure {
        Log.w(TAG, "Failed to start MicPermissionActivity", it)
    }
}

private fun recognizerIntent(service: FcitxInputMethodService) = RecognizerIntent().apply {
    action = RecognizerIntent.ACTION_RECOGNIZE_SPEECH
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
}

private fun extractText(results: Bundle?): String =
    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
```

- [ ] **Step 4.1: Implement client and run tests/build.**

```powershell
.\gradlew.bat testDebugUnitTest --no-daemon --console=plain
```
Expected: all tests pass (existing + `SystemSpeechRecognizerSupportTest` + `SpeechSessionGateTest`).
Fix compile errors from `EditorInfo` extension, imports (`android.os.Bundle`, `android.os.Handler`, `android.os.Looper`, `android.content.Intent`, `android.content.pm.PackageManager`, `android.view.inputmethod.InputConnection`, `android.speech.RecognizerIntent`, `android.speech.SpeechRecognizer`, `android.speech.RecognitionListener`, `android.Manifest`, `android.util.Log`, `android.widget.Toast`, `androidx.core.content.ContextCompat`, `java.util.Locale`, `org.fcitx.fcitx5.android.R`).

- [ ] **Step 4.2: Verify no missed call sites.**

Search:
```powershell
Select-String -Path app/src/main/java/org/fcitx/fcitx5/android/input/**/*.kt -Pattern 'AsrkbSpeechClient\.' 
```
Expected: only `VoiceInputClient.kt` (and external class itself) references `AsrkbSpeechClient`. `BaseKeyboard`/`CommonKeyActionListener`/`FcitxInputMethodService` use `VoiceInputClient`.

- [ ] **Step 4.3: Commit.**

```powershell
git add app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerClient.kt app/src/main/java/org/fcitx/fcitx5/android/link/VoiceInputClient.kt app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/CommonKeyActionListener.kt app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/VoiceInputEngine.kt app/src/main/java/org/fcitx/fcitx5/android/data/prefs/AppPrefs.kt app/src/main/AndroidManifest.xml
git commit -m "feat: add system SpeechRecognizer voice engine"
```

## Task 5: Build, sign, inspect, and document

**Files:**
- Modify `D:\Project\dist\README.txt`
- Create `docs/superpowers/verification/2026-12-19-bibi-keyboard-speech-recognizer-verification.md`
- Create `D:\Project\_research\bibi-keyboard-speech-recognizer-report.md`
- Update `docs/superpowers/specs/2026-12-19-bibi-keyboard-speech-recognizer-design.md` only if implementation differed (document why).

- [ ] **Step 5.1: Build signed release.**

```powershell
cd D:\Project\fcitx5-android-bibi-keyboard
$env:JAVA_HOME='D:\Tools\jdk-21'
$env:ANDROID_HOME='D:\Android\Sdk'
$env:BUILD_ABI='arm64-v8a'
$env:SIGN_KEY_FILE='D:\Project\signing\syncclipboard-test.jks'
$env:SIGN_KEY_PWD='syncclipboard-test'
$env:SIGN_KEY_ALIAS='syncclipboard-test'
.\gradlew.bat assembleRelease --no-daemon --console=plain
```
Expected: `BUILD SUCCESSFUL`; find APK under `app/build/outputs/apk/release/`.

- [ ] **Step 5.2: Verify signature and package.**

```powershell
$bt='D:\Android\Sdk\build-tools\36.1.0'  # or 36.0.0 if overridden
$apk = Get-ChildItem app\build\outputs\apk\release\*.apk | Select-Object -First 1
& "$bt\apksigner.bat" verify --print-certs $apk.FullName
& 'D:\Android\Sdk\build-tools\36.0.0\aapt2.exe' dump badging $apk.FullName | Select-String 'package:|uses-permission:|queries'
```
Expected: cert SHA-256 `5680202e2ba174362f49f12be0fa9e1babf31677e653f7a92b90348eea07d007`; package `org.fcitx.fcitx5.android`; `RECORD_AUDIO`; query for `android.speech.RecognitionService` (aapt2 might not print queries; use `apkanalyzer manifest print` if available).

- [ ] **Step 5.3: Copy to dist and update checksums/README.**

Copy release APK to:
`D:\Project\dist\Fcitx5-BibiKeyboard-0.1.3-2-test-arm64-v8a.apk`
Add to `D:\Project\dist\README.txt`:
- BibiKeyboard main APK replaces the generic Fcitx5 main APK; same test signature; uninstall old Fcitx5 + plugin first.
- Voice engine defaults to external BiBi/言犀; select "系统语音识别（SpeechRecognizer）" for built-in.
- Device needs a system recognition service (Google app or vendor recognizer); if unavailable, the app shows a toast.
- Known limits: no on-device verification; system engine has no punctuation/vendor/correction features; external clipboard sync vs plugin note.
- SHA-256 checksum for new APK.

- [ ] **Step 5.4: Write verification doc.**

Include:
- Branch/commit, files changed.
- Test command and counts (`testDebugUnitTest` suites), build command/result, APK path/size/checksum, cert fingerprint.
- Static package/permission/query checks.
- Plugin compatibility check: `org.fcitx.fcitx5.android`, `permission.IPC`/`permission.PLUGIN`, same signature; plugin `BuildConfig.MAIN_APPLICATION_ID = org.fcitx.fcitx5.android`.
- Not verified on device: no adb device; emulator hypervisor missing.
- Manual on-device checklist from spec (updated).
- Any build fallback/env overrides actually used.

- [ ] **Step 5.5: Commit docs.**

```powershell
git add docs/superpowers/verification/2026-12-19-bibi-keyboard-speech-recognizer-verification.md docs/superpowers/specs/2026-12-19-bibi-keyboard-speech-recognizer-design.md
git commit -m "docs: record SpeechRecognizer build and verification"
```
(`dist` and `_research` are outside the repo; do not git add them.)

## Task 6: Final review and handoff

- [ ] **Step 6.1: Run full unit tests and lint.**
```powershell
.\gradlew.bat testDebugUnitTest lintDebug --no-daemon --console=plain
```
Expected: `BUILD SUCCESSFUL`. If lint reports only pre-existing issues, record them; fix new issues from our files.

- [ ] **Step 6.2: Review the diff.**

```powershell
git diff 0.1.3-2..HEAD --stat
git diff 0.1.3-2..HEAD -- app/src/main/java/org/fcitx/fcitx5/android/link/SystemSpeechRecognizerClient.kt
```
Check: default engine `ExternalAsrkb`; external AIDL untouched; no debug applicationId in deliverable; `VoiceInputClient` used everywhere; onEditorAction/onInputViewHidden/onFinishInput/onStartInput token invalidation; partial cleanup; no new dangerous permissions; strings consistent.

- [ ] **Step 6.3: Report to user.**

State:
- BibiKeyboard fork chosen (package compatibility).
- Added engine selector + system SpeechRecognizer; default remains external.
- Build/test/sign results and APK path.
- What is not verified: real device SpeechRecognizer service, actual voice recognition, live plugin binder.
- Next step: install signed release + plugin on phone and run manual checklist; no claim of device success.
