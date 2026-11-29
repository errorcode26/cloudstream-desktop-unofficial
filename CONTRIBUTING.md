# Contributing to CloudStream Desktop

Thank you for considering contributing to **CloudStream Desktop** (`errorcode26/cloudstream-desktop-unofficial`).

---

## Project Scope & Ground Rules

- **Desktop-first scope:** This fork targets **Windows desktop** (`x64`). Do **not** open pull requests adding Android, mobile, or browser-hosted targets; upstream Android development belongs in [`recloudstream/cloudstream`](https://github.com/recloudstream/cloudstream).
- **Discuss larger changes first:** Open a GitHub Issue or discuss on [Discord](https://discord.gg/cgy9GZcdAH) before starting large refactors or new subsystems to avoid duplicate effort.
- **Scoped commits & PRs:** Keep one logical change per pull request, matching existing formatting rules.
- **Keep secrets & local files untracked:** Never commit `local.properties`, API keys, OAuth secrets, `.env` files, personal paths, database files, downloaded plugins, or build logs.

There is no separate Contributor License Agreement. All contributions are licensed under the project's [GNU General Public License v3.0](LICENSE).

---

## Branch & CI Workflow

- **`main`** is the protected release trunk (version tags `v*` on `main` trigger [release builds](.github/workflows/release.yml)).
- **`dev`** (or feature branches branched from `main`) is used for active development and verification.
- Pull requests targeting `dev` or `main` are validated by [GitHub Actions CI](.github/workflows/ci.yml) on `windows-latest` with JDK 21:
  ```bash
  ./gradlew :common:test :plugin-runtime:test :player-abstraction:test :desktop-app:test :desktop-app:assemble jacocoTestReport --no-daemon --no-build-cache
  ```
- Changes that break existing compilation, Spotless formatting checks, or unit tests will not be merged without clear justification.

---

## Reporting Bugs

Before opening a new bug report:

1. Search existing [Issues](https://github.com/errorcode26/cloudstream-desktop-unofficial/issues) to avoid duplicates.
2. Reproduce the issue on the latest build if possible.
3. Include in your report:
   - **App version** (shown in Settings)
   - **Windows version** (e.g., Windows 10/11 build)
   - **Clear reproduction steps**
   - **Expected vs. actual behavior**
   - **Logs**, if available (press **F12** in dev mode to inspect Dev Studio LogCat)

> [!NOTE]
> Bugs specific to a third-party extension/addon's site compatibility should be reported to that extension's maintainer unless the crash or protocol bug originates in the core runtime/player.

---

## Developer Setup

### Prerequisites

- **Windows 10 / 11 (64-bit)**
- **JDK 21+** (Eclipse Temurin 21 recommended)
- **Git** (with submodule support)
- **Microsoft Edge WebView2 Runtime** ([download](https://developer.microsoft.com/en-us/microsoft-edge/webview2/))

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

### 2. Download Native MPV Binary

`libmpv-2.dll` exceeds GitHub's single-file limit and is fetched externally (see [.gitignore](.gitignore) and [launch.bat](launch.bat)):

1. Download `mpv-dev-x86_64-*.7z` from [`shinchiro/mpv-winbuild-cmake` releases](https://github.com/shinchiro/mpv-winbuild-cmake/releases).
2. Extract `libmpv-2.dll` into:
   ```text
   desktop-app/appResources/windows/mpv/libmpv-2.dll
   ```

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

Use the helper launcher on Windows:

```bat
.\launch.bat dev      # Run with Dev Studio & Live LogCat (F12)
.\launch.bat release  # Launch compiled executable
.\launch.bat build    # Build standalone distributable directory
.\launch.bat test     # Run unit tests across common, plugin-runtime, player-abstraction, desktop-app
.\launch.bat safemode # Start with third-party plugins bypassed
```

Or invoke Gradle directly:

```bat
.\gradlew.bat :desktop-app:run --args="--dev"
.\gradlew.bat :common:test :plugin-runtime:test :player-abstraction:test :desktop-app:test --no-daemon
.\gradlew.bat :desktop-app:assemble --no-daemon
.\gradlew.bat spotlessCheck --no-daemon
```

Packaging targets (used for standalone / installer builds):

```bat
.\gradlew.bat :desktop-app:createDistributable
.\gradlew.bat :desktop-app:packageMsi
.\gradlew.bat :desktop-app:packagePortableZip
```

Native-tagged player tests (require `libmpv-2.dll` present) are excluded by default and can be executed explicitly with:

```bat
.\gradlew.bat :desktop-app:test -Dtags=native --no-daemon
```

### 5. Rebuilding the C++ Native Bridge (`player_bridge.dll`)

A pre-compiled DLL is tracked in `desktop-app/appResources/windows/jni/`. To recompile `desktop-app/src/main/cpp/player_bridge.cpp` locally (requires Visual Studio C++ / MSVC build tools and JDK headers):

```powershell
cd desktop-app\src\main\cpp
.\build_jni.ps1
```

---

## Module Layout

Module paths are defined in [settings.gradle.kts](settings.gradle.kts):

| Module | Directory | Responsibility |
| :--- | :--- | :--- |
| `:desktop-app` | `desktop-app/` | Compose Desktop UI, window shell, metadata/tracker clients, Stremio client, MPV player UI integration |
| `:plugin-runtime` | `plugin-runtime/` | DEX-to-JVM transpiler (`dex-tools`), ASM static verification/sandboxing, plugin loader, Rhino JS support |
| `:sandbox` | `plugin-sandbox/` | Isolated AppContainer worker host and plugin test/fetch harnesses |
| `:player-abstraction` | `player-abstraction/` | Playback interfaces, stream models, and Ktor local HTTP/subtitle proxy |
| `:android-stubs` | `android-stubs/` | Lightweight JVM stubs for Android runtime classes expected by `.cs3` extensions |
| `:common` | `common/` | SQLDelight SQLite persistence (`DesktopDatabase`), settings store, and shared platform utilities |
| `:library` | `android-reference/library` | Upstream CloudStream core contracts (`MainAPI`, extractors, metaproviders) |
