## Summary

<!-- What changed and why. Link the related report/issue if any. -->

## Type of change

- [ ] `feat` — new capability (minor bump)
- [ ] `fix` / `perf` — bug fix (patch bump)
- [ ] `BREAKING CHANGE` — incompatible change (major, or minor while 0.x)
- [ ] `docs` / `chore` / `ci` — no release by itself

## Verification

- [ ] `python3 scripts/test_auto_release.py` passes
- [ ] `./gradlew :app:testDebugUnitTest` passes (existing baseline failure noted)
- [ ] `./gradlew :app:assembleRelease` passes with `BUILD_ABI=arm64-v8a`
- [ ] Device verification notes (if applicable; voice/overlay tests require a phone)

## Release

- [ ] PR title uses Conventional Commits (`fix:`, `feat(scope):`, etc.)
- [ ] `VERSION` / `CHANGELOG.md` were reviewed; auto-release updates them and `docs/releases/` on merge when a bump-worthy commit is present
- [ ] Fork-only files (`VERSION`, `CHANGELOG.md`, release workflows) remain compatible with upstream sync
