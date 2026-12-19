# BibiKeyboard SpeechRecognizer Verification — 2026-12-19

Branch: `feat/system-speech-recognizer`
Repo: `D:\Project\fcitx5-android-bibi-keyboard`
Base: `df8e032` (tag `0.1.3-2`, `BryceWG/fcitx5-android-bibi-keyboard`)
Head: `27e118d` (code + verification updates; docs commit follows)

## What was built

- Added `VoiceInputEngine` preference (`voice_input_engine`) with default
  `ExternalAsrkb`; the setting is shown under `虚拟键盘` (Virtual keyboard) when
  `空格键长按行为` is `语音输入`.
- Added `VoiceInputClient` facade; `BaseKeyboard`, `CommonKeyActionListener`, and
  `FcitxInputMethodService` now route through it instead of directly calling
  `AsrkbSpeechClient`.
- Added `SystemSpeechRecognizerClient` using `android.speech.SpeechRecognizer`.
- Added `SpeechSessionGate` (session token) and `SystemSpeechRecognizerSupport`
  (RMS-to-amplitude and error-code mapping) with JVM tests.
- Added `android.speech.RecognitionService` to AndroidManifest `<queries>`.
- Added `onInputViewHidden` hook in `FcitxInputMethodService.onWindowHidden()` and
  `onFinishInputView()`; only the system client reacts, external behavior unchanged.
- Partial text is written as composing text and explicitly cleared with
  `setComposingText("", 1)` + `finishComposingText()` on error/timeout/empty
  result/editor action/field switch/keyboard hide.
- Session token invalidates late callbacks; 8 s stop timeout cleans up.
- Commits existing Fcitx preedit once with `service.finishComposing()` before
  starting the system session and resets the Fcitx engine with `postFcitxJob { reset() }`;
  final commit no longer calls `service.finishComposing()`
  (it only calls `commitText` so the partial composing text is replaced, not committed
  twice).
- Enter sent as a key event (`TYPE_NULL` / `IME_FLAG_NO_ENTER_ACTION` /
  `IME_ACTION_UNSPECIFIED` / `IME_ACTION_NONE`) cancels the system session via
  `VoiceInputClient.onReturnKey()`; external AIDL behavior is unchanged.
- `endSession` captures the old service/recognizer/partial before invalidating the
  token, so an off-main cleanup cannot destroy a newer session; overlay `onDone` is
  suppressed if a newer session is active.
- Changed `space_behavior_voice_input` labels to drop "(AIDL)" since the gesture is
  now engine-selectable.

## Automated tests

Command (all tests):

```powershell
$env:JAVA_HOME='D:\Tools\jdk-21'
$env:ANDROID_HOME='D:\Android\Sdk'
.\gradlew.bat testDebugUnitTest --no-daemon --console=plain
```

Result: 34 tests, 33 passed, 1 failed:

- `AsrkbClipboardSyncStateTest`: 7/7
- `AsrkbExternalInputSessionTest`: 10/10
- `AsrkbRecordingAudioFocusControllerTest`: 6/6
- `SpeechSessionGateTest`: 4/4
- `SystemSpeechRecognizerSupportTest`: 2/2
- `StringEscapeTest`: 2/2
- `ThemeSerializationTest`: 2/3 — `version2` fails (`Migration shouldn't happen expected:<false> but was:<true>`).

**Pre-existing failure:** `ThemeSerializationTest.version2` fails identically on
unmodified tag `0.1.3-2` in a detached worktree (with the same mirror config).
`CustomThemeSerializer.kt` has `CURRENT_VERSION = "2.1"` while the test asserts a
`2.0` document does not migrate. It is unrelated to this feature and was not fixed
in this branch.

Focused run excluding the pre-existing test:

```powershell
.\gradlew.bat testDebugUnitTest \
  --tests "*SystemSpeechRecognizerSupportTest*" \
  --tests "*SpeechSessionGateTest*" \
  --tests "*Asrkb*Test*" \
  --tests "*StringEscapeTest*" \
  --no-daemon --console=plain
```

Result: `BUILD SUCCESSFUL` (31 tests).

## Build

