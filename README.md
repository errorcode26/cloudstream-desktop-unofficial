# CloudStream Desktop Unofficial

[![Discord](https://img.shields.io/badge/Discord-Join%20Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/cgy9GZcdAH)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Windows%2010%2F11-0078D4?logo=windows&logoColor=white)](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases)
[![Unofficial](https://img.shields.io/badge/Status-Experimental%20Alpha-orange)](https://github.com/errorcode26/cloudstream-desktop-unofficial)

An independent, unaffiliated **Windows** desktop client fork of [CloudStream-3](https://github.com/Lagradost/CloudStream-3) (`recloudstream/cloudstream`), built with **Compose Multiplatform**, **SQLDelight**, and **MPV**, running sandboxed CloudStream (`.cs3` / `.jar`), sandboxed Mihon (`.apk` / `.jar`), and HTTP/JSON **Stremio** addons locally without Android emulators.

> [!CAUTION]
> **EXPERIMENTAL / ALPHA — Testers & Developers Only.** This repository is under active development — expect breaking changes, incomplete UI/UX, and pre-release instability. Features such as Mihon extension compatibility and Stremio addon support are experimental. Parts of this codebase are AI-assisted. Distributed under [GPLv3](LICENSE) as-is with no warranty; see [LEGAL.md](LEGAL.md).

## Install (Windows)

Download `CloudStream-Setup-*.exe` (installer) or `CloudStream-Portable-*.zip` (portable `CloudStreamData/` folder) from [**Releases**](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases).

- **Requirements:** 64-bit Windows 10/11 · [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/)
- **Community:** [Discord Server](https://discord.gg/cgy9GZcdAH)

## Highlights

- **Sandboxed Extension Runtimes:** Both CloudStream (`.cs3` / `.jar` via DEX-to-JVM translation and ASM bytecode transforms) and Mihon (`.apk` / `.jar` via Android compatibility layer, experimental) run out-of-process in isolated **Windows AppContainer** workers (`CloudStream-Worker.exe`) with Win32 Job Object and ACL boundaries, alongside in-process HTTP/JSON **Stremio** addon support (experimental).
- **Native Playback, Subtitles & Manga:** Hardware-accelerated `libmpv-2.dll` rendering inside a Win32 `HWND` with a transparent WebView2 overlay (`player_bridge.cpp`), bundled Anime4K shaders, title-assisted online subtitle search, and an integrated desktop Manga reader.
- **Multi-Profile & Sync:** Isolated SQLDelight profiles (per-profile repositories and extensions reusing cached binaries) with optional metadata enrichment and watch-progress sync.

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
