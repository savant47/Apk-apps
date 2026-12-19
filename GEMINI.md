# Asser TV (`savant47/Apk-apps`) — Permanent AI Session Instructions

These rules apply to **every** AI coding session working in this repository (especially from Termux, where local Gradle builds are not run).

## 1. Pre-Push Verification Check

Before pushing any Kotlin (`.kt`), XML (`.xml`), or Gradle (`.gradle.kts`) change:

1. **Balanced delimiters:** Verify braces `{}`, parentheses `()`, brackets `[]`, and string literals/templates are properly balanced in every edited file.
2. **Imports & references:** Confirm every referenced type, composable, icon, resource (`R.*`), constant, and helper function is imported and matches the exact signature in its declaration.
3. **SDK & API compatibility:** Check API usage against `app/build.gradle.kts` (`minSdk = 24`, `compileSdk = 36` with `minorApiLevel = 1`, `targetSdk = 36`, Java compatibility `VERSION_11`). Gate any API > 24 calls behind proper `Build.VERSION.SDK_INT` checks.
4. **No leaked secrets:** Never hardcode, echo, commit, or log GitHub tokens, API keys, or keystores. Rely on `git credential fill` and GitHub Actions Secrets.

## 2. Mandatory Post-Push CI Watch & Auto-Fix Loop

After **EVERY** `git push`:

1. **ALWAYS** run:
   ```bash
   bash scripts/ci_watch.sh
   ```
   - `scripts/ci_watch.sh` dynamically reads `HEAD` and `origin`, fetches the GitHub token from `git credential fill` (without printing it), polls GitHub Actions until completion, and prints either `CI_SUCCESS` (with workflow URL & release tag) or `CI_FAILURE` (with extracted Kotlin `e: file:///`, `FAILURE:`, and `What went wrong:` errors).
2. **If `bash scripts/ci_watch.sh` exits non-zero (up to 3 fix attempts):**
   - Read the exact Kotlin compiler / Gradle / workflow errors printed by `scripts/ci_watch.sh`.
   - Fix the root cause cleanly immediately.
   - Re-verify delimiters, imports, references, and SDK compatibility.
   - Commit, `git push`, and re-run `bash scripts/ci_watch.sh`.
3. **NEVER report a task as finished while CI is still failing or unverified.** Stop only after `CI_SUCCESS` is printed (or report clearly if blocked after 3 genuine fix attempts with the exact remaining error).

## 3. Permanent Project Guardrails (Asser TV)

- **Strict `+1` auto-versioning:** Never break the automatic version resolution logic in `.github/workflows/build.yml` (`Resolve Next Release Version Automatically`) or the Gradle property/env overrides (`-PversionCode`, `-PversionName`, `APP_VERSION_CODE`, `APP_VERSION_NAME`) in `app/build.gradle.kts`.
- **Deterministic APK signing:** Never remove, overwrite, or alter `debug.keystore.base64` or the `Prepare Deterministic Persistent Signing Keystore` step in `.github/workflows/build.yml`. Preserve compatibility with `ANDROID_KEYSTORE_BASE64` secret precedence so OTA updates install cleanly over existing builds without losing user data.
- **Fast in-app updater:** Preserve download throughput, streaming behavior, and APK signature verification checks in `app/src/main/java/com/example/data/AppUpdateManager.kt` and `app/src/main/java/com/example/ui/AppUpdateDialog.kt`.
- **Android TV D-pad navigation & focus:** Never break D-pad directional focus movement, focus indicators, OK/Back handling, or remote shortcuts (e.g., `app/src/main/java/com/example/tv/TvKeyHandler.kt` and TV UI screens).
- **Auto-resume behavior:** Preserve playback/state auto-resume behavior across lifecycle interruptions and stream reconnects.
- **Modular architecture:** Prefer extracting new logic, scrapers, helpers, or UI dialogs into clean modular `.kt` files under the appropriate package (`data/`, `model/`, `sports/`, `tv/`, `ui/`, `audio/`) instead of bloating existing screens.
- **Termux compatibility:** Keep helper scripts (such as `scripts/ci_watch.sh`) compatible with Termux core tools (`bash`, `curl`, `awk`, `sed`, `grep`, `git`) without requiring unavailable tools like `jq` or `python3`.