Environment additions required in this checkout:

- Installed SDK packages: `platforms;android-36`, `build-tools;36.1.0`,
  `ndk;28.0.13004108`, `cmake;3.31.6`.
- Installed Extra CMake Modules (ECM) to `D:\Tools\ecm`; set
  `ECM_DIR=D:\Tools\ecm\share\ECM\cmake` (build-logic `FindECM.cmake` expects MSYS2
  or `ECM_DIR`).
- Installed gettext (`msgfmt`/`msgmerge`) via Scoop (`scoop install gettext`).
- Initialized nested submodules: `fcitx5/third_party/yoga`,
  `libime/src/libime/core/kenlm`, `anthy-cmake/anthy-unicode`.
- Added Aliyun Maven mirrors to `settings.gradle.kts` and
  `build-logic/settings.gradle.kts`; Maven Central returns HTTP 403 in this
  environment.
- Used `BUILD_ABI=arm64-v8a`; native debug/release builds compile only arm64-v8a.

Debug native build:

```powershell
$env:JAVA_HOME='D:\Tools\jdk-21'
$env:ANDROID_HOME='D:\Android\Sdk'
$env:BUILD_ABI='arm64-v8a'
$env:ECM_DIR='D:\Tools\ecm\share\ECM\cmake'
.\gradlew.bat assembleDebug --no-daemon --console=plain
```

Result: `BUILD SUCCESSFUL` (5m 7s; all modules, arm64-v8a).

Release build (app only):

```powershell
$env:BUILD_ABI='arm64-v8a'
$env:ECM_DIR='D:\Tools\ecm\share\ECM\cmake'
$env:SIGN_KEY_FILE='D:\Project\signing\syncclipboard-test.jks'
$env:SIGN_KEY_PWD='syncclipboard-test'
$env:SIGN_KEY_ALIAS='syncclipboard-test'
.\gradlew.bat :app:assembleRelease --no-daemon --console=plain
```

Result: `BUILD SUCCESSFUL` (2m 12s, `lintVitalRelease` passed; rebuilt after engine-reset fix).

Note: root `assembleRelease` fails at `:lib:plugin-base:verifyReleaseResources`
(missing generated `xml/plugin` and `raw/aboutlibraries`; aboutlibraries GitHub
rate limit exhausted). The app does not depend on plugin modules, so building
`:app:assembleRelease` produces the required main APK. This is a pre-existing
build-graph/environment issue, not a change from this feature.

## Artifact

- Source APK:
  `app/build/outputs/apk/release/org.fcitx.fcitx5.android-0.1.3-2-12-g27e118d-arm64-v8a-release.apk`
- Dist copy:
  `D:\Project\dist\Fcitx5-BibiKeyboard-0.1.3-2-test-arm64-v8a.apk`
- Size: 45,996,475 bytes
- SHA-256: `DEAF632D5C6FA50EBEB5F93B392C5611A603CB6F339044FE253F4360171A5E71`
- Version: `0.1.3-2-12-g27e118d` (versionCode 112), commit `27e118d287c3434e1cdd68bacf08768ed6ffca02`
- ABI: `arm64-v8a`
- `apksigner verify --print-certs`: certificate SHA-256
  `5680202e2ba174362f49f12be0fa9e1babf31677e653f7a92b90348eea07d007`
  (same as plugin test build).
- `aapt2 dump badging`:
  - `package: name='org.fcitx.fcitx5.android' versionCode='112' versionName='0.1.3-2-12-g27e118d'`
  - `minSdkVersion 23`, `targetSdkVersion 36`
  - `RECORD_AUDIO`, `VIBRATE`, `POST_NOTIFICATIONS`, external asrkb permissions, `PLUGIN` permission
  - `native-code: 'arm64-v8a'`
- `aapt2 dump xmltree AndroidManifest.xml` confirms
  `<queries><intent><action android:name="android.speech.RecognitionService"/></intent>`
  and the `org.fcitx.fcitx5.android.permission.IPC` / `permission.PLUGIN`
  declarations.

## Plugin compatibility check (static)

