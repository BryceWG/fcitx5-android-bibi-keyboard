# Repository management — BibiKeyboard fork

## Layout and remotes

| Remote | URL | Purpose |
| --- | --- | --- |
| `origin` | `https://github.com/Iksutuy/fcitx5-android-bibi-keyboard.git` | Fork; PRs and releases target its `master` |
| `official` (fetch URL, not always stored as remote) | `https://github.com/fcitx5-android/fcitx5-android.git` | Official upstream; merged in `sync/official-*` PRs and checked by `upstream-sync.yml` |
| `upstream` | `https://github.com/BryceWG/fcitx5-android-bibi-keyboard.git` | Upstream source; never force-push, only merge forward |

Local `master` tracks `origin/master`. Feature branches are based on `master`
and pushed to `origin`; every change reaches `master` through a pull request.
The complete fork state, code map, invariants and multi-terminal handoff are in
[`FORK_KNOWLEDGE_BASE.md`](../FORK_KNOWLEDGE_BASE.md); upstream audit and conflict
rules are in [`UPSTREAM_SYNC.md`](../UPSTREAM_SYNC.md).

```powershell
git fetch origin --prune
git fetch upstream --prune
git switch -c feat/<topic> origin/master
# ... commit with Conventional Commits ...
git push -u origin feat/<topic>
gh pr create --base master --head feat/<topic> --fill
```

## Fork-only files and upstream merges

These files are maintained by the fork and are expected to be merge-friendly:

- `VERSION`, `CHANGELOG.md`, `docs/releases/` — release metadata;
- `.github/workflows/auto-release.yml`, `ci.yml`, `upstream-sync.yml`;
- `.github/pull_request_template.md`, `docs/repository-management.md`,
  `scripts/auto_release.py`, `scripts/test_auto_release.py`, `release-config.json`;
- `build-logic/convention/src/main/kotlin/ProjectExtensions.kt` — `buildVersionName`
  reads `VERSION` first, then falls back to `git describe`; this is the only
  upstream build file touched and should be kept minimal when merging upstream.

Feature code (SpeechRecognizer, routing, voice input) is additive; when upstream
changes the same speech files, resolve in a sync PR and rerun tests. Never rebase
or force-push `master`; merge `upstream/master` forward.

## Versioning and releases

- `VERSION` is the fork version (`X.Y.Z`), independent from upstream's
  `0.1.3-2` tag; the first fork release is `0.2.0`.
- `buildVersionName` uses `VERSION` first; the Android build therefore reports
  `0.2.0` (no git-describe suffix) for release builds. Local builds without a
  `VERSION` file fall back to the upstream `git describe` behavior.
- `CHANGELOG.md` follows Keep a Changelog; `docs/releases/vX.Y.Z.md` is the
  GitHub Release body.
- `scripts/auto_release.py` determines the bump from conventional commits since
  the last fork release tag (`vX.Y.Z`):
  - `feat` → minor; `fix`/`perf` → patch; breaking → major (minor while 0.x);
  - `docs`/`chore`/`ci`/`test`/`refactor`/`build` alone do not release;
  - before the first fork tag, the base is the nearest upstream tag (`0.1.3-2`)
    and the target is the version in `VERSION` (currently `0.2.0`).
- `.github/workflows/auto-release.yml` runs on push to `master`:
  1. bumps `VERSION`, `CHANGELOG.md`, and `docs/releases/vX.Y.Z.md`;
  2. builds a signed `arm64-v8a` release APK (`BUILD_ABI=arm64-v8a`);
  3. commits `chore(release): vX.Y.Z`, tags `vX.Y.Z`, pushes, and publishes a
     GitHub Release with the APK attached.
- Manual re-release of an existing version: run **Auto Release** with
  `release_version` set (for example `0.2.0`); it rebuilds and updates the tag
  and release without re-bumping.

### Required repository secrets

| Secret | Purpose |
| --- | --- |
| `SIGN_KEY_BASE64` | Base64 of the test signing keystore (`syncclipboard-test.jks`) |
| `SIGN_KEY_PWD` | Keystore/key password |
| `SIGN_KEY_ALIAS` | Key alias |
| `RELEASE_TOKEN` | GitHub token with `repo` scope; used for commits/tags/PR creation so protected-branch pushes work and sync PRs trigger CI |

The signing key is a test key (same certificate as the plugin test build), not
a production key. The release workflow fails if `SIGN_KEY_BASE64` is missing.

## CI

`.github/workflows/ci.yml` runs on PRs and pushes to `master`:

- `pr-title`: validates the Conventional Commit PR title;
- `test`: runs `python3 scripts/test_auto_release.py` and
  `./gradlew :app:testDebugUnitTest`, uploading test reports.

Upstream workflows (`pull_request.yml`, `build-arm64.yml`, `nix.yml`, `fdroid.yml`,
`publish.yml`) remain in place. `pull_request.yml` builds all modules on four OSes
and may be slow; the fork's required checks are `CI / pr-title` and `CI / test`.
The known pre-existing `ThemeSerializationTest.version2` failure is documented in
the SpeechRecognizer verification doc and is not fixed by this fork.

## Upstream sync

`.github/workflows/upstream-sync.yml` checks weekly (Monday 03:00 UTC) and on
manual dispatch. When `upstream/master` is ahead, it creates/updates
`chore/sync-upstream-YYYYMMDD` and opens a PR `chore: sync upstream master`.
Resolve conflicts locally with a merge (never rebase/force-push `master`):

```powershell
git fetch upstream
git switch -c chore/sync-upstream-$(Get-Date -Format yyyyMMdd) origin/master
git merge upstream/master
# resolve; preserve fork-only files and re-run unit tests
git push -u origin HEAD
gh pr create --base master --fill
```

## GitHub access

The current session uses the `gh` CLI (authenticated as `Iksutuy`). The DSH
`@deepseek-ai/dsh-mcp-client` package is installed but no GitHub MCP server is
configured in the profile; to switch to MCP later, add an `mcp-github` entry to
`.dsh/profiles/desktop/cordis.patch.yml` with a token and restart DSH.

## Local verification before pushing

```powershell
python scripts/test_auto_release.py
$env:JAVA_HOME='D:\Tools\jdk-21'; $env:ANDROID_HOME='D:\Android\Sdk'
.\gradlew.bat :app:testDebugUnitTest --no-daemon --console=plain
python scripts/auto_release.py --dry-run
```
