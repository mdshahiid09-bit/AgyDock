# AgyDock — Gap List & Audit (Current vs. Production Spec)

Audit of the current codebase before fixing and completing all features:

## 1. Critical Bugs & Stubs in Current Code

| Area | Current State | Required Fix |
|---|---|---|
| **Ubuntu Rootfs URL** (`LinuxEnvironmentManager.kt`) | Hardcoded `ubuntu-base-24.04.1-base-arm64.tar.gz` -> **HTTP 404** | Dynamic URL resolver (scrape Ubuntu `cdimage` dir + `SHA256SUMS`, GitHub Releases API for Termux bootstrap, fallback mirrors, `HEAD` check) |
| **Download Resume & Integrity** | No `.part` file, no HTTP `Range` resume, no SHA-256 check, no free-space check, no retry backoff | Check 2x free space, `.part` file + `Range` resume, retry with backoff, SHA-256 verification, atomic rename |
| **proot & busybox native libs** | `EnvPaths.prootBinary()` looks for `libproot.so` / `libbusybox.so` in `nativeLibraryDir`, but **none are packaged** | Fetch Termux `proot` (+ `libtalloc.so.2`, `libandroid-shmem.so`) & Alpine `busybox-static` into `core-env/src/main/jniLibs/arm64-v8a/` in CI; enable `extractNativeLibs="true"` and `useLegacyPackaging = true` |
| **Rootfs Provisioning** | Only writes `resolv.conf`; does not write `/etc/hosts`, `/tmp`, locale, or run `apt update` + `curl git ca-certificates nodejs npm python3 build-essential openssh-client unzip` | Add full rootfs configuration + resumable/idempotent provisioning step with live progress |
| **Command Runner (`EnvRunner`)** | `LinuxEnvironmentManager.executeCommand` runs `/bin/sh -c` without `LD_LIBRARY_PATH` for `libproot.so` or Termux `/data/data/com.termux` bind mount | Unified `EnvRunner.exec(cmd, cwd, env)` supporting `proot` rootfs, Termux prefix bind mount, process cleanup, and cancellation |
| **Diagnostics Screen** | Missing free space, Android version, DNS test, last 200 log lines, and "Copy Report" button | Add all required diagnostics + Copy Report + Repair/Reinstall/Reset buttons |

## 2. Terminal (`:feature-terminal`)

| Feature | Current State | Required Fix |
|---|---|---|
| **PTY** | Uses `ProcessBuilder("sh", "-i")` with plain pipes (no PTY, `isatty() == false`, no `vim`/`nano`/`htop`, no resize) | Real NDK JNI `forkpty` (`libagydock_pty.so`) with `TIOCSWINSZ` resize on rotation/keyboard |
| **ANSI / VT100** | Plain line list (`LazyColumn` of raw text) | Full ANSI/VT100 screen buffer (colors, cursor movement, alt screen, scrollback) |
| **Extra keys & controls** | Missing `Alt`, `-`, font size setting, volume-key Ctrl/Fn shortcuts | Add `Alt`, `-`, font size setting, volume-key Ctrl/Fn shortcuts, opens inside rootfs in active project dir |

## 3. AGY Integration (`:core-agy` & `:feature-chat`)

| Feature | Current State | Required Fix |
|---|---|---|
| **Session Persistence** | `ChatSessionSummary` is in-memory only; lost on process death; `AgyService` doesn't restore sessions | Persist chat sessions & messages to disk (`filesDir/chats/`) and restore on restart/rotation |
| **Chat UI** | Plain text rendering, no markdown/code block copy button, no session rename/delete | Markdown + fenced code blocks with Copy button, persistent multi-chat history, stdin support |
| **Login Flow** | `runLoginFlow` starts `/login` and opens Custom Tab, no deep-link return or polling fallback | Add deep link / intent filter + auth status polling to auto-return to app without browser loop |

## 4. Editor & Git (`:feature-editor`)

| Feature | Current State | Required Fix |
|---|---|---|
| **Editor** | No search/replace, no undo/redo, no large-file guard (`readText()` OOM risk) | Add search/replace bar, undo/redo history stack, large-file (>2 MB) warning/truncation guard |
| **Git** | Only `status`, `add/commit`, `pull`, `push`; no `init`, `diff`, `clone`, no Keystore PAT/SSH credentials | Add `init`, `diff`, `clone`, and Keystore-encrypted GitHub PAT / SSH key helper |

## 5. Browser (`:feature-browser`)

| Feature | Current State | Required Fix |
|---|---|---|
| **Browser** | Single `WebView` shared across tabs (reloads on switch), no browsing history | Per-tab `WebView` state or proper history stack, browsing history list, localhost dev server quick-detect |

## 6. Settings, Projects, Security & Production Hardening (`:app`)

| Feature | Current State | Required Fix |
|---|---|---|
| **MCP** | No enable/disable toggle or connection test | Add enable/disable toggle, test connection button, and config sync |
| **Projects** | Onboarding creates a folder name only | Full Projects manager: create, open, import `.zip`, export `.zip` (app & shared storage) |
| **Settings** | Missing clear data, export/import settings, crash log viewer, verbose log toggle | Add all missing Settings items + in-app Log & Crash viewer |
| **Security & Stability** | `usesCleartextTraffic="true"` globally; no `network_security_config.xml`; no `CrashHandler` | Add `network_security_config.xml` (cleartext localhost/LAN only), global `CrashHandler` + `:crash` process, lock down exported components |
| **CI & Tests** | Runs `testDebugUnitTest` + `assembleDebug`; no `lint`, no SHA-256 on release, no Gradle cache, no `CoreEnv` unit tests | Add unit tests for URL resolver, checksum, archive extraction (symlinks + zip-slip), `lintDebug`, Gradle cache, `SHA256SUMS` on release |
