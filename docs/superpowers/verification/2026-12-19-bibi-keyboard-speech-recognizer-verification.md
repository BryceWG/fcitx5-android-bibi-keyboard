# BibiKeyboard SpeechRecognizer Verification — 2026-12-19

Branch: `feat/system-speech-recognizer`
Repo: `D:\Project\fcitx5-android-bibi-keyboard`
Base: `df8e032` (tag `0.1.3-2`, `BryceWG/fcitx5-android-bibi-keyboard`)
Head: `512a5a4c` (`chore(release): v0.2.0`; release asset recorded below; this docs PR follows)

## What was built

- Added `VoiceInputEngine` preference (`voice_input_engine`) with default
  `SystemSpeechRecognizer`; the setting is shown under `虚拟键盘` (Virtual keyboard)
  when `空格键长按行为` is `语音输入`.
- Added `VoiceInputClient` facade; `BaseKeyboard`, `CommonKeyActionListener`, and
  `FcitxInputMethodService` now route through it instead of directly calling
  `AsrkbSpeechClient`.
- Added `SystemSpeechRecognizerClient` using `android.speech.SpeechRecognizer`.
  It explicitly targets BiBi Keyboard / 言犀's standard
  `com.brycewg.asrkb.api.AsrRecognitionService` (Pro → OSS) via
  `SpeechRecognizer.createSpeechRecognizer(service, component)` when the external
  app exposes it; otherwise it uses the system-default recognizer.
- Added `BibiRecognitionServiceResolver` (Pro → OSS component selection, 5 JVM
  tests) and `VoiceInputRouting` (selected-engine → fallback matrix, 8 JVM tests).
- `VoiceInputClient` now preflights availability: selected engine unavailable →
  delegate once to the other engine; both unavailable → one "no voice input engine"
  toast; missing `RECORD_AUDIO` → permission prompt without fallback. A short toast
  tells the user when delegation happens.
- Fallback to external AIDL is tracked so `onReturnKey`, `onEditorAction`,
  `onInputViewHidden`, and `onFinishInput` cancel it via the new
  `AsrkbSpeechClient.cancelHoldSession()`; external AIDL selected directly keeps its
  old behavior. `AsrkbSpeechClient.onServiceConnected` now ignores late binds after
  the session was cancelled/stopped.
- Cancellation is gated on `AsrkbSpeechClient.isVoiceSessionPending()` (recording/
  binding/awaiting final); post-final correction observation is not cancelled before
  the external hooks dispatch reports. `onStartInput` returns whether the editor
  generation changed, so same-field `restartInput` does not clear fallback state.
  A `connectionGeneration` check prevents a stale `onServiceConnected` from touching
  a newer session, and external bind/start failures now hide the overlay via `onDone`.
- Added `SpeechSessionGate` (session token) and `SystemSpeechRecognizerSupport`
  (RMS-to-amplitude and error-code mapping) with JVM tests.
- Added `android.speech.RecognitionService` to AndroidManifest `<queries>`.
- Added `onInputViewHidden` hook in `FcitxInputMethodService.onWindowHidden()` and
  `onFinishInputView()`; the system client reacts, and a fallback-owned external
  session is cancelled; a directly selected external session keeps its old behavior.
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

Result: 47 tests, 46 passed, 1 failed:

- `AsrkbClipboardSyncStateTest`: 7/7
- `AsrkbExternalInputSessionTest`: 10/10
- `AsrkbRecordingAudioFocusControllerTest`: 6/6
- `BibiRecognitionServiceResolverTest`: 5/5
- `SpeechSessionGateTest`: 4/4
- `SystemSpeechRecognizerSupportTest`: 2/2
- `StringEscapeTest`: 2/2
- `VoiceInputRoutingTest`: 8/8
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
  --tests "*VoiceInputRoutingTest*" \
  --tests "*BibiRecognitionServiceResolverTest*" \
  --no-daemon --console=plain
