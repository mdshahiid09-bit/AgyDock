# Reference Project Analysis (`antigem-2.0.8`)

> **License Note:** The reference project (`antigem-2.0.8`) is licensed under **GNU GPL v3**, whereas **AgyDock** is licensed under **MIT**. Therefore, **no source code, assets, or branding are copied** from the reference. All AgyDock code is written fresh from scratch, adopting only the proven architectural approaches.

---

## 1. Architecture Summary

The reference app (`ai.antigem`) is a Kotlin + Jetpack Compose Android application that embeds a full local Linux environment inside `context.filesDir` (`usr/` and `home/`), a Termux-derived JNI terminal emulator (`libtermux.so`), a foreground service (`AntiGemService` / `TermuxService`) with wake/Wi-Fi locks, and a Go HTTP/WebSocket daemon (`agy_ide_bridge`) that supervises `agy --hub` and other CLI agents.

Key components observed in the reference:
- **App module + native terminal module:** `:app` + `:termux-terminal-emulator` (NDK `ndkBuild` producing 16 KB page-aligned `libtermux.so` for PTY creation and terminal emulation).
- **Environment manager (`LocalEnvironmentManager`):** Downloads, verifies (SHA-256), extracts, and configures a Termux-style rootfs or minimal Termux bootstrap plus a bundled minimal glibc runtime (`glibc-min-<abi>.tar.xz`).
- **Foreground service (`AntiGemService`):** Holds `PARTIAL_WAKE_LOCK` and `WIFI_MODE_FULL_HIGH_PERF`, displays an ongoing notification, and keeps background processes and terminal sessions alive when the app is backgrounded.
- **Agent integration:** Spawns `agy` in the local environment and exposes chats, models, quotas, approvals, and CLI installation/updates.

---

## 2. How `exec` on Android 10+ Is Solved

Android 10 (API 29+) enforces W^X / `noexec` on app-private writable directories (`context.filesDir`) **for apps with `targetSdk >= 29`**.

