# CloudStream Desktop Unofficial

[![Discord](https://img.shields.io/badge/Discord-Join%20Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/cgy9GZcdAH)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Windows%2010%2F11-0078D4?logo=windows&logoColor=white)](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases)
[![Unofficial](https://img.shields.io/badge/Status-Unofficial%20Fork-orange)](https://github.com/errorcode26/cloudstream-desktop-unofficial)

A dedicated, unaffiliated desktop-native fork for **Windows** of the [CloudStream-3](https://github.com/Lagradost/CloudStream-3) project (`recloudstream/cloudstream`). Built with **Compose Multiplatform**, frosted **Haze** glass surfaces, **SQLite/SQLDelight**, and native **MPV**, featuring a dual runtime architecture that runs both CloudStream extensions (`.cs3` / `.jar` inside an isolated desktop JVM without Android emulators) and native **Stremio** addons.

> [!CAUTION]
> **ALPHA — Testers & Developers Only. Not for Daily Use.**
>
> - **Frequent breaking changes:** Updates may alter storage schemas or temporarily break existing functionality.
> - **Pre-release stability:** Intended for testing and development rather than daily production use.
> - **AI-assisted codebase:** Sections are built with AI coding assistance and require critical review.
> - **No warranty or liability:** Distributed under [GPLv3](LICENSE) strictly as-is; use at your own risk. See [LEGAL.md](LEGAL.md).

---

## Install (Windows)

Download the latest release from the [**Releases Page**](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases):

| Package | Description |
| :--- | :--- |
| `CloudStream-Setup-*.exe` | Standard Windows x64 installer with auto-update support. |
| `CloudStream-Portable-*.zip` | Portable x64 build (`CloudStreamData/` stored beside the executable; no registry writes). |

**Requirements:** 64-bit Windows 10 / 11 · [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/)

**Community & Support:** [CloudStream Desktop Discord](https://discord.gg/cgy9GZcdAH)

---

## Architecture Highlights

- **Sandboxed Extension Runtime (`.cs3` / `.jar`):** Transpiles Android CloudStream extensions to JVM bytecode (`dex-tools` + static ASM checks) and isolates execution inside a low-privilege **Windows AppContainer** worker (`CloudStream-Worker.exe`) bounded by Win32 Job Object caps (`ACTIVE_PROCESS = 1`, 70% CPU, 2 GB RAM) and filesystem ACLs.
- **Native Stremio Addons:** Supports HTTP/HTTPS Stremio addon manifests directly for remote catalogs, streams, and subtitles.
- **Native Video Pipeline (`MPV` + `WebView2`):** Renders hardware-accelerated video via `libmpv-2.dll` into a native Win32 `HWND`, topped by a transparent WebView2 player overlay backed by a thin C++ JNI bridge (`desktop-app/src/main/cpp/player_bridge.cpp`).
- **Multi-Profile Storage & Media Sync:** Local profile isolation via SQLDelight/SQLite with optional metadata enrichment and list/progress tracking integrations.

### Workspace Modules

| Module | Path | Description |
| :--- | :--- | :--- |
| `:desktop-app` | `desktop-app/` | Compose Desktop UI, metadata/tracker clients, Stremio client, and MPV UI integration |
| `:plugin-runtime` | `plugin-runtime/` | DEX-to-JVM transpiler, bytecode security scanner, plugin loader, and JS engine |
| `:sandbox` | `plugin-sandbox/` | Windows AppContainer sandbox worker host and test harnesses |
| `:player-abstraction` | `player-abstraction/` | Playback interfaces, stream models, and Ktor local stream/subtitle proxy |
| `:android-stubs` | `android-stubs/` | Desktop JVM compatibility stubs for Android classes expected by extensions |
| `:common` | `common/` | Cross-module SQLDelight database (`DesktopDatabase`), settings store, and logging |
| `:library` | `android-reference/library` | Upstream CloudStream core contracts (`recloudstream/cloudstream` submodule) |

---

## Documentation & Policies

| Document | Contents |
| :--- | :--- |
| **[CONTRIBUTING.md](CONTRIBUTING.md)** | Bug reporting, PR rules, `dev` -> `main` CI workflow, `libmpv-2.dll` setup, `local.properties` keys, and Gradle build/test commands |
| **[LEGAL.md](LEGAL.md)** | Content-neutral shell statement, third-party extension/DMCA policy, metadata/tracker API disclosure, trademarks, and liability disclaimer |
| **[SECURITY.md](SECURITY.md)** | Vulnerability disclosure process and Windows AppContainer / worker isolation scope |
| **[LICENSE](LICENSE)** & **[NOTICE](NOTICE)** | Unmodified GNU General Public License v3.0 text, copyright statements, and upstream CloudStream attribution |
| **[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)** | Upstream specs, open-source runtime dependencies, and DiceBear avatar artwork licenses |

---

## Quick Developer Start

```bash
git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
cd cloudstream-desktop-unofficial
```

Download `libmpv-2.dll` from [`shinchiro/mpv-winbuild-cmake`](https://github.com/shinchiro/mpv-winbuild-cmake/releases) into `desktop-app/appResources/windows/mpv/libmpv-2.dll`, then run:

```bat
.\launch.bat dev
```

Full setup, optional `local.properties` configuration, and test/packaging commands are documented in **[CONTRIBUTING.md](CONTRIBUTING.md)**.