```

Result: `BUILD SUCCESSFUL` (44 tests).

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

Result: `BUILD SUCCESSFUL` (3m 29s, `lintVitalRelease` passed; rebuilt on the
rebased feature branch with `VERSION=0.2.0`, so the APK reports `versionName=0.2.0`).

Note: root `assembleRelease` fails at `:lib:plugin-base:verifyReleaseResources`
(missing generated `xml/plugin` and `raw/aboutlibraries`; aboutlibraries GitHub
rate limit exhausted). The app does not depend on plugin modules, so building
`:app:assembleRelease` produces the required main APK. This is a pre-existing
build-graph/environment issue, not a change from this feature.

## Artifact

- Source APK:
  `app/build/outputs/apk/release/org.fcitx.fcitx5.android-0.2.0-arm64-v8a-release.apk`
  (local dev build: 46,001,506 bytes, SHA-256
  `60F096AB9A3696C1CD9D2CA9EAF30D574BE5FDDE852DBFFEC68038BB66B58BF9`)
- Dist copy:
  `D:\Project\dist\Fcitx5-BibiKeyboard-0.2.0-test-arm64-v8a.apk`
- Release asset size: 45,999,066 bytes
- Release asset SHA-256: `5C3A54881CF297E056B1ADF7B74A733432C208F2E4405233BB03EB16DE4C6534`
- Version: `0.2.0` (versionCode 112), release commit
  `512a5a4cd4a6eff567b8bac036fae3cf7c458f48`; release APK was built by CI and
  downloaded into `dist/`.
- GitHub Release: `https://github.com/Iksutuy/fcitx5-android-bibi-keyboard/releases/tag/v0.2.0`
  (asset `Fcitx5-BibiKeyboard-0.2.0-test-arm64-v8a.apk`).
- Superseded by `v0.2.1` (SpeechRecognizer reuse fix for BiBi 4.7.1's second
  bind hang); see `2026-12-19-speech-recognizer-rebind-hang.md`.
- ABI: `arm64-v8a`
- `apksigner verify --print-certs`: certificate SHA-256
  `5680202e2ba174362f49f12be0fa9e1babf31677e653f7a92b90348eea07d007`
  (same as plugin test build).
- `aapt2 dump badging`:
  - `package: name='org.fcitx.fcitx5.android' versionCode='112' versionName='0.2.0'`
  - `minSdkVersion 23`, `targetSdkVersion 36`
  - `RECORD_AUDIO`, `VIBRATE`, `POST_NOTIFICATIONS`, external asrkb permissions, `PLUGIN` permission
  - `native-code: 'arm64-v8a'`
- `aapt2 dump xmltree AndroidManifest.xml` confirms
  `<queries><intent><action android:name="android.speech.RecognitionService"/></intent>`
  and the `org.fcitx.fcitx5.android.permission.IPC` / `permission.PLUGIN`
  declarations.

## BiBi RecognitionService targeting (investigation evidence)

- Upstream external app `BryceWG/BiBi-Keyboard` implements the standard Android
  `RecognitionService`:
  `app/src/main/java/com/brycewg/asrkb/api/AsrRecognitionService.kt`
  (`class AsrRecognitionService : RecognitionService()`), exported in
  `app/src/main/AndroidManifest.xml` with
  `<action android:name="android.speech.RecognitionService"/>` and
  `android:name=".api.AsrRecognitionService"`. Its CHANGELOG records this under
  v3.9.1 (2025-12-11); current upstream version is 4.7.1.
- The fork itself exposes no SpeechRecognizer integration point; it previously
  only consumed the external app's custom `IExternalSpeechService` AIDL. The
  standard `RecognitionService` is exposed by the BiBi app, not by the Fcitx fork.
- `SpeechRecognizer.createSpeechRecognizer(context, ComponentName)` has existed
  since API 8; our minSdk is 23. With an explicit component, BiBi does not need to
  be the system-default recognizer. The existing `<queries>` action and package
  entries are sufficient.
- `AsrRecognitionService` reads `EXTRA_PARTIAL_RESULTS`; engine/provider/language
  follow BiBi's own settings. It checks both the caller's and BiBi's
  `RECORD_AUDIO` permission and returns `ERROR_INSUFFICIENT_PERMISSIONS` if
  either is missing.
- `BibiRecognitionServiceResolver` chooses Pro
  (`com.brycewg.asrkb.pro`) → OSS (`com.brycewg.asrkb`) from
  `queryIntentServices("android.speech.RecognitionService")` and returns the
  actual `ComponentName`; `SystemSpeechRecognizerClient` passes it to
  `createSpeechRecognizer(service, component)`. If no BiBi service exists it
  uses the system-default recognizer. Pure component selection is covered by
  `BibiRecognitionServiceResolverTest`.
- The external Pro component name is inferred from the Pro package; the resolver
  queries the real service name instead of hardcoding it. **Not verified on a
  device here** (no adb device, no BiBi app installed in this environment).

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

## Repository, CI and release

- Fork: `https://github.com/Iksutuy/fcitx5-android-bibi-keyboard` (`origin`),
  upstream remote: `https://github.com/BryceWG/fcitx5-android-bibi-keyboard`.
- Repository baseline PR #1 (merged as `237cce05`): `VERSION`, `CHANGELOG.md`,
  `scripts/auto_release.py` + tests, PR title validation, unit-test CI,
  auto-release workflow, upstream-sync workflow, management docs.
