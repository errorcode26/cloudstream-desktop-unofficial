# CloudStream Desktop (Unofficial)

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Status](https://img.shields.io/badge/Status-Archived-lightgrey)](https://github.com/errorcode26/cloudstream-desktop-unofficial)
[![Discord](https://img.shields.io/badge/Discord-Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/cgy9GZcdAH)

An unofficial, experimental desktop client for [CloudStream-3](https://github.com/recloudstream/cloudstream), built with Compose Multiplatform, SQLDelight, and `libmpv`.

> [!NOTE]
> **Project Archived (`v0.3.0-alpha` Final Windows Release).** This started as an experimental project and was a lot of fun to work on. Thank you to everyone who tried it out, tested builds, or shared feedback — looking forward to official versions at [CloudStream](https://github.com/recloudstream/cloudstream) soon.
>
> **Linux note:** Existing experimental Linux (`x86_64`) builds in releases are broken and left as-is; any further Linux work will be handled separately for personal use (X11 / XWayland only; Cloudflare WebView clearance is disabled on Linux).
>
> **Forking:** Feel free to fork it if you'd like — please prioritize security hardening, as running third-party clients and extensions on a desktop environment carries real risk. Good luck!

## Windows (`x64`)

- Download the `.exe` setup, `.msi`, or portable `.zip` from [Releases](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases) *(Windows 10/11, WebView2 Runtime, VC++ Redistributable; `libmpv-2.dll` is bundled)*.
- **Build from source:** `git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git` then run `.\launch.bat setup` and `.\launch.bat dev`.

## Linux (`x86_64`, X11 / XWayland — Source Reference)

1. Install required runtime libraries (`libmpv`, WebKitGTK 4.1, X11/OpenGL):
   ```bash
   # Ubuntu 24.04+ / Debian 12+
   sudo apt-get update && sudo apt-get install -y --no-install-recommends \
     libmpv2 libwebkit2gtk-4.1-0 libx11-6 libxext6 libxcomposite1 libxrender1 libxkbcommon0 libfreetype6 libfontconfig1 libgl1

   # Fedora (requires RPM Fusion for mpv-libs)
   sudo dnf install -y mpv-libs gtk3 webkit2gtk4.1 libX11 libXext libXcomposite

   # Arch Linux
   sudo pacman -S --needed mpv gtk3 webkit2gtk-4.1 libx11 libxext libxcomposite
   ```
2. For source builds (adds JDK 21+ & `-dev` headers), clone with `--recursive` and run:
   ```bash
   chmod +x gradlew launch.sh
   ./launch.sh setup   # checks/installs dev dependencies and submodules
   ./launch.sh dev     # builds native bridges and launches app
   ```
   See [CONTRIBUTING.md](CONTRIBUTING.md) for full details.

On XWayland, the player normally composites HTML snapshots into mpv to keep controls attached to the video. For smoother controls on a composited desktop, launch with `CS3_LINUX_OVERLAY_MODE=direct ./launch.sh start`. This displays WebKit in a transparent window over the video and lets the compositor present UI animations independently. If your window manager flickers or misplaces this window, restart with the usual `./launch.sh start` command. Displays without a compositor use the snapshot path automatically.

## License & Credits

Distributed under [GPLv3](LICENSE) as-is with no warranty.
[ATTRIBUTIONS.md](ATTRIBUTIONS.md) · [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) · [LEGAL.md](LEGAL.md) · [SECURITY.md](SECURITY.md) · [NOTICE](NOTICE) · [CONTRIBUTING.md](CONTRIBUTING.md)
