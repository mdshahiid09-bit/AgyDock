# AgyDock — Source Audit (`src/main`)

Audit of every feature in `src/main` traced from UI -> ViewModel/State -> Data Source, plus `grep` for forbidden markers (`mock`, `fake`, `dummy`, `demo`, `sample`, `stub`, `placeholder`, `lorem`, `TODO`, `FIXME`, `not implemented`, `simulate`, `Thread.sleep`, `Random`).

## `grep` Findings in `src/main`
- `AgyDefaults.fallbackModels` in `AgyModels.kt`, `AgyCliClient.kt`, `OnboardingFlow.kt`, `ChatScreen.kt`, `UsageScreen.kt`: **Silent fallback** — did not visibly label `"offline fallback"` in the UI when `agy models` was unavailable. **(Fixing in Step B4)**
- `placeholder = { Text(...) }` in `ChatScreen.kt`, `EditorScreen.kt`, `TerminalScreen.kt`: Compose `OutlinedTextField` hint parameter (false positive).
- `delay(...)` in `ResumableDownloader.kt` (retry backoff) and `EditorScreen.kt` (800ms autosave debounce): legitimate async timing, not simulated work.
- Zero occurrences of `TODO`, `FIXME`, `mock`, `fake`, `dummy`, `lorem`, `not implemented`, `Thread.sleep`, or `Random` in `src/main`.

## Feature-by-Feature Audit Table

| Feature | File(s) | Currently fake? | What the real source must be | Status |
|---|---|---|---|---|
| **Linux env download/extract** | `RootfsUrlResolver.kt`, `ResumableDownloader.kt`, `ArchiveExtractor.kt`, `LinuxEnvironmentManager.kt` | No (previously had hardcoded 404 URL, now replaced) | Dynamic Ubuntu `cdimage` + `SHA256SUMS` & GitHub Releases API, HEAD check, `.part` Range resume, Apache Commons Compress extraction | Real (needs on-device confirmation) |
| **proot execution** | `EnvRunner.kt`, `EnvPaths.kt`, `.github/workflows/build.yml` | No | Termux `proot` (`libproot.so`, `libtalloc.so.2`, `libandroid-shmem.so`) + Alpine `libbusybox.so` in `jniLibs/arm64-v8a` | Real (needs on-device confirmation) |
| **Terminal** | `agydock_pty.c`, `PtyBridge.kt`, `AnsiScreenBuffer.kt`, `TerminalScreen.kt` | No (previously `ProcessBuilder` pipes, now real NDK `forkpty`) | NDK CMake `forkpty` (`libagydock_pty.so`), `TIOCSWINSZ` resize, VT100/ANSI buffer, multi-tab | Real (needs on-device confirmation) |
| **agy install** | `LinuxEnvironmentManager.kt` | No | `curl -fsSL https://antigravity.google/cli/install.sh \| bash` inside rootfs + `agy --version` | Real (needs on-device confirmation) |
| **agy login** | `AgyCliClient.kt`, `OnboardingFlow.kt`, `MainActivity.kt` | Partial (no auth-state recheck on Custom Tab return) | `agy` sign-in URL -> Chrome Custom Tab -> `agydock://auth-callback` / resume re-check | Hardening in B4 |
| **agy models** | `AgyCliClient.kt`, `ChatScreen.kt`, `UsageScreen.kt`, `OnboardingFlow.kt` | Partial (silent fallback) | `agy models` subprocess; offline fallback must be visibly labelled `"Offline fallback"` | Fixing in B4 |
| **agy usage / quota** | `AgyCliClient.kt`, `UsageScreen.kt` | No | `agy usage --json` subprocess, 3-min cache, defensive JSON parsing | Real (verified against live fixture) |
| **Chat** | `AgyService.kt`, `ChatSessionStore.kt`, `ChatScreen.kt` | No | `agy -p --output-format stream-json` subprocess, stdin forwarding, disk-persisted sessions | Real (needs on-device confirmation) |
| **Permissions dialogs** | `AgyService.kt`, `ChatScreen.kt` | No | `permission_request` NDJSON events -> Approve/Deny dialog -> `permission_response` on stdin | Real (needs on-device confirmation) |
| **Editor & File tree** | `EditorScreen.kt` | No | Direct `java.io.File` I/O on `projectsDir`, syntax highlighting, autosave, undo/redo, find/replace, brace folding | Real (needs on-device confirmation) |
| **Git** | `EditorScreen.kt`, `SecurePrefs.kt` | No | `EnvRunner.exec("git ...")` inside rootfs + Keystore-encrypted GitHub PAT | Real (needs on-device confirmation) |
| **Browser** | `BrowserScreen.kt`, `CustomTabHelper.kt` | No | Per-tab Android `WebView`, bookmarks, history, DownloadManager, JS console DevTools | Real (needs on-device confirmation) |
| **MCP** | `AgyCliClient.kt`, `SettingsScreen.kt` | No | `agy mcp list/add/remove/enable/disable` + HTTP/command reachability test | Real (needs on-device confirmation) |
| **Projects** | `SettingsScreen.kt`, `OnboardingFlow.kt` | No | Real directory creation, ZIP import/export via SAF | Real (needs on-device confirmation) |
| **Settings** | `SettingsScreen.kt` | Partial (missing dedicated in-app Log Viewer button) | All toggles persist to `SharedPreferences` / `SecurePrefs`; add App Logs viewer | Fixing in B9 |
| **Auto-update** | `AppUpdater.kt`, `SettingsScreen.kt` | Partial (missing SHA-256 verification of downloaded APK) | GitHub Releases API + `SHA256SUMS.txt` verification + `FileProvider` install | Fixing in B8 |
| **Notifications & Background service** | `AgyService.kt` | No | `START_STICKY` foreground service, `PARTIAL_WAKE_LOCK`, progress & completion notifications | Real (needs on-device confirmation) |
| **Crash handler** | `CrashHandler.kt`, `CrashActivity.kt` | No | `:crash` process handler writing `filesDir/crash/last_crash.txt` | Real (needs on-device confirmation) |