- Feature PR #2 (merged as `59afbb84`): SpeechRecognizer engine + BiBi
  RecognitionService targeting + fallback routing; merge triggered Auto Release
  `v0.2.0` (signed arm64-v8a APK, GitHub Release, `docs/releases/v0.2.0.md`,
  `CHANGELOG.md`, release commit `512a5a4c`).
- Plugin fork: baseline PR #1 and feature PR #2 merged; Auto Release produced
  `v0.1.4` with `Fcitx5-SyncClipboard-0.1.4-test.apk` (5,502,859 bytes,
  SHA-256 `20585DA91AC1B007F663787B1F367B75D12F750ECF1AEB8F74DD55429A13850F`).
- Main CI runs relevant unit suites (excluding the pre-existing
  `ThemeSerializationTest.version2` baseline failure); release workflow signs
  with the same test certificate via `SIGN_KEY_*` repository secrets.

## Not yet verified on device

- `adb devices` shows no connected device.
- Android emulator cannot run: x86_64 requires hardware acceleration
  (HypervisorPlatform/AEHD missing); ARM64 image is rejected on the x86_64 host.
- Therefore the following are build/test-static only:
  - `SpeechRecognizer.isRecognitionAvailable()` on a real phone.
  - Targeting `com.brycewg.asrkb[.pro]/com.brycewg.asrkb.api.AsrRecognitionService`
    and BiBi returning partial/final results over the standard SpeechRecognizer API.
  - Chinese recognition quality/latency, partial/final callback ordering.
  - Microphone permission flow from the IME.
  - Real `org.fcitx.fcitx5.android.plugin.clipboard_sync` binder + sync.
  - Overlay rendering and amplitude animation.

## Manual on-device checklist

- [ ] Uninstall old Fcitx5 + plugin; install BibiKeyboard APK + plugin APK.
- [ ] Enable BibiKeyboard as IME; finish setup.
- [ ] Enable Clipboard Sync plugin; verify settings page opens and connection test succeeds.
- [ ] Install/update BiBi-Keyboard (≥ v3.9.1); grant RECORD_AUDIO to both the IME and BiBi; set `虚拟键盘 -> 空格键长按行为 = 语音输入`; keep default `语音输入引擎 = BiBi / 言犀（SpeechRecognizer 标准接口，优先 BiBi）`.
- [ ] Check logcat for `Targeting BiBi RecognitionService: com.brycewg.asrkb.../com.brycewg.asrkb.api.AsrRecognitionService`; speak and verify BiBi handles the recognition.
- [ ] With a BiBi build that has AIDL but no RecognitionService (old version), verify fallback to AIDL with the fallback toast.
- [ ] Without BiBi installed, verify fallback to the system-default recognizer (or AIDL if available).
- [ ] With no BiBi and no system recognizer service, verify the "no voice input engine" toast and no microphone prompt.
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
- [ ] On a device where neither BiBi's RecognitionService nor a system recognizer is available and AIDL is unavailable: verify the "没有可用的语音输入引擎" toast.
- [ ] Select external `BiBi Keyboard / 言犀（外部 AIDL）`; verify the AIDL path still works (requires BiBi's "allow external IME AIDL" toggle).
- [ ] While a fallback-owned AIDL session is active, press Enter/hide the keyboard and verify it is cancelled (no late text, no lingering recording).
- [ ] Copy Chinese/emoji text on phone; verify PC receives it via the plugin.
- [ ] Copy text on PC; verify phone receives it while unlocked/locked.

## Known limitations

- Default engine is now `SystemSpeechRecognizer`: it targets BiBi's standard
  RecognitionService when present, otherwise the system-default recognizer, and
  preflight-delegates to external AIDL when neither recognizer service is
  available. Recognition errors after the session starts do not auto-switch.
- BiBi's RecognitionService requires BiBi itself to hold RECORD_AUDIO and uses
  BiBi's configured provider/language; the IME's language tag does not override it.
- No language selector; no vendor/punctuation/streaming/correction features on the
  standard SpeechRecognizer path (those remain AIDL-only).
- No punctuation/audio-focus ducking for system engine (`asrkbDuckMediaOnRecord`
  is hidden when system engine is selected).
- Only arm64-v8a built; x86_64 emulator build not produced for BibiKeyboard.
- Existing pre-existing `ThemeSerializationTest.version2` failure remains.
- `:app:lintDebug` remains red on pre-existing baseline issues (302 errors in unrelated
  files such as `AsrkbClipboardSyncBridge.kt`, layouts, etc.); the new speech client
  previously logged LogNotTimber/StaticFieldLeak warnings, addressed in `a0761c9`.
