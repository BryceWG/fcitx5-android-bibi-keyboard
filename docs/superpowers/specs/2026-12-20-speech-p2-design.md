# Fcitx 0.2.3 Speech/AIDL P2 hardening — Design

## Intent

Preserve the verified BiBi 4.7.1-sui.2 + Fcitx 0.2.2 voice path while preventing latent races that can lose/deliver stale speech results, leave a pending AIDL bind blocking future presses, or let the non-active engine's holding state block the active one.

## Goals

- Cancel and drain a superseded SpeechRecognizer session before installing a new listener on the reused recognizer.
- Avoid cancel-generated `ERROR_CLIENT` reaching a new session; fail closed if the remote old session has not reached a terminal callback within 250ms.
- Cancel appropriate framework errors while retaining the recognizer to avoid BiBi's known second-bind hang.
- Time out AIDL binds that never connect after 5 seconds, and cancel pending binds on release/editor lifecycle.
- Make holding reflect only the active engine, with OR fallback while engine is unknown.
- Cancel a pending primary AIDL bind when a different engine is selected or the input view is hidden; reject stale AIDL partial/final callbacks by session/editor generation before composing or committing.

## Non-goals

No AIDL protocol change, BiBi change, engine preference change, or per-error SpeechRecognizer recreation. The 5-second timeout does not interrupt a synchronous `startPcmSession` Binder call already blocking main. No user/device state changes.

## Approach considered

1. Destroy/recreate SpeechRecognizer on every preempt/error: rejected because BiBi 4.7.1 second bind hung; Fcitx 0.2.1 fixed this by reuse.
2. Cancel, replace listener, and immediately start again: rejected because queued terminal/cancel callbacks can be delivered to the new listener.
3. Reuse with tokenized drain, wait for old terminal, 250ms fail-closed fallback; chosen. If timer expires without terminal, end the new press instead of starting over a possibly active server session. This trades one failed press during a stalled service for avoiding stale results and `ERROR_RECOGNIZER_BUSY` loops.

## Architecture

Pure policy/state helpers (`SpeechPreemptGate`, `AidlVoiceStartGate`, cancel/error and engine-holding helpers) own deterministic state rules and are JVM-testable. Existing Android clients remain responsible for framework callbacks, Binder transactions, overlay/toast and editor lifecycle. AIDL start timeout applies only while connection/session is pending.

## Constraints

- Reuse the SpeechRecognizer instance when the target/IME owner is unchanged.
- Exclude `ERROR_CLIENT` from automatic cancel; it may be a delayed cancel result.
- Keep the existing muted-audio AIDL fallback.
- CI-built Fcitx APK only in dist; local native builds previously crashed due to binary mismatch.

## Success checks

Pure transition tests cover drain terminals, timeout fail-closed, token invalidation, AIDL pending timeout and per-engine holding. Existing targeted unit-test subset and compile pass. Manual/device verification is required for framework callback ordering and binding lifecycle; do not claim pass until confirmed.
