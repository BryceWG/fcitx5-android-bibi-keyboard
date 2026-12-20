# Task 4 report — active-engine holding and AIDL route cleanup

## Status

Implemented Task 4 on branch `fix/speech-p2`. No subagents were dispatched. No wire protocol, version, dist, or device files were changed.

## Commit

`0dddf3ea` — `fix(speech): clean engine routes and guard AIDL callbacks`

Commit contains the six allowed Kotlin files: `VoiceInputClient.kt`, `VoiceInputRouting.kt`, `AidlVoiceStartGate.kt`, `AsrkbSpeechClient.kt`, `VoiceInputRoutingTest.kt`, and `AidlVoiceStartGateTest.kt`. The pre-existing modified plan/spec files were deliberately not staged or included.

## Changes

- `VoiceInputClient.isHolding()` now delegates to `VoiceInputRouting.isHoldingForEngine`, preserving the Task 1 full table semantics.
- Route cleanup now cancels a pending primary ExternalAsrkb bind when the newly selected route is another engine (including no available route), before routing/holding checks. It only clears the active route marker when `cancelPendingBindIfAny()` reports that a pending bind was actually cancelled; established sessions are not unbound by route cleanup.
- Existing sticky AIDL fallback and `startAidlFallbackSession` behavior are retained.
- Input-view-hidden lifecycle is forwarded to the primary AIDL client. `AsrkbSpeechClient.onInputViewHidden()` cancels pending/active voice recording only when `isVoiceSessionPending()` (`holding || awaitingResult`) is true, leaving post-final correction observation alone.
- Partial/final Binder callbacks capture session id, connection generation, editor generation, remote binder, and input-connection identity. They validate callback session/editor ownership before scheduling and again inside the lifecycle coroutine before composing/committing.
- Added pure tests for pending-primary route cancellation decisions, callback stale sid/editor/connection rejection, and voice-pending vs post-final observation state.

## Verification

Fresh final command:

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --tests '*Asrkb*Test*' --tests '*Speech*Test*' --tests '*VoiceInputRoutingTest*' --tests '*BibiRecognitionServiceResolverTest*' --tests '*StringEscapeTest*' --tests '*AidlVoiceStartGateTest*'
```

Result: `BUILD SUCCESSFUL` (Gradle 9.6.1 / JDK 21). The matching XML results contain 64 tests total, zero failures/errors; this includes 5 `AidlVoiceStartGateTest` and 10 `VoiceInputRoutingTest` cases. `git diff --check` passed before commit.

## Concerns / residuals

- No device or Android service/Binder callback harness was run; actual external service timing still needs manual/device verification.
- Synchronous `startPcmSession` Binder blocking remains the Task 3 documented limitation.
- Repository working tree still has pre-existing modifications to the Task plan and spec; they were left untouched and uncommitted by this Task 4 commit.

## Follow-up findings

Addressed the two follow-up findings without changing the AIDL wire protocol:

- Route cleanup now receives the resolved route's primary engine directly. A null route therefore reaches `shouldCancelPendingPrimaryExternalBind` as `null`, cancels a pending primary ExternalAsrkb bind, and clears the active marker only when the bind was actually cancelled. Added the null-route row to `pendingPrimaryExternalBindIsCancelledWhenRouteChangesOrDisappears`.
- `CB_onError` now reads and checks its callback session ID, and verifies the captured connection, connection generation, editor generation, service, remote binder, and input-connection identity both before posting and in the lifecycle coroutine. A stale callback exits without toast, overlay dismissal, or unbind. The pure `staleErrorCallbackMustNotActOnCurrentSessionOwner` test covers mismatched SID, connection generation, editor generation, connection, service, and input connection.
- The partial/final ownership predicate also now checks the captured `ServiceConnection` identity, matching its connection/editor guards through the lifecycle coroutine.

### Follow-up RED/GREEN evidence

- **RED, null route:** `:app:testDebugUnitTest --tests '*VoiceInputRoutingTest.pendingPrimaryExternalBindIsCancelledWhenRouteChangesOrDisappears'` failed at the null-route table row before the route cleanup fix.
- **RED, stale error:** the new `staleErrorCallbackMustNotActOnCurrentSessionOwner` test could not compile before its pure predicate existed (`Unresolved reference 'isCurrentErrorCallback'`).
- **GREEN, focused final verification:** `:app:compileDebugKotlin :app:testDebugUnitTest --tests '*VoiceInputRoutingTest' --tests '*AidlVoiceStartGateTest'` completed with `BUILD SUCCESSFUL` (114 actionable tasks, 8 executed, 106 up-to-date). This run includes the null-route policy and stale error-owner cases.
- **Final Task 4 verification:** `:app:compileDebugKotlin :app:testDebugUnitTest --tests '*Asrkb*Test*' --tests '*Speech*Test*' --tests '*VoiceInputRoutingTest*' --tests '*BibiRecognitionServiceResolverTest*' --tests '*StringEscapeTest*' --tests '*AidlVoiceStartGateTest*'` completed with `BUILD SUCCESSFUL`; the resulting XML reports 65 tests, 0 failures, and 0 errors.
- `git diff --check` passed for the source/test patch. The two plan/spec working-tree modifications remain untouched. No device, version, dist, or wire-protocol changes were made.

The follow-up fix and this report are included in the Task 4 follow-up commit.