- Plugin package: `org.fcitx.fcitx5.android.plugin.clipboard_sync`.
- Plugin `BuildConfig.MAIN_APPLICATION_ID` / `manifestPlaceholders["mainApplicationId"]`
  = `org.fcitx.fcitx5.android`; it binds `Intent("org.fcitx.fcitx5.android.IPC")`.
- Plugin manifest requires `${mainApplicationId}.permission.IPC` and guards its
  service with `${mainApplicationId}.permission.PLUGIN`.
- Main APK package is `org.fcitx.fcitx5.android`; manifest declares both
  `org.fcitx.fcitx5.android.permission.IPC` and `...permission.PLUGIN`; both APKs
  share the test certificate SHA-256 above.
- Conclusion: package, permission, and signature match. **Actual binder
  connection and SyncClipboard sync were not exercised on a device.**

## Not yet verified on device

- `adb devices` shows no connected device.
- Android emulator cannot run: x86_64 requires hardware acceleration
  (HypervisorPlatform/AEHD missing); ARM64 image is rejected on the x86_64 host.
- Therefore the following are build/test-static only:
  - `SpeechRecognizer.isRecognitionAvailable()` on a real phone.
  - Chinese recognition quality/latency, partial/final callback ordering.
  - Microphone permission flow from the IME.
  - Real `org.fcitx.fcitx5.android.plugin.clipboard_sync` binder + sync.
  - Overlay rendering and amplitude animation.

## Manual on-device checklist

- [ ] Uninstall old Fcitx5 + plugin; install BibiKeyboard APK + plugin APK.
- [ ] Enable BibiKeyboard as IME; finish setup.
- [ ] Enable Clipboard Sync plugin; verify settings page opens and connection test succeeds.
- [ ] Set `虚拟键盘 -> 空格键长按行为 = 语音输入`; select `语音输入引擎 = 系统语音识别（SpeechRecognizer）`.
- [ ] First voice trigger prompts for microphone permission; after granting, trigger again.
- [ ] Speak; verify overlay wave appears, partial text enters composing, final text is committed.
- [ ] Long-press voice while Fcitx preedit text is active: verify preedit is committed once and partial/final are not duplicated.
- [ ] With Fcitx preedit active, trigger voice and stop with no partial/error/timeout; type the next key and verify the old preedit prefix is not duplicated and candidates reset.
- [ ] Stop by release/tap; verify overlay hides and final text arrives once.
- [ ] Press Back/hide keyboard while recording; verify mic stops and no late text is committed.
- [ ] Press Enter/send while recording; verify late result does not append after send.
- [ ] In a field that sends Enter as a key event (e.g. no enter action), stop voice and press Enter; verify a late final is not appended after Enter.
- [ ] Trigger an error (no network / no match) after partial text; verify partial is cleared and toast appears.
- [ ] Switch input fields mid-session; verify no text goes into the new field.
- [ ] Same-field `restartInput` (if reproducible) does not kill the session.
- [ ] On a device without a recognition service: verify "当前设备没有可用的系统语音识别服务" toast.
- [ ] Switch engine back to external `BiBi Keyboard / 言犀（外部 AIDL）`; verify existing path still works if the app is installed.
- [ ] Copy Chinese/emoji text on phone; verify PC receives it via the plugin.
- [ ] Copy text on PC; verify phone receives it while unlocked/locked.

## Known limitations

- System `SpeechRecognizer` depends on the device's recognition service (Google
  app or vendor recognizer); no automatic fallback to external engine.
- No language selector; uses `Locale.getDefault()`.
- No vendor/punctuation/streaming/correction features.
- No punctuation/audio-focus ducking for system engine (`asrkbDuckMediaOnRecord`
  is hidden when system engine is selected).
- Only arm64-v8a built; x86_64 emulator build not produced for BibiKeyboard.
- Existing pre-existing `ThemeSerializationTest.version2` failure remains.
- `:app:lintDebug` remains red on pre-existing baseline issues (302 errors in unrelated
  files such as `AsrkbClipboardSyncBridge.kt`, layouts, etc.); the new speech client
  previously logged LogNotTimber/StaticFieldLeak warnings, addressed in `a0761c9`.
