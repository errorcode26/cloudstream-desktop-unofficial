# Contributing to CloudStream Desktop

Thank you for considering contributing to **CloudStream Desktop** (`errorcode26/cloudstream-desktop-unofficial`).

---

## Project Scope & Ground Rules

- **Desktop-first scope:** This fork targets **Windows (`x64`)** and **Linux (`x86_64`, Experimental)** desktops. Do **not** open pull requests adding Android, mobile, or browser-hosted targets; upstream Android development belongs in [`recloudstream/cloudstream`](https://github.com/recloudstream/cloudstream).
- **Discuss larger changes first:** Open a GitHub Issue or discuss on [Discord](https://discord.gg/cgy9GZcdAH) before starting large refactors or new subsystems to avoid duplicate effort.
- **Scoped commits & PRs:** Keep one logical change per pull request, matching existing formatting rules.
- **Keep secrets & local files untracked:** Never commit `local.properties`, API keys, OAuth secrets, `.env` files, personal paths, database files, downloaded plugins, or build logs.

There is no separate Contributor License Agreement. All contributions are licensed under the project's [GNU General Public License v3.0](LICENSE).

---

## Branch & CI Workflow

- **`main`** is the protected release trunk (version tags `v*` on `main` trigger [release builds](.github/workflows/release.yml)).
- **`dev`** (or feature branches branched from `main`) is used for active development and verification.
- Pull requests and pushes to `dev` or `main` (plus manual `workflow_dispatch`) are validated by [GitHub Actions CI](.github/workflows/ci.yml) across **Windows (`windows-latest`)** and **Linux (`ubuntu-24.04`)** with JDK 21.
- Changes that break existing compilation, tracked-asset/privacy verification (`verifyTrackedAssetsAndPrivacy` / `verifyCiWorktreeParity`), or CI tests will not be merged without clear justification.

---

## Reporting Bugs

Before opening a new bug report:

1. Search existing [Issues](https://github.com/errorcode26/cloudstream-desktop-unofficial/issues) to avoid duplicates.
2. Reproduce the issue on the latest build if possible.
3. Include in your report:
   - **App version** (shown in Settings)
   - **OS & version** (e.g., Windows 10/11 build, or Linux distro + X11/XWayland desktop environment)
   - **Clear reproduction steps**
   - **Expected vs. actual behavior**
   - **Logs**, if available (press **F12** in dev mode to inspect Dev Studio LogCat)

> [!NOTE]
> Bugs specific to a third-party extension/addon's site compatibility should be reported to that extension's maintainer unless the crash or protocol bug originates in the core runtime/player.

---

## Developer Setup

### Prerequisites

#### Windows (`x64`)
- **Windows 10 / 11 (64-bit)**
- **JDK 21+** (Eclipse Temurin 21 recommended)
- **Git** (with submodule support)
- **Microsoft Edge WebView2 Runtime** ([download](https://developer.microsoft.com/en-us/microsoft-edge/webview2/))

#### Linux (`x86_64`, Experimental — X11 / XWayland)
- **JDK 21+** (Eclipse Temurin 21 recommended, with JNI headers)
- **Git** (with submodule support)
- **System `libmpv` & X11/GTK3/WebKitGTK 4.1 toolchain** (Ubuntu/Debian example matching `.devcontainer/devcontainer.json`):
  ```bash
  sudo apt-get update && sudo apt-get install -y --no-install-recommends \
    xvfb libmpv2 libmpv-dev libgtk-3-dev libwebkit2gtk-4.1-dev \
    libx11-6 libx11-dev libxext6 libxext-dev libxcomposite1 libxcomposite-dev \
    libxrender1 libxtst6 libxi6 libxkbcommon0 libfreetype6 libfontconfig1 libgl1 \
    pkg-config g++ dpkg-dev fakeroot binutils
  ```
- Optional sandbox helpers (`LinuxSandboxBackend` uses these when present and falls back cleanly to kernel Landlock + seccomp + `LD_PRELOAD`): `systemd-run --user --scope`, `bwrap`, `pasta`.

### 1. Clone With Submodules

The upstream `:library` contracts live in the `android-reference` submodule:

```bash
git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
cd cloudstream-desktop-unofficial
```

If already cloned without `--recursive`:

```bash
git submodule update --init --recursive
```

### 2. Native MPV Binary

- **Windows (`x64`):** `libmpv-2.dll` exceeds GitHub's single-file limit and is fetched externally (see [.gitignore](.gitignore), [launch.bat](launch.bat), and [.github/scripts/fetch-libmpv.ps1](.github/scripts/fetch-libmpv.ps1)):
  1. Download `mpv-dev-x86_64-*.7z` from [`shinchiro/mpv-winbuild-cmake` releases](https://github.com/shinchiro/mpv-winbuild-cmake/releases) (or run `pwsh -File .github/scripts/fetch-libmpv.ps1`).
  2. Extract `libmpv-2.dll` into:
     ```text
     desktop-app/appResources/windows/mpv/libmpv-2.dll
     ```
- **Linux (`x86_64`):** Uses the system `libmpv` shared library (`libmpv.so.2` via `libmpv2` / `libmpv-dev`) rather than bundling `libmpv` inside the repository.

### 3. Optional Build Credentials (`local.properties`)

Optional metadata/tracker credentials are injected at build time from the gitignored root `local.properties` (or matching Gradle properties / environment variables; see `desktop-app/build.gradle.kts`):

```properties
anilist.key=
anilist.secret=
mal.key=
mal.secret=
simkl.key=
tmdb.key=
```

Users can also supply or override personal tracker/TMDB credentials inside the app at runtime without rebuilding.

### 4. Run, Test & Build

Use the platform helper launchers:

```bat
.\launch.bat setup    # Windows: init submodules + fetch/verify libmpv-2.dll (requires 7z)
.\launch.bat dev      # Windows: run with Dev Studio & Live LogCat (F12)
.\launch.bat smoke    # Windows: run --smoke-test --require-mpv
.\launch.bat release  # Windows: launch compiled executable
.\launch.bat build    # Windows: build standalone distributable directory
.\launch.bat package  # Windows: package MSI + portable ZIP
.\launch.bat test     # Windows: run unit + privacy tests across modules
.\launch.bat natives  # Windows: rebuild player_bridge.dll via build_jni.ps1
.\launch.bat safemode # Windows: start with third-party plugins bypassed
```

```bash
./launch.sh setup     # Linux: install OS packages + init submodules (-y skips prompt)
./launch.sh deps      # Linux: check JDK 21+, headers, libmpv, and packaging tools
./launch.sh dev       # Linux: compile natives + run with Dev Studio
./launch.sh release   # Linux: launch compiled distributable binary
./launch.sh build     # Linux: build standalone distributable (createDistributable)
./launch.sh package   # Linux: package .deb and Portable .tar.gz archives
./launch.sh smoke     # Linux: run --smoke-test --require-mpv (auto xvfb-run when headless)
./launch.sh natives   # Linux: rebuild libplayer_bridge.so & sandbox binaries
./launch.sh test      # Linux: run unit + privacy tests across modules
./launch.sh safemode  # Linux: start with third-party plugins bypassed
```

Or invoke Gradle directly:

```bat
.\gradlew.bat :desktop-app:run --args="--dev"
.\gradlew.bat :common:test :plugin-runtime:test :player-abstraction:test :mihon-ipc:test :mihon-compat:test :mihon-runtime:test :mihon-worker:test :desktop-app:test --no-daemon
.\gradlew.bat :desktop-app:assemble :desktop-app:verifyTrackedAssetsAndPrivacy --no-daemon
.\gradlew.bat :desktop-app:verifyCiWorktreeParity --no-daemon
```

Packaging targets (used for standalone / installer builds):

```bat
.\gradlew.bat :desktop-app:createDistributable
.\gradlew.bat :desktop-app:packageMsi
.\gradlew.bat :desktop-app:packagePortableZip
```

```bash
./gradlew :desktop-app:createDistributable
./gradlew :desktop-app:packageDeb :desktop-app:packagePortableTarGz
./gradlew :desktop-app:run --args="--smoke-test --require-mpv"
```

Native-tagged player tests (require `libmpv-2.dll` on Windows or `libmpv.so.2` on Linux) and Node DOM player tests can be executed explicitly with:

```bat
.\gradlew.bat :desktop-app:nativeTest -PrequireMpv=true -PrequireNode=true --no-daemon
```

### 5. Rebuilding the C/C++ Native Bridges

- **Windows (`player_bridge.dll`):** Pre-compiled binaries live in `desktop-app/appResources/windows/jni/`. To recompile `common/mpv_core.cpp`, `windows/surface_win32.cpp`, and `windows/webview_win32.cpp` locally (requires MinGW-w64 `g++` in `PATH` and `JAVA_HOME`):

  ```powershell
  .\desktop-app\src\main\cpp\build_jni.ps1
  ```

- **Linux (`libplayer_bridge.so`, `cs3-sandbox-launcher`, `libcs3_linux_sandbox.so`):** Automatically compiled by Gradle (`buildLinuxPlayerBridge`, `buildLinuxSandboxNatives`) during `:desktop-app:run`, `:desktop-app:test`, and `:desktop-app:createDistributable`, or directly via:

  ```bash
  ./desktop-app/src/main/cpp/build_jni.sh
  ./desktop-app/src/main/cpp/linux/build_sandbox.sh
  ```

---

## Module Layout

Module paths are defined in [settings.gradle.kts](settings.gradle.kts):

| Module | Directory | Responsibility |
| :--- | :--- | :--- |
| `:desktop-app` | `desktop-app/` | Compose Desktop UI, OS SPI adapters (`os/windows/`, `os/linux/`), native C/C++ bridges & sandboxes (`src/main/cpp/`), Stremio client, trackers, MPV player |
| `:plugin-runtime` | `engines/cloudstream/plugin-runtime/` | DEX-to-JVM transpiler (`dex-tools`), ASM static verification/sandboxing, plugin loader, Rhino JS support |
| `:android-stubs` | `engines/cloudstream/android-stubs/` | Lightweight JVM stubs for Android runtime classes expected by `.cs3` extensions |
| `:mihon-ipc` | `engines/mihon/mihon-ipc/` | Cross-process IPC contracts between the desktop host and Mihon worker |
| `:mihon-compat` | `engines/mihon/mihon-compat/` | Android/HTTP/JS compatibility shims (`AndroidCompat`) for manga extensions |
| `:mihon-runtime` | `engines/mihon/mihon-runtime/` | Manga extension loader, runtime bindings, and host invocation adapters |
| `:mihon-worker` | `engines/mihon/mihon-worker/` | Out-of-process sandboxed Mihon worker entrypoint (`LinuxSandboxGuard`, IPC server) |
| `:player-abstraction` | `player-abstraction/` | Playback interfaces, stream models, and Ktor local HTTP/subtitle proxy |
| `:common` | `common/` | SQLDelight SQLite persistence (`DesktopDatabase`), settings store, and shared platform utilities |
| `:library` | `android-reference/library` | Upstream CloudStream core contracts (`MainAPI`, extractors, metaproviders) |