The reference solves this cleanly for APK-only distribution by:
1. Setting `targetSdk = 28` in `app/build.gradle.kts` (while keeping `compileSdk` modern, e.g. 34/35/36, and `minSdk = 24`/`26`). Because `targetSdk` is 28, the Android OS does not apply the API 29+ `noexec` SELinux restriction on `filesDir`, allowing `ProcessBuilder` and `execve()` to execute binaries extracted into `filesDir/usr/bin` and `filesDir/home/.local/bin`.
2. Using `ProcessCompat` helpers for `Process.waitFor(timeout, unit)`, `isAlive`, and `destroyForcibly()` (safe on API 26+, which AgyDock's `minSdk = 26` guarantees natively).

### Critical Difference for AgyDock (`com.agydock.shahid.app`)
The reference app uses package ID `ai.antigem` (10 ASCII bytes), which is the exact same length as `com.termux` (10 ASCII bytes). This allows `TermuxRelocation` to patch `/data/data/com.termux` to `/data/data/ai.antigem` byte-for-byte inside ELF binaries without shifting offsets.

**AgyDock's package ID is `com.agydock.shahid.app` (22 bytes)**, so byte-for-byte in-place ELF patching of `com.termux` is impossible. Therefore, AgyDock uses:
- `targetSdk = 28` so binaries in `filesDir` and `jniLibs` execute directly.
- **`proot`** (bundled or inside `jniLibs/arm64-v8a` as a fallback/helper alongside `busybox`) to bind-mount:
  - `$FILES_DIR/usr` -> `/data/data/com.termux/files/usr` (for Termux bootstrap binaries), AND/OR
  - `$FILES_DIR/rootfs` -> `/` (for a full glibc Debian/Ubuntu arm64 rootfs),
  plus standard Android bindings (`/dev`, `/proc`, `/sys`, `/storage`).
- Bundled minimal glibc loader (`ld-linux-aarch64.so.1`) when running native Android/glibc binaries outside proot, with `unset LD_PRELOAD` so Termux's bionic `libtermux-exec.so` is never preloaded into glibc processes.

---

## 3. How the Rootfs Is Installed

1. **Sources supported:**
   - Auto-download from GitHub Releases (with SHA-256 verification and archive integrity validation).
   - Pick a local `.zip` / `.tar.*` from device storage via Storage Access Framework (`OpenDocument`).
   - Minimal Termux bootstrap fallback (`bootstrap-aarch64.zip`).
2. **Download resilience:**
   - Streams with `OkHttpClient` (generous timeouts: 30s connect, 180s read), writing to a temp file, computing SHA-256 on the fly, and updating progress state (`Downloading(bytesDownloaded, totalBytes, progressFraction, speedText)`) throttled (~120 ms for UI, ~1s for notification).
   - On failure or hash/integrity mismatch, deletes the partial temp file and surfaces a clear retryable error (including out-of-space detection).
3. **Extraction:**
   - Uses Apache Commons Compress (`ZipInputStream`, `TarArchiveInputStream`, `GzipCompressorInputStream`, `XZCompressorInputStream`).
   - Recreates symlinks using `android.system.Os.symlink(...)` (checking `SYMLINKS.txt` for Termux bootstrap zips or tar symlink entries).
   - Sets executable permissions (`chmod 0755` / `setExecutable(true, false)`) on binaries and shared libraries.
4. **Post-install setup (`agy`):**
   - Installs `curl`, `bash`, `git`, `node` (inside the rootfs) and runs the official installer:
     `curl -fsSL https://antigravity.google/cli/install.sh | bash`
   - Verifies with `agy --version` (reading stdout, ignoring Android timezone/logging noise on stderr).

---

## 4. How `agy` Is Spawned and Its Output Parsed

- **Reference approach:** The reference embeds a Go binary (`agy_ide_bridge`) that runs `agy --hub` on a local port and proxies gRPC/HTTP/WebSocket calls, plus patches the `agy` binary on certain architectures.
- **AgyDock approach (per Section 1 & 5):** AgyDock **does NOT patch `agy`**, does NOT extract OAuth tokens, and does NOT embed `agy_ide_bridge`. Instead, `AgyService` (a Kotlin foreground service) spawns the official `agy` CLI directly as a subprocess inside the Linux environment:
  - **Interactive/Streaming Chat:** `agy -p --output-format stream-json --input-format stream-json [--model <id>] [--conversation <id>] [--mode <mode>]` reading NDJSON events from stdout and writing NDJSON turns to stdin, plus handling permission/tool-approval requests in-app.
  - **Models list:** `agy models` -> tab-separated `<model_id>\t<display_name>` lines, with a hardcoded fallback list if the call fails.
  - **Usage / Quota:** `agy usage --json` -> JSON object containing `command.data.groups[].buckets[]` with `window` (`"weekly"` / `"5h"`), `remaining_fraction` (0.0–1.0), `reset_time` (ISO-8601 UTC), and `description`. Cached for 3 minutes.
  - **Authentication:** `agy` manages its own OAuth login; when `agy` emits a sign-in URL (or user triggers sign-in), AgyDock opens it in a Chrome Custom Tab and returns to the app upon completion.

---

## 5. What Works Well vs. What Looks Fragile

### Proven & Reliable
- **`targetSdk = 28`** for APK-only distribution reliably bypasses API 29+ `noexec` on `filesDir`.
- **Foreground service (`START_STICKY`) + `PARTIAL_WAKE_LOCK` + notification** keeps long-running `agy` tasks and terminal sessions alive in the background.
- **Streaming download + SHA-256 verification + temp-file cleanup** prevents half-extracted corrupted rootfs installs.
- **Ignoring `stderr` noise on `agy --version`** (e.g., `ERROR: logging before google.Init... Android local timezone`) avoids false-negative version checks.
- **Unsetting `LD_PRELOAD`** before launching glibc binaries prevents `libtermux-exec.so` (bionic) crashes.

### Fragile / Pitfalls to Avoid
- **Assuming `packageName.length == 10`:** Only works for `ai.antigem`. AgyDock (`com.agydock.shahid.app`) must use `proot` / rootfs chroot-style binding instead of in-place `com.termux` string replacement.
- **Hardcoded single rootfs URL without fallback:** If a release asset changes or GitHub rate-limits, the user needs clear retry + local zip picker + minimal bootstrap fallback.
- **Polling `agy usage` too frequently:** Can hit rate limits or spawn unnecessary processes; caching for 3 minutes and refreshing on screen open or manual pull-to-refresh is much safer.
- **Opening browser repeatedly when signed out:** Must detect signed-out state cleanly and show an in-app "Sign in with Google" prompt rather than auto-launching Custom Tabs in a loop.
