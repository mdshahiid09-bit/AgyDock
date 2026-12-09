# AgyDock

**AgyDock** is an open-source, native Android coding workspace (Kotlin + Jetpack Compose, Material 3) that runs the official **Antigravity CLI (`agy`)** inside a full on-device Linux environment.

## Features (v0.1.0)

- **On-Device Linux Environment (`:core-env`)**:
  - `targetSdk = 28` for direct binary execution from app-private storage on Android 10+.
  - Supports **Auto-download** (Termux arm64 bootstrap + Ubuntu 24.04 arm64 glibc rootfs), **Local Archive** (`.zip`, `.tar.gz`, `.tar.xz`), and **Minimal Bootstrap**.
  - Automatic `agy` CLI installation (`curl -fsSL https://antigravity.google/cli/install.sh | bash`), `agy --version` verification, and Diagnostics screen.
- **Official `agy` Subprocess Integration (`:core-agy`)**:
  - `AgyService` foreground service with `PARTIAL_WAKE_LOCK` and progress/completion notifications.
  - Streams `agy` NDJSON events, parses `agy models` (with fallback list) and `agy usage --json` (3-minute cache).
  - Android Keystore-backed `EncryptedSharedPreferences` for app-stored credentials.
  - Chrome Custom Tab OAuth login flow (no token extraction or private endpoints).
- **Main Workspace**:
  - **AGY Chat (`:feature-chat`)**: Multi-session chat, model switcher, slash commands (`/clear`, `/model`, `/compact`, `/help`), file/image attachments, tool-call cards, token counter, and Approve/Deny permission dialogs.
  - **Code Editor (`:feature-editor`)**: File tree, multi-tab editing, syntax highlighting, 800ms autosave, brace folding, and Git (`status`, `commit`, `push`, `pull`).
  - **Terminal (`:feature-terminal`)**: Multi-tab interactive shell, extra key bar (`Ctrl`, `Esc`, `Tab`, arrows, symbols), copy/paste, pinch-zoom, and Custom vs Termux-style UI toggle.
  - **Browser (`:feature-browser`)**: Multi-tab WebView, localhost preview, bookmarks, DevTools JS console logs, and Android DownloadManager integration.
  - **Usage (`:feature-usage`)**: 5-hour and weekly quota progress bars, reset times, model list, and signed-out prompt.
  - **Settings**: Basic MCP server management (URL or command), GitHub Releases auto-updater, terminal UI toggle, environment repair, and Exec Spike diagnostics.

## Architecture

- `:app` — Application shell, Onboarding, Bottom Navigation, Material 3 Light Theme, Settings, Auto-Updater
- `:core-env` — `ExecSpike`, `ArchiveExtractor`, `LinuxEnvironmentManager`, `EnvSetupScreen`, `DiagnosticsScreen`
- `:core-agy` — `AgyService`, `AgyCliClient`, `SecurePrefs`, `AgyModels`
- `:feature-chat`, `:feature-editor`, `:feature-terminal`, `:feature-browser`, `:feature-usage`

See [docs/REFERENCE_ANALYSIS.md](docs/REFERENCE_ANALYSIS.md) for the architectural analysis.

## Building

APKs are built via GitHub Actions (`.github/workflows/build.yml`):
- Every push to `main` runs `./gradlew testDebugUnitTest assembleDebug` and uploads the Debug APK artifact.
- Tags matching `v*` build a signed Release APK (using `RELEASE_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` secrets) and publish a GitHub Release.

## License

MIT — see [LICENSE](LICENSE).
