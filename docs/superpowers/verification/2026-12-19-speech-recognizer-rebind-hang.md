# SpeechRecognizer second-session hang — 2026-12-19

Device: Xiaomi / HyperOS phone, BiBi Keyboard **4.7.1** OSS
(`com.brycewg.asrkb`), Fcitx BibiKeyboard fork **0.2.0** (test signature),
default engine `SystemSpeechRecognizer` (BiBi RecognitionService).

## Symptom

- First long-press voice works (waveform, mic privacy indicator, text).
- Every later long-press shows the voice overlay but **no waveform**, **no
  microphone privacy indicator**, **no toast**, and **no result**.
- Opening BiBi Keyboard first, force-stopping either app, or toggling BiBi's
  AIDL setting does not recover it. BiBi's own voice input still works.
- Selecting the external AIDL engine also fails while the RecognitionService
  binding is stuck.

## Evidence

User-provided logcat (`D:\Project\voice-bug.log`; only failed attempts):

```
23:44:11.502 I/[main] (32101): Targeting BiBi RecognitionService: com.brycewg.asrkb/.api.AsrRecognitionService
23:44:11.504 I/SpeechRecognitionManagerServiceImpl(4568): Client 10362 has opened 19 sessions
23:44:11.506 I/vendor.qti.hardware.servicetrackeraidl-service(2206): bindService is called for service : com.brycewg.asrkb/.api.AsrRecognitionService and for client system
23:44:11.508 D/ActivityManager(4568): Logging bindService for com.brycewg.asrkb, stopped=false, firstLaunch=false
23:44:14.714 I/[main] (32101): Targeting BiBi RecognitionService: com.brycewg.asrkb/.api.AsrRecognitionService
23:44:14.714 I/SpeechRecognitionManagerServiceImpl(4568): Client 10362 has opened 20 sessions
```

- No BiBi `AsrRecognitionSvc` log, no audio/mic recording event, no
  `onReadyForSpeech`, no `onError`, no Toast.
- No second `bindService`: the second session reused the first connection.

Read-only `adb shell dumpsys activity services` (with explicit user consent):

```
* ServiceRecord{7b36096 u0 com.brycewg.asrkb/.api.AsrRecognitionService c:android}
    createTime=-11m9s640ms
    executeNesting=2 executeFg=true executingStart=-11m9s639ms
    Bindings:
    * IntentBindRecord{8ca9c3 CREATE}:
      binder=null
      requested=true received=false hasBound=true doRebind=false
      * Client AppBindRecord{... system}
```

For comparison, healthy bound services on the same device show
`binder=BinderProxy@... requested=true received=true hasBound=true` and no
active `executeNesting`. BiBi's `AsrRecognitionService` has been stuck in
service creation/`onBind` for 11+ minutes; the system never receives its
binder, so `SpeechRecognizer` can never deliver `onReadyForSpeech`.

`adb shell pm list packages` / `dumpsys package com.brycewg.asrkb`: only
`com.brycewg.asrkb`, versionName 4.7.1, enabled, not stopped; process PID 9477
was alive. BiBi's own voice input works, so this is not BiBi's microphone
permission, engine availability, or the IME signature.

## Root cause

- The previous client called `SpeechRecognizer.destroy()` at the end of every
  session (on final result, error, stop timeout, field switch, etc.). The next
  press created a new `SpeechRecognizer`, making the system bind BiBi's
  `RecognitionService` again.
- On BiBi 4.7.1, that second bind leaves the service record stuck in
  `executeNesting=2` with `binder=null` / `received=false`. The service never
  provides a binder or callbacks, so the next session remains silent until the
  connection is cleared (reboot / app-process cleanup).
- This is not a signature check: BiBi's `AsrRecognitionService` and
  `ExternalSpeechService` only check `RECORD_AUDIO` and
  `prefs.externalAidlEnabled`; the IME signature is irrelevant. AIDL also
  fails in the stuck state because the same BiBi process is not serving new
  external bindings.

## Fix (0.2.1)

- `SystemSpeechRecognizerClient` keeps one `SpeechRecognizer` bound across
  sessions and reuses it when the target (BiBi component or system default) and
  IME service are unchanged. `destroy()` is only called when the target
  changes, the IME service is destroyed, or `createSpeechRecognizer`/start
  throws.
- Subsequent sessions call `setRecognitionListener` + `startListening` on the
  already-bound recognizer; no second `bindService` to BiBi.
- Added a 6 s ready watchdog: if `onReadyForSpeech`/`onBeginningOfSpeech` never
  arrives, the session is cancelled and `speech_engine_start_failed` is shown
  instead of hanging silently.
- Added logs: `Reusing SpeechRecognizer for ...`, in addition to
  `Targeting BiBi RecognitionService: ...`.

## Verification

- `:app:testDebugUnitTest` relevant suites pass on the branch.
- `:app:assembleRelease` with `BUILD_ABI=arm64-v8a` and the test signing key
  passes (local build `0.2.1`, same `VERSION` as the release).
- PR #5 merged (`f72b1d59`); CI passed (`CI / pr-title`, `CI / test`); Auto
  Release published `v0.2.1` (release commit `bcaec71c`):
  - `Fcitx5-BibiKeyboard-0.2.1-test-arm64-v8a.apk` (45,999,245 bytes,
    SHA-256 `042AB66EBEF89A71C699E98943C1D15D9FBA0C7C2FA1F4837A134C4188CEDEAD`)
    downloaded to `dist/`.
  - Local dev build before release: 46,001,687 bytes, SHA-256
    `8CC5C2132844287E8260213316CD0864786C3B446EEF23FD88AC84C0BE6B917F`.
- Device verification pending: user must install the 0.2.1 APK manually (no
  adb install without explicit consent), reboot once to clear the stuck BiBi
  service record, then run two consecutive voice sessions. Expected log lines:
  first `Targeting BiBi RecognitionService` + `bindService`, second
  `Reusing SpeechRecognizer for ...` and **no second bindService**.
- After the test, a read-only `dumpsys activity services` can confirm the
  `AsrRecognitionService` record has a `binder=BinderProxy` and no stuck
  `executeNesting`.
