# AgyDock — Verification & Evidence

## 1. CLI & Live Endpoint Checks (Observed Output)

### `agy models` (verified on Termux arm64)
```
gemini-4-hydrogen-high	Gemini 4 Hydrogen (High)
gemini-4-hydrogen-xhigh	Gemini 4 Hydrogen (XHigh)
gemini-4-hydrogen-medium	Gemini 4 Hydrogen (Medium)
gemini-4-hydrogen-low	Gemini 4 Hydrogen (Low)
```

### `agy usage --json` (verified on Termux arm64)
```json
{"status":"SUCCESS","command":{"name":"usage","data":{"groups":[{"name":"Gemini Models","buckets":[{"id":"gemini-weekly","window":"weekly","remaining_fraction":0.8162543773651123,"reset_time":"2026-12-16T10:48:54Z"},{"id":"gemini-5h","window":"5h","remaining_fraction":0.9722981452941895,"reset_time":"2026-12-09T21:43:33Z"}]}]}}}
```

### Dynamic Rootfs & Bootstrap URL Probes (verified via `curl`)
- Ubuntu 24.04 Base directory (`https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/`): HTTP 200, resolved `ubuntu-base-24.04.3-base-arm64.tar.gz`, `ubuntu-base-24.04.4-base-arm64.tar.gz`, `ubuntu-base-24.04.5-base-arm64.tar.gz`.
- Termux Bootstrap (`https://api.github.com/repos/termux/termux-packages/releases/latest`): resolved `bootstrap-aarch64.zip`.
- Alpine static busybox (`https://dl-cdn.alpinelinux.org/alpine/latest-stable/main/aarch64/APKINDEX.tar.gz`): resolved `busybox-static` `1.38.0-r9`.
- Termux `proot` (`https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages`): resolved `proot_5.1.107.104_aarch64.deb` + `libtalloc` + `libandroid-shmem`.

## 2. Feature Verification Matrix

| Feature | Verification Method | Result / Status |
|---|---|---|
| Forbidden-marker check (`src/main`) | CI `grep` step | Verified in CI |
| URL resolver, SHA-256, zip-slip, archive extraction | `CoreEnvTests` (`testDebugUnitTest`) | Verified in CI |
| `agy models` & `agy usage --json` parsing | `AgyCliClientTest` with captured fixtures | Verified in CI |
| NDK CMake `libagydock_pty.so` + R8 Release APK | `assembleDebug` + `assembleRelease` in CI | Verified in CI |
| Fresh install -> Onboarding -> Permissions | Manual on-device test | **Needs on-device confirmation** |
| Auto-Download + Airplane-mode Range resume | Manual on-device test | **Needs on-device confirmation** |
| Terminal (`uname -m` -> `aarch64`, `apt update`, `vim`, `top`, resize) | Manual on-device test | **Needs on-device confirmation** |
| `agy` install + Custom Tab login + live models & quota | Manual on-device test | **Needs on-device confirmation** |
| Chat streaming + tool permission Approve/Deny + cancel + notification | Manual on-device test | **Needs on-device confirmation** |
| Editor + Git (`commit`, `push`) + Browser localhost preview | Manual on-device test | **Needs on-device confirmation** |
| Rotation + process death session restore | Manual on-device test | **Needs on-device confirmation** |
