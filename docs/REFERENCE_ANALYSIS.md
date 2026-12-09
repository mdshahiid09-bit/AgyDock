# Reference Project Analysis (`antigem-2.0.8`)

> **License Note:** The reference project (`antigem-2.0.8`) is licensed under **GNU GPL v3**, whereas **AgyDock** is licensed under **MIT**. Therefore, **no source code, assets, or branding are copied** from the reference. All AgyDock code is written fresh from scratch, adopting only the proven architectural approaches.

---

## 1. Architecture Summary

The reference app (`ai.antigem`) is a Kotlin + Jetpack Compose Android application that embeds a full local Linux environment inside `context.filesDir` (`usr/` and `home/`), a Termux-derived JNI terminal emulator (`libtermux.so`), a foreground service (`AntiGemService`) with wake/Wi-Fi locks, and a Go HTTP/WebSocket daemon (`agy_ide_bridge`) that supervises `agy --hub`.

Key components observed in the reference:
- **App module + native terminal module:** `:app` + `:termux-terminal-emulator` (NDK `ndkBuild` producing 16 KB page-aligned `libtermux.so` for PTY creation and terminal emulation).
- **Environment manager (`LocalEnvironmentManager`):** Resolves bootstrap URLs dynamically via the GitHub Releases API (`termux/termux-packages/releases/latest`), streams downloads with OkHttp, verifies SHA-256 and archive integrity, extracts with Apache Commons Compress (`ZipInputStream`, `TarArchiveInputStream`, `XZCompressorInputStream`, `GzipCompressorInputStream`), and recreates symlinks via `Os.symlink`.
- **Crash handling (`CrashHandler` + `CrashActivity`):** Installs `Thread.setDefaultUncaughtExceptionHandler`, writes crash reports to `filesDir/crash/last_crash.txt`, and launches `CrashActivity` in a separate `:crash` process so it works even after OOM.
- **Network security (`network_security_config.xml`):** Explicitly configures trust anchors and cleartext rules instead of relying solely on manifest attributes.

---

## 2. How `exec` on Android 10+ Is Solved

Android 10 (API 29+) enforces W^X / `noexec` on app-private writable directories (`context.filesDir`) **for apps with `targetSdk >= 29`**.

The reference solves this for APK-only distribution by:
1. Setting `targetSdk = 28` in `app/build.gradle.kts` (while keeping `compileSdk` modern and `minSdk >= 24/26`).
2. Using `extractNativeLibs="true"` / `useLegacyPackaging = true` for native libraries in `nativeLibraryDir` (which Android always mounts executable with `0755` permissions on every Android version).

### Critical Difference for AgyDock (`com.agydock.shahid.app`)
The reference app uses package ID `ai.antigem` (10 ASCII bytes), matching `com.termux` (10 ASCII bytes) so `TermuxRelocation` can patch ELF binaries byte-for-byte.

**AgyDock's package ID is `com.agydock.shahid.app` (22 bytes)**, so byte-for-byte ELF patching of `com.termux` is impossible. Therefore, AgyDock:
- Keeps `targetSdk = 28` AND sets `android:extractNativeLibs="true"` + `jniLibs.useLegacyPackaging = true`.
- Bundles `libproot.so` (+ `libtalloc.so.2`, `libandroid-shmem.so` from Termux packages) and static `libbusybox.so` (from Alpine Linux `busybox-static`) in `core-env/src/main/jniLibs/arm64-v8a/` during CI builds.
- Runs an Ubuntu/Debian arm64 **glibc** rootfs under `proot` (`libproot.so -0 -r rootfs -b /dev -b /proc -b /sys -b $HOME:$HOME ...`), and binds `$PREFIX` -> `/data/data/com.termux/files/usr` when running Termux bootstrap binaries.

---

## 3. How the Rootfs Is Installed (Lessons & Bug Fix)

1. **Dynamic URL Resolution (fixing the 404 bug):**
   - Hardcoding `ubuntu-base-24.04.1-base-arm64.tar.gz` broke because Ubuntu point releases bumped to `.3`, `.4`, `.5`.
   - AgyDock resolves URLs dynamically at runtime:
     - **Ubuntu Base 24.04 / 22.04:** Fetches the official directory listing (`https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/`), selects the latest `ubuntu-base-*-base-arm64.tar.gz` by version, parses `SHA256SUMS` from the same directory, and verifies with `HEAD`.
     - **Termux Bootstrap:** Queries `https://api.github.com/repos/termux/termux-packages/releases/latest` (and `/releases` fallback) for `bootstrap-aarch64.zip`.
2. **Download Resilience:**
   - Free space check before download & extraction (~2x archive size).
   - Downloads to a `.part` file, supports **HTTP Range resume** (falling back to fresh download if server returns `200` instead of `206`), follows redirects, retries with exponential backoff, verifies SHA-256 + size, and atomically renames `.part` -> final archive.
3. **Post-Extraction Provisioning:**
   - Configures `/etc/resolv.conf`, `/etc/hosts`, `/tmp`, locale, and `HOME`.
   - Provisions `curl`, `git`, `ca-certificates`, `nodejs`, `npm`, `python3`, `build-essential`, `openssh-client`, `unzip` inside the rootfs via `apt-get`.
   - Installs `agy` via `curl -fsSL https://antigravity.google/cli/install.sh | bash` and verifies `agy --version`.

---

## 4. How `agy` Is Spawned and Its Output Parsed

- AgyDock spawns the official `agy` CLI directly inside `EnvRunner.exec(...)` / `AgyService` (no binary patching, no OAuth token extraction, no Go bridge).
- **Streaming Chat:** `agy -p --output-format stream-json --input-format stream-json` inside `AgyService` foreground service.
- **Models & Usage:** `agy models` (tab-separated, with hardcoded fallback) and `agy usage --json` (3-minute cache, defensive parsing).
- **Auth:** `agy` login URL opened in a Chrome Custom Tab with deep-link / polling return to the app.

---

## 5. Real PTY Terminal

Unlike a pipe-based `ProcessBuilder` shell (which fails for `vim`, `nano`, `htop`, `top`, and ANSI cursor control), a real terminal requires a **POSIX PTY (`forkpty` / `openpty` + `TIOCSWINSZ`)** and VT100/ANSI escape sequence parsing. AgyDock builds a clean MIT-licensed NDK CMake JNI library (`libagydock_pty.so`) for real PTY I/O + window resizing paired with an ANSI/VT100 terminal buffer & Compose view.
