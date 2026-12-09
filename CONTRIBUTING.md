# Contributing to AgyDock

Thank you for helping improve AgyDock!

## Architecture

AgyDock is organized into focused Gradle modules:

- `:app` — Application shell, onboarding, bottom navigation, Material 3 light theme, and settings
- `:core-env` — Linux environment bootstrap/rootfs installer, `proot`/shell execution, `agy` installation & diagnostics
- `:core-agy` — `AgyService` foreground service, `agy` subprocess runner, encrypted storage, MCP config
- `:feature-chat` — AGY Chat UI, streaming output, tool approval dialogs, slash commands, attachments
- `:feature-terminal` — Multi-tab terminal, extra key bar, pinch-zoom
- `:feature-editor` — Code editor with file tree, tabs, syntax highlighting, autosave, and git integration
- `:feature-browser` — Multi-tab WebView browser, DevTools console, downloads, Custom Tab auth
- `:feature-usage` — Quota dashboard, model list, account status

## Rules

1. Never commit secrets, keystores, or `google-services.json`.
2. Keep `agy` as the official CLI subprocess — do not extract OAuth tokens or call private endpoints.
3. Keep `targetSdk = 28` for APK-only binary execution compatibility.
4. Run `./gradlew testDebugUnitTest assembleDebug` (or verify via GitHub Actions) before opening a PR.
