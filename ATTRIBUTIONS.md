# Attributions & Acknowledgments

CloudStream Desktop is an independent, content-neutral desktop application shell and multi-engine local runtime distributed under the [GNU General Public License v3.0](LICENSE) (see [NOTICE](NOTICE) and [LEGAL.md](LEGAL.md)).

This project builds upon, adapts compatibility layers from, or draws UI/UX architecture inspiration from the open-source projects and specifications listed below. For individual library license details and bundled asset notices, see [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

---

## Upstream Projects & Multi-Engine Compatibility

| Project | Repository | Role / Attribution | License |
| :--- | :--- | :--- | :--- |
| **CloudStream-3** | [`Lagradost/CloudStream-3`](https://github.com/Lagradost/CloudStream-3) / [`recloudstream/cloudstream`](https://github.com/recloudstream/cloudstream) | Upstream project and core `:library` extension contracts (`MainAPI`, extractors, metaproviders) tracked via `android-reference/` | GNU GPL v3.0 |
| **Mihon** | [`mihonapp/mihon`](https://github.com/mihonapp/mihon) | Source/network extension ABI compatibility (`eu.kanade.tachiyomi.*` in `engines/mihon/mihon-runtime`) | MPL-2.0 |
| **Tachiyomi & TachiyomiSY** | [`tachiyomiorg/tachiyomi`](https://github.com/tachiyomiorg/tachiyomi) / [`jobobby04/TachiyomiSY`](https://github.com/jobobby04/TachiyomiSY) | DoH preset structure (`DohProviders.kt`), disk path sanitization (`SafePath.kt`), and RxJava-to-coroutine compatibility (`RxCoroutineBridge.kt`) | Apache-2.0 / MPL-2.0 |
| **Suwayomi-Server & AndroidCompat** | [`Suwayomi/Suwayomi-Server`](https://github.com/Suwayomi/Suwayomi-Server) | Desktop `android-jar` stub target, `xyz.nulldev.androidcompat` shims (originally by Andy Bao / `nulldev`), and `suwayomi.tachidesk` bytecode/HTTP helpers (`engines/mihon/*`) | Apache-2.0 / MPL-2.0 |
| **Stremio Addon SDK** | [`Stremio/stremio-addon-sdk`](https://github.com/Stremio/stremio-addon-sdk) | Open HTTP/JSON manifest protocol specification implemented by the native Stremio addon client | MIT / Open Spec |
| **Nuvio** | [`NuvioMedia`](https://github.com/NuvioMedia) | UI/UX layout concepts and media browsing design inspiration | GPL-3.0 |

---

## Bundled Shaders, Adapted Shims & Tooling

- **Anime4K Shaders (`bloc97/Anime4K`, v4.0)** — Bundled real-time video restoration and upscaling GLSL shaders (`Anime4K_Restore_CNN_M.glsl`, `Anime4K_Restore_CNN_VL.glsl`, `Anime4K_Upscale_CNN_x2_M.glsl`, `Anime4K_Upscale_CNN_x2_VL.glsl`) — *MIT License (`Copyright (c) 2019-2021 bloc97`)*.
- **AOSP / AndroidX Compatibility Shims** (`android.googlesource.com`) — Adapted interface/utility compatibility implementations (`Uri`, `MimeUtils`, `JSONTokener`, `Base64`, `LruCache`, `androidx.preference.*`, `SupportSQLite*`, `XmlUtils`/`FastXmlSerializer`, and `SqliteWrapper` with `Esmertec AG`) in `engines/mihon/mihon-compat` & `android-stubs` — *Apache-2.0*.
- **`gildor/kotlin-coroutines-okhttp`** (`https://github.com/gildor/kotlin-coroutines-okhttp`) — Async OkHttp `Call.await()` coroutine extension pattern (`OkHttpExtensions.kt` / `OkHttp.kt`) — *Apache-2.0*.
- **Square Duktape API Bridge & `tachiyomi-extensions` Stub** (`Copyright (C) 2015 Square, Inc.`) — `com.squareup.duktape.Duktape` Java interface backed by Mozilla Rhino / GraalJS engines (`engines/mihon/mihon-compat`) — *Apache-2.0*.
- **Bundled Badge Artwork Pack** (`desktop-app/src/main/resources/badges/LICENSE-FR-BADGES.txt`) — Bundled metadata/rating badge icon themes — *MIT License (`Copyright (c) 2026 farizmohd70`)*.
- **Bundled UI Fonts** (`desktop-app/src/main/resources/fonts/`) — `DM Sans`, `Inter`, `Manrope`, `Nunito`, `Outfit`, `Plus Jakarta Sans`, `Poppins` (*SIL OFL 1.1*) and `Roboto` (*Apache-2.0*).
- **`zt64/compose-pipette`** (`https://github.com/zt64/compose-pipette`) — Compose color picker utilities referenced in `android-reference/` — *MIT License*.
- **mpv (`mpv.io`) & `shinchiro/mpv-winbuild-cmake`** — Hardware-accelerated native playback engine (`libmpv-2.dll` on Windows; system `libmpv.so.2` on Linux).
- **Microsoft Edge WebView2 SDK & ANTLR** (`desktop-app/src/main/cpp/webview2/`) — Native WebView2 C++ overlay bridge headers on Windows (`Copyright (C) Microsoft Corporation`) and ANTLR runtime notice (`Copyright (c) 2011 The ANTLR Project`, *BSD-3-Clause*).
- **GTK 3, WebKitGTK 4.1 & X11 (`XComposite` / `Xext`)** — System Linux GTK3 host window embedding and composite-redirected WebKitGTK HTML overlay bridge (`desktop-app/src/main/cpp/linux/surface_linux.cpp`).
- **yt-dlp (`yt-dlp/yt-dlp`) & TorrServer (`YouROK/TorrServer`)** — Optional user-managed companion binaries for trailer/stream resolution and torrent playback.
- **Public Metadata & Skip-Interval Services:** Optional runtime/user-triggered integrations with TMDB, AniList, Kitsu, MyAnimeList, SIMKL, TVmaze, AniSkip, IntroDB, DiceBear (profile avatar generation), and FlagCDN (language/country flag icons).

---

*For full component license tables, DiceBear artist credits, and derivative work requirements, refer to [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).*
