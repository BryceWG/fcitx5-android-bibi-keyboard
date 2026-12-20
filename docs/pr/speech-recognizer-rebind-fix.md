## Summary

Fixes the "first voice session works, every later press shows the overlay but
opens no microphone" bug.

Root cause confirmed from the user's logcat and read-only `dumpsys`:

- BiBi Keyboard 4.7.1 OSS (`com.brycewg.asrkb`) `AsrRecognitionService` stays
  stuck in a second bind (`binder=null`, `received=false`, `executeNesting=2`
  for 11+ minutes); the system never receives the service binder.
- The previous client called `SpeechRecognizer.destroy()` after every session,
  forcing a new bind on the next press. The second bind never completes.
- Not a signature check (BiBi only checks `RECORD_AUDIO` and its AIDL toggle);
  not an AIDL toggle issue.

Fix:

- Keep one `SpeechRecognizer` bound across sessions; reuse it when target and
  IME service are unchanged. Destroy only on target change, IME destroy, or
  start failure.
- Add a 6 s ready watchdog so a non-responsive recognizer shows
  `speech_engine_start_failed` instead of hanging silently.
- Add `Reusing SpeechRecognizer for ...` logs.

## Verification

- Relevant unit suites pass.
- `:app:assembleRelease` with `BUILD_ABI=arm64-v8a` and test signing passes
  (`VERSION=0.2.1`).
- Device verification pending: install 0.2.1 manually, reboot to clear the
  stuck BiBi service, run two voice sessions, check that the second log says
  `Reusing SpeechRecognizer` and has no second `bindService`.

Full evidence: `docs/superpowers/verification/2026-12-19-speech-recognizer-rebind-hang.md`.

## Release

- `fix` → auto-release patch **v0.2.1**.
