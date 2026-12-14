# CloudStream Desktop Unofficial

[![Discord](https://img.shields.io/badge/Discord-Join%20Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/cgy9GZcdAH)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Windows%2010%2F11%20%7C%20Linux%20x86__64%20(Exp.)-0078D4?logo=windows&logoColor=white)](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases)
[![Unofficial](https://img.shields.io/badge/Status-Experimental%20Alpha-orange)](https://github.com/errorcode26/cloudstream-desktop-unofficial)

An independent, unaffiliated **Windows & Linux (`x86_64`)** desktop client fork of [CloudStream-3](https://github.com/Lagradost/CloudStream-3) (`recloudstream/cloudstream`), built with **Compose Multiplatform**, **SQLDelight**, and **MPV**, running sandboxed CloudStream (`.cs3` / `.jar`), sandboxed Mihon (`.apk` / `.jar`), and HTTP/JSON **Stremio** addons locally without Android emulators.

> [!CAUTION]
> **EXPERIMENTAL / ALPHA — Testers & Developers Only.** This repository is under active development — expect breaking changes, incomplete UI/UX, and pre-release instability. Features such as **Linux (`x86_64`) support**, **Mihon** extension compatibility, and **Stremio** addon support are experimental. On Linux, only **X11 / XWayland** sessions (`GDK_BACKEND=x11`) are supported for embedded playback, and the experimental Cloudflare Turnstile solver is currently disabled on Linux (planned for a future release). Parts of this codebase are AI-assisted. Distributed under [GPLv3](LICENSE) as-is with no warranty; see [LEGAL.md](LEGAL.md).

## Platforms & Requirements

- **Windows (`x64`):** Download `CloudStream-Setup-*.exe` (installer), `CloudStream-Desktop-*.msi`, or `CloudStream-Portable-*.zip` (portable `CloudStreamData/` folder) from [**Releases**](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases).
  - **Requirements:** 64-bit Windows 10/11 · [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/) · [Visual C++ 2015–2022 Redistributable (x64)](https://aka.ms/vs/17/release/vc_redist.x64.exe) *(`Setup` checks/installs both automatically; `libmpv-2.dll` is bundled)*
- **Linux (`x86_64`, Experimental — X11 / XWayland):** Download `cloudstream-desktop_*.deb` or `CloudStream-Portable-*-linux-x64.tar.gz` from [**Releases**](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases), or build from source via `./launch.sh`.
  - **1. Install Runtime Libraries (`libmpv` is NOT bundled — install manually):** End users only need system `libmpv` (`libmpv.so.2`), WebKitGTK 4.1 (pulls GTK 3), and X11/OpenGL/font runtime libs (`.deb` and `.tar.gz` already bundle the JVM, `libplayer_bridge.so`, and sandbox binaries — no JDK or compilers required):
    - **Ubuntu 24.04+ / Debian 12+:**
      ```bash
      sudo apt-get update && sudo apt-get install -y --no-install-recommends libmpv2 libwebkit2gtk-4.1-0 libx11-6 libxext6 libxcomposite1 libxrender1 libxtst6 libxi6 libxkbcommon0 libfreetype6 libfontconfig1 libgl1
      ```
    - **Fedora** *(requires RPM Fusion enabled for `mpv-libs`)*:
      ```bash
      sudo dnf install -y mpv-libs gtk3 webkit2gtk4.1 libX11 libXext libXcomposite
      ```
    - **Arch Linux:**
      ```bash
      sudo pacman -S --needed mpv gtk3 webkit2gtk-4.1 libx11 libxext libxcomposite
      ```
    - *(Optional sandbox wrappers: `bubblewrap` and `passt` — falls back cleanly to kernel Landlock + seccomp + `LD_PRELOAD` if absent.)*
  - **2. Install or Run:**
    - **Debian / Ubuntu (`.deb`):**
      ```bash
      sudo apt install ./cloudstream-desktop_*_amd64.deb
      ```
    - **Portable (`.tar.gz` — stores data in `CloudStreamData/`):**
      ```bash
      tar -xzf CloudStream-Portable-*-linux-x64.tar.gz && ./CloudStream-Portable/bin/CloudStream-Desktop
      ```
  - **Source Build Requirements:** Full toolchain in [CONTRIBUTING.md](CONTRIBUTING.md) (`JDK 21+`, `-dev` headers, `gcc`/`g++`, `pkg-config`, `dpkg-dev`, `fakeroot`, `binutils`, `xvfb`) — `./launch.sh deps` checks them automatically.
  - **Session Note:** Embedded playback/controls require X11 or XWayland (`GDK_BACKEND=x11`); native Wayland without XWayland is not supported.
- **Community:** [Discord Server](https://discord.gg/cgy9GZcdAH)

## Highlights

- **Sandboxed Extension Runtimes:** CloudStream (`.cs3` / `.jar` via DEX-to-JVM translation and ASM bytecode transforms) and Mihon (`.apk` / `.jar`, experimental) run out-of-process with strict OS isolation — **Windows AppContainer + Win32 Job Objects + ACLs** (`CloudStream-Worker.exe`) on Windows, and **Landlock LSM + seccomp-BPF + `LD_PRELOAD` network/`AF_UNIX` guard** (`cs3-sandbox-launcher`, `libcs3_linux_sandbox.so`, with optional `systemd-run --user --scope`, `bwrap`, and `pasta` wrappers when supported) on Linux — alongside in-process HTTP/JSON **Stremio** addon support (experimental). Cloudflare WebView clearance is currently Windows-only (`WebView2`).
- **Native Playback, Subtitles & Manga:** Hardware-accelerated `libmpv` rendering via `libmpv-2.dll` inside a Win32 `HWND` + transparent WebView2 overlay (`surface_win32.cpp` / `webview_win32.cpp`) on Windows, and system `libmpv` + GTK3 X11 embedding + `XComposite`-redirected WebKitGTK 4.1 (`webkit2gtk-4.1`) snapshot OSD overlays (`overlay-add`, `surface_linux.cpp`) on Linux with an automatic GPU init ladder (`x11egl` -> `x11vk` -> `x11` software SHM fallback, configurable via `CS3_MPV_GPU_CONTEXT` / `CS3_MPV_HWDEC`). Includes bundled Anime4K shaders, title-assisted online subtitle search, and an integrated desktop Manga reader.
- **Multi-Profile & Sync:** Isolated SQLDelight profiles (per-profile repositories and extensions reusing cached binaries) with optional metadata enrichment and watch-progress sync.

## Docs

- **[CONTRIBUTING.md](CONTRIBUTING.md)** — Windows & Linux setup (`libmpv`, native bridges, `local.properties`), CI workflow, and Gradle/script commands
- **[ATTRIBUTIONS.md](ATTRIBUTIONS.md)** — Upstream projects, compatibility layers, bundled assets, and UI/UX inspirations
- **[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)** — Library, font, shader, badge, and avatar artwork licenses
- **[LEGAL.md](LEGAL.md)** · **[SECURITY.md](SECURITY.md)** · **[LICENSE](LICENSE)** · **[NOTICE](NOTICE)**

## Quick Dev Start

```bash
git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
cd cloudstream-desktop-unofficial
```

### Windows (`x64`)

Run `.\launch.bat setup` to initialize submodules and fetch `libmpv-2.dll` (requires JDK 21+ and 7-Zip / `7z`, or extract `libmpv-2.dll` manually from [`shinchiro/mpv-winbuild-cmake`](https://github.com/shinchiro/mpv-winbuild-cmake/releases) into `desktop-app/appResources/windows/mpv/libmpv-2.dll`):

```bat
.\launch.bat setup    # First-time setup: submodules + fetch/verify libmpv-2.dll
.\launch.bat dev      # Run with Dev Studio & Live LogCat (F12)
.\launch.bat smoke    # Run --smoke-test --require-mpv
.\launch.bat build    # Build standalone EXE (createDistributable)
.\launch.bat package  # Package MSI installer + portable ZIP
.\launch.bat test     # Run unit + privacy tests across modules
.\launch.bat natives  # Optional: rebuild player_bridge.dll (requires MinGW g++ & JAVA_HOME)
```

### Linux (`x86_64`, Experimental)

Run `./launch.sh setup` to install OS dependencies (`apt-get`, `dnf`, or `pacman`), initialize `android-reference`, and validate JDK 21+:

```bash
chmod +x gradlew launch.sh
./launch.sh setup    # Install system packages/JDK if needed & init submodules
./launch.sh deps     # Verify JDK 21+, headers, libmpv, and packaging tools
./launch.sh dev      # Build Linux natives + run with Dev Studio
./launch.sh build    # Compile standalone Linux distributable
./launch.sh package  # Package .deb and Portable .tar.gz archives
./launch.sh smoke    # Run headless/X11 --smoke-test --require-mpv
./launch.sh test     # Run unit + privacy verification tests
```
