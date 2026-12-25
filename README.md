# CloudStream Desktop (Unofficial)

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Status](https://img.shields.io/badge/Status-Experimental-orange)](https://github.com/errorcode26/cloudstream-desktop-unofficial)
[![Discord](https://img.shields.io/badge/Discord-Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/cgy9GZcdAH)

An unofficial desktop client for [CloudStream-3](https://github.com/recloudstream/cloudstream), built with Compose Multiplatform, SQLDelight, and `libmpv`.

> [!WARNING]
> **Highly experimental — use at your own risk.**
> This project is under active development, is not affiliated with the official CloudStream team, and may break between builds.
>
> **Avoid running this if you are unsure how these apps work.** It dynamically loads third-party plugins, and despite sandboxing efforts, the sandbox may not be strong enough — or may contain implementation bugs (including from AI-assisted development) — that expose your system to security risks. If you fork or build on this repo, treat security hardening and auditing as a top priority.

## Platform Status

| Platform | Player Backend | Notes |
| :--- | :--- | :--- |
| **Windows (`x64`)** | WebView2 + `libmpv` | Packaged releases bundle `libmpv-2.dll` and a fallback Vulkan 1.1+ loader for older drivers. Requires WebView2 Runtime and VC++ Redistributable. |
| **Linux (`x86_64`)** | Compose + `libmpv` (OpenGL FBO) | X11 / XWayland only. `CS3_LINUX_PLAYER_BACKEND=webview` falls back to the legacy WebKitGTK overlay. Cloudflare WebView clearance is disabled. |

## Getting Started

### Windows (`x64`)

Download the `.exe` setup, `.msi`, or portable `.zip` from [Releases](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases).

To build from source:

```powershell
git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
.\launch.bat setup
.\launch.bat dev
```

### Linux (`x86_64`, X11 / XWayland)

Download the `.flatpak` bundle or portable `.tar.gz` from [Releases](https://github.com/errorcode26/cloudstream-desktop-unofficial/releases).

**Recommended — Flatpak (CLI install avoids GNOME Software/Discover `lvfs`/`fwupd` issues):**

```bash
flatpak remote-add --user --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo
flatpak install --user ./CloudStream-Linux-x86_64-<version>.flatpak
flatpak run io.github.errorcode26.CloudStreamDesktop
```

Flatpak stores app data separately under `~/.var/app/io.github.errorcode26.CloudStreamDesktop/data/CloudStreamDesktop/` (use **Settings → Backup / Restore** to migrate from a non-Flatpak install).

**Portable `.tar.gz` / build from source** — install required runtime libraries (`libmpv`, WebKitGTK 4.1, X11, OpenGL):

```bash
# Ubuntu 24.04+ / Debian 12+
sudo apt-get update && sudo apt-get install -y --no-install-recommends \
  libmpv2 libwebkit2gtk-4.1-0 libx11-6 libxext6 libxcomposite1 libxrender1 libxkbcommon0 libfreetype6 libfontconfig1 libgl1

# Fedora (requires RPM Fusion for mpv-libs)
sudo dnf install -y mpv-libs gtk3 webkit2gtk4.1 libX11 libXext libXcomposite mesa-libGL

# Arch Linux
sudo pacman -S --needed mpv gtk3 webkit2gtk-4.1 libx11 libxext libxcomposite libglvnd
```

To build from source (requires JDK 21+ and `-dev` headers):

```bash
git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
chmod +x gradlew launch.sh
./launch.sh setup
./launch.sh dev
```

If you need the legacy WebKitGTK player overlay, launch with `CS3_LINUX_PLAYER_BACKEND=webview ./launch.sh start` (add `CS3_LINUX_OVERLAY_MODE=direct` on composited desktops if needed).

## License & Documentation

Distributed under [GPLv3](LICENSE) as-is with no warranty.

[CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md) · [LEGAL.md](LEGAL.md) · [ATTRIBUTIONS.md](ATTRIBUTIONS.md) · [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) · [NOTICE](NOTICE)
