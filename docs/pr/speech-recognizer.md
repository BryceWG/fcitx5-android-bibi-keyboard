## Summary

Adds a selectable Android `SpeechRecognizer` voice engine to the BibiKeyboard
Fcitx fork and makes the spacebar voice path delegate to BiBi Keyboard / 言犀's
standard `RecognitionService` when installed.

- Default engine: `BiBi / 言犀 via SpeechRecognizer (prefer BiBi)`.
  `BibiRecognitionServiceResolver` queries `android.speech.RecognitionService`
  and targets `com.brycewg.asrkb[.pro]/com.brycewg.asrkb.api.AsrRecognitionService`
  explicitly; falls back to the system-default recognizer when absent.
- Preflight routing (`VoiceInputRouting`): selected engine unavailable → delegate
  once to the other engine; both unavailable → one "no engine" toast; missing
  `RECORD_AUDIO` → permission prompt without engine fallback.
- External AIDL remains selectable for its richer features; fallback external AIDL
  is cancelled on Enter/hide/field switch/finish while a voice session is pending,
  without cancelling post-final correction observation.
- `AsrkbSpeechClient` gains `isAvailable`, `cancelHoldSession`,
  `isVoiceSessionPending`, connection-generation guards and failure overlay cleanup.
- `SystemSpeechRecognizer` keeps the engine-reset/preedit/return-key/session gate
  fixes from the earlier commits.
- Includes investigation/verification docs and 47 JVM tests (46 pass; the one
  failure is the pre-existing `ThemeSerializationTest.version2` baseline issue).

## Type of change

- `feat` (major feature; first fork release is `v0.2.0`)

## Verification

- Local: `:app:testDebugUnitTest` → 47 tests, 46 pass, 1 pre-existing baseline
  failure (`ThemeSerializationTest.version2`).
- Local: `:app:assembleRelease` with `VERSION=0.2.0` → signed `arm64-v8a` APK
  (`org.fcitx.fcitx5.android-0.2.0-arm64-v8a-release.apk`, 46,001,506 bytes,
  SHA-256 `60F096AB9A3696C1CD9D2CA9EAF30D574BE5FDDE852DBFFEC68038BB66B58BF9`).
- CI: unit suites + PR title check; Auto Release rebuilds and publishes the release.
- Device verification still pending (no adb device / BiBi app in this environment).

## Release

- Merging triggers Auto Release `v0.2.0`: updates `VERSION`/`CHANGELOG.md`/
  `docs/releases/v0.2.0.md`, builds signed APK, tags `v0.2.0`, publishes GitHub
  Release.
