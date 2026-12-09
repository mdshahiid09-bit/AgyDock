# AgyDock

**AgyDock** is a native Android app (Kotlin + Jetpack Compose, Material 3) that lets you code from your phone with the official **Antigravity CLI (`agy`)** running inside a full on-device Linux environment.

> ⚠️ **Work in progress** — built in small verifiable steps via GitHub Actions.

## Modules

- `:app` — App entry point, onboarding, navigation, settings
- `:core-env` — Linux environment installer, shell/proot runner, `agy` setup & diagnostics
- `:core-agy` — `AgyService` foreground service, `agy` subprocess integration, Keystore-encrypted prefs, MCP config
- `:feature-chat` — AGY Chat with streaming output, tool approvals, slash commands, attachments
- `:feature-terminal` — Multi-tab terminal with extra keys, copy/paste, pinch-zoom
- `:feature-editor` — Code editor with file tree, syntax highlighting, autosave, folding, and Git
- `:feature-browser` — Multi-tab browser with DevTools console, downloads, localhost preview
- `:feature-usage` — 5-hour & weekly quota dashboard, model list, account status

## License

MIT — see [LICENSE](LICENSE).
