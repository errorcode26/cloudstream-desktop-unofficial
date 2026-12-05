# CloudStream Desktop Unofficial

[![Discord](https://img.shields.io/badge/Discord-Join%20Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/cgy9GZcdAH)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Windows%2010%2F11-0078D4?logo=windows&logoColor=white)](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases)
[![Unofficial](https://img.shields.io/badge/Status-Unofficial%20Fork-orange)](https://github.com/errorcode26/cloudstream-desktop-unofficial)

An independent, unaffiliated **Windows** desktop client fork of [CloudStream-3](https://github.com/Lagradost/CloudStream-3) (`recloudstream/cloudstream`), built with **Compose Multiplatform**, **SQLDelight**, and **MPV**, running CloudStream (`.cs3` / `.jar`), sandboxed Mihon (`.apk`), and **Stremio** addons locally without Android emulators.

> [!CAUTION]
> **ALPHA — Testers & Developers Only.** Expect breaking changes and pre-release instability. Parts of this codebase are AI-assisted. Distributed under [GPLv3](LICENSE) as-is with no warranty; see [LEGAL.md](LEGAL.md).

## Install (Windows)

Download `CloudStream-Setup-*.exe` (installer) or `CloudStream-Portable-*.zip` (portable `CloudStreamData/` folder) from [**Releases**](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases).

- **Requirements:** 64-bit Windows 10/11 · [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/)
- **Community:** [Discord Server](https://discord.gg/cgy9GZcdAH)

## Highlights

- **Sandboxed Extension Runtimes:** DEX-to-JVM translation (`dex-tools` + static ASM verification) for `.cs3` / `.jar` plugins, isolated **Windows AppContainer** worker (`CloudStream-Worker.exe`) for Mihon `.apk` extensions, and native HTTP Stremio addon support.
- **Native Playback & Shaders:** Hardware-accelerated `libmpv-2.dll` rendering inside a Win32 `HWND` with a transparent WebView2 overlay (`player_bridge.cpp`) and bundled Anime4K shaders.
- **Multi-Profile & Sync:** Isolated SQLDelight profiles with optional metadata enrichment and watch-progress sync.

## Docs

- **[CONTRIBUTING.md](CONTRIBUTING.md)** — Setup (`libmpv-2.dll`, `local.properties`), CI workflow, and Gradle build/test commands
- **[ATTRIBUTIONS.md](ATTRIBUTIONS.md)** — Upstream projects, compatibility layers, bundled assets, and UI/UX inspirations
- **[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)** — Library, font, shader, badge, and avatar artwork licenses
- **[LEGAL.md](LEGAL.md)** · **[SECURITY.md](SECURITY.md)** · **[LICENSE](LICENSE)** · **[NOTICE](NOTICE)**

## Quick Dev Start

```bash
git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
cd cloudstream-desktop-unofficial
```

Place `libmpv-2.dll` from [`shinchiro/mpv-winbuild-cmake`](https://github.com/shinchiro/mpv-winbuild-cmake/releases) at `desktop-app/appResources/windows/mpv/libmpv-2.dll` and run `.\launch.bat dev` (see [CONTRIBUTING.md](CONTRIBUTING.md)).
