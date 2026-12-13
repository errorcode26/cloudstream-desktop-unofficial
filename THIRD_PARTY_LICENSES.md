# Third-Party Licenses & Attributions

CloudStream Desktop is distributed under the [GNU General Public License v3.0](LICENSE) (see [NOTICE](NOTICE) for project copyright and upstream notices, and [ATTRIBUTIONS.md](ATTRIBUTIONS.md) for upstream project/UI design acknowledgments). It incorporates or interfaces with the open-source projects, runtimes, shaders, and Creative Commons assets below.

---

## Upstream Projects, Engine Specs & Compatibility Layers

- **[CloudStream-3](https://github.com/Lagradost/CloudStream-3)** & **[`recloudstream/cloudstream`](https://github.com/recloudstream/cloudstream)** (tracked in `android-reference/`): Original Android project and core `:library` interfaces (`MainAPI`, extractors, metaproviders) — **GNU GPL v3.0**.
- **[Mihon](https://github.com/mihonapp/mihon)**, **[Tachiyomi](https://github.com/tachiyomiorg/tachiyomi)** & **[TachiyomiSY](https://github.com/jobobby04/TachiyomiSY)**: Extension source/network interfaces (`eu.kanade.tachiyomi.*`), DoH preset definitions (`DohProviders.kt`), path sanitization (`SafePath.kt`), and RxJava coroutine bridge (`RxCoroutineBridge.kt`) — **MPL-2.0 / Apache-2.0**.
- **[Suwayomi-Server (`Tachidesk`) & AndroidCompat](https://github.com/Suwayomi/Suwayomi-Server)**: Desktop `android-jar` stub dependency, `xyz.nulldev.androidcompat` shims (originally by Andy Bao / `nulldev`), and `suwayomi.tachidesk` bytecode/HTTP utilities (`:mihon-compat`, `:mihon-runtime`) — **Apache-2.0 / MPL-2.0**.
- **[Stremio Addon SDK Specification](https://github.com/Stremio/stremio-addon-sdk)**: Open HTTP/JSON protocol specification used as the basis for native addon client compatibility — **MIT / Open Spec**.
- **[Nuvio (`NuvioMedia`)](https://github.com/NuvioMedia)**: UI/UX layout concepts and media browsing design inspiration — **GNU GPL v3.0**.
- **[Android Open Source Project (AOSP) / AndroidX](https://android.googlesource.com/)**: Adapted compatibility classes in `:mihon-compat` & `:android-stubs` (`Uri`, `MimeUtils`, `JSONTokener`, `Base64`, `LruCache`, `androidx.preference.*`, `SupportSQLite*`, XML serializers, and `SqliteWrapper` with `Esmertec AG`) — **Apache-2.0**.
- **Square Duktape API & `tachiyomi-extensions` Stub**: `com.squareup.duktape.*` interfaces (`Copyright (C) 2015 Square, Inc.`) and stub bridge in `:mihon-compat` — **Apache-2.0**.

---

## Core Frameworks, Libraries & Runtimes

License details follow each component's upstream repository or Maven artifact POM metadata:

| Component | Purpose | License |
| :--- | :--- | :--- |
| **[mpv](https://mpv.io/)** (`shinchiro/mpv-winbuild-cmake` Windows build; system `libmpv` on Linux) | Native hardware-accelerated media playback (`libmpv-2.dll` / `libmpv.so.2`) | GPLv2+ / LGPLv2.1+ (Windows build bundles GPL dependencies under GPLv3) |
| **[Kotlin & kotlinx.coroutines](https://kotlinlang.org/)** | Language runtime & structured concurrency | Apache-2.0 |
| **[Compose Multiplatform](https://www.jetbrains.com/lp/compose-multiplatform/)** | Desktop UI framework (Skiko / Compose Material3) | Apache-2.0 |
| **[Haze](https://github.com/chrisbanes/haze)** (`dev.chrisbanes.haze`) | Real-time backdrop frosted glass / blur effects | Apache-2.0 |
| **[Decompose](https://github.com/arkivanov/Decompose)** | Lifecycle-aware screen navigation & state components | Apache-2.0 |
| **[Coil 3](https://github.com/coil-kt/coil)** (`coil-compose`, `coil-network-okhttp`, `coil-svg`) | Asynchronous image & SVG loading | Apache-2.0 |
| **[Anime4K](https://github.com/bloc97/Anime4K)** (`Copyright (c) 2019-2021 bloc97`) | Bundled v4.0 GLSL restoration & upscaling shaders (`desktop-app/src/main/resources/shaders/`) | MIT |
| **[Dex2jar](https://github.com/pxb1988/dex2jar)** / **[`femtopedia/dex2jar`](https://github.com/ThexXTURBOXx/dex2jar)** (`de.femtopedia.dex2jar`) | Dalvik bytecode translation to JVM bytecode | Apache-2.0 |
| **[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)** | Upstream media extractor utilities (via `:library` & `:desktop-app`) | GPL-3.0 |
| **[Mozilla Rhino](https://github.com/mozilla/rhino)** & **[GraalVM Polyglot JS](https://github.com/oracle/graaljs)** | Embedded JavaScript evaluation runtimes (`:plugin-runtime`, `:mihon-compat`) | MPL-2.0 / UPL-1.0 |
| **[Koin](https://insert-koin.io/)** (`koin-core`) & **[`injekt-koin`](https://github.com/null2264/injekt-koin)** | Dependency injection compatibility for extensions (`:mihon-runtime`, `:mihon-compat`) | Apache-2.0 |
| **[NiceHttp](https://github.com/Blatzar/NiceHttp)** | Kotlin HTTP wrapper used by upstream contracts | MIT |
| **[OkHttp](https://square.github.io/okhttp/)** (`okhttp`, `okhttp-dnsoverhttps`, `okhttp-brotli`, `okhttp-zstd`, `mockwebserver`) | HTTP/2 client, DoH resolver, compression codecs, and HTTP test server | Apache-2.0 |
| **[Okio](https://square.github.io/okio/)** & **[`kotlin-coroutines-okhttp`](https://github.com/gildor/kotlin-coroutines-okhttp)** | Buffered I/O primitives and OkHttp async coroutine helpers | Apache-2.0 |
| **[RxJava](https://github.com/ReactiveX/RxJava)** (`1.x`) | Reactive extensions compatibility for Mihon extensions (`:mihon-compat`, `:mihon-runtime`) | Apache-2.0 |
| **[Jsoup](https://jsoup.org/)** | HTML parsing and DOM extraction (`:library`, `:mihon-runtime`, `:mihon-compat`) | MIT |
| **[Ksoup](https://github.com/fleeksoft/ksoup)** | Multiplatform HTML parser used in `:library` | Apache-2.0 |
| **[cryptography-kotlin](https://github.com/whyoleg/cryptography-kotlin)** | Multiplatform cryptographic primitives used in `:library` | Apache-2.0 |
| **[Ktor](https://ktor.io/)** (`ktor-server-core`, `ktor-server-netty`) | Embedded local stream/subtitle proxy server | Apache-2.0 |
| **[SQLDelight](https://github.com/cashapp/sqldelight)** (`sqlite-driver`, `coroutines-extensions`) | Type-safe SQLite database and schema generation | Apache-2.0 |
| **[JNA](https://github.com/java-native-access/jna)** (`jna`, `jna-platform`) | Native interop for `libmpv`, Win32 APIs, and Linux/POSIX host syscalls | Apache-2.0 / LGPL-2.1+ |
| **[ObjectWeb ASM](https://asm.ow2.io/)** (`asm`, `asm-tree`, `asm-commons`) | Bytecode scanning, remapping & verification | BSD-3-Clause |
| **[Bouncy Castle](https://www.bouncycastle.org/)** (`bcprov-jdk18on`) | JVM cryptographic provider support | MIT (Bouncy Castle License) |
| **[Conscrypt](https://github.com/google/conscrypt)** (`conscrypt-openjdk-uber`) | TLS / JSSE security provider | Apache-2.0 |
| **[apk-parser](https://github.com/hsiafan/apk-parser)** (`net.dongliu:apk-parser`), **[Aliucord/axml](https://github.com/Aliucord/axml)** & **Android `apksig`** | Android XML, manifest & APK inspection for plugin discovery | BSD-2-Clause / Apache-2.0 |
| **[TwelveMonkeys ImageIO](https://github.com/haraldk/TwelveMonkeys)** & **[`webp-imageio`](https://github.com/usefulness/webp-imageio)** | Extended JPEG / WebP image codec support (`:mihon-compat`) | BSD-3-Clause / Apache-2.0 |
| **[Jackson](https://github.com/FasterXML/jackson)**, **[Gson](https://github.com/google/gson)**, **[xmlutil](https://github.com/pdvrieze/xmlutil)** & **[XmlPull](http://www.xmlpull.org/)** | JSON & XML serialization/parsing for host and extensions | Apache-2.0 / Public Domain |
| **[multiplatform-settings](https://github.com/russhwolf/multiplatform-settings)** & **[cache4k](https://github.com/ReactiveCircus/cache4k)** | Key-value preference shims & in-memory caching (`:mihon-compat`, `:mihon-runtime`) | Apache-2.0 / MIT |
| **[ICU4J](https://icu.unicode.org/)** & **[java-nat-sort](https://github.com/gpanther/java-nat-sort)** | Unicode formatting/localization and natural sorting (`:mihon-compat`, `:mihon-runtime`) | Unicode License / Public Domain |
| **[org.json](https://github.com/stleary/JSON-java)** | JSON compatibility for plugins (`JSONObject` / `JSONArray`) | Public Domain / JSON License |
| **[Clikt](https://github.com/ajalt/clikt)** | CLI argument parsing | Apache-2.0 |
| **[yt-dlp](https://github.com/yt-dlp/yt-dlp)** & **[TorrServer](https://github.com/YouROK/TorrServer)** | Optional user-managed companion binaries for stream resolution / P2P playback | Unlicense / GPL-3.0 |
| **[SLF4J](https://www.slf4j.org/)**, **[kotlin-logging](https://github.com/oshai/kotlin-logging)** & **[Logback](https://logback.qos.ch/)** | Runtime logging facades & appenders | MIT / Apache-2.0 / EPL-1.0 / LGPL-2.1 |
| **[Microsoft Edge WebView2](https://developer.microsoft.com/en-us/microsoft-edge/webview2/) & ANTLR** | Embedded transparent browser overlay on Windows (`desktop-app/src/main/cpp/webview2/`) | Microsoft Edge WebView2 SDK Terms / BSD-3-Clause (`ANTLR` notice) |
| **GTK 3, WebKitGTK 4.1 & X11 (`XComposite` / `Xext`)** | Dynamic Linux player window host and WebKitGTK overlay bridge (`surface_linux.cpp`) | LGPL-2.1+ (`GTK 3`) / LGPL-2.0+ & BSD-2-Clause (`WebKitGTK`) / MIT (`X11`) |

---

## Bundled Fonts & Badge Artwork

- **Metadata / Rating Badge Pack (`desktop-app/src/main/resources/badges/LICENSE-FR-BADGES.txt`)**: **MIT License** (`Copyright (c) 2026 farizmohd70`)
- **DM Sans, Inter, Manrope, Nunito, Outfit, Plus Jakarta Sans & Poppins** (`desktop-app/src/main/resources/fonts/`): **SIL Open Font License 1.1**
- **Roboto** (`desktop-app/src/main/resources/fonts/`): **Apache-2.0**

---

## Profile Avatars & Artwork

Optional profile avatars can be fetched dynamically from the **[DiceBear](https://www.dicebear.com/)** HTTP API (`MIT` core library) upon user request and cached locally. Style artworks follow each creator's license terms as documented at [dicebear.com/licenses](https://www.dicebear.com/licenses/):

- **DiceBear ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)):** Pixel Art, Pixel Art Neutral, Thumbs, Glass, Shapes, Rings, Identicon
- **Lisa Wischofsky:** Lorelei & Lorelei Neutral ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)) · Adventurer & Adventurer Neutral ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Pablo Stanley:** Open Peeps ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)) · Avataaars, Avataaars Neutral, Bottts & Bottts Neutral *(Free for personal and commercial use)*
- **Zoish:** Notionists & Notionists Neutral ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/))
- **The Visual Team:** Big Ears & Big Ears Neutral ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Ashley Seo:** Big Smile ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **vijay verma:** Croodles & Croodles Neutral ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Natalia Spivak:** Dylan ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Davis Uche:** Fun Emoji ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Micah Lanier:** Micah ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Webpixels:** Miniavs ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
- **Draftbit:** Personas ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))

---

## Derivative Works & Forks

Under GPLv3, derivative works must preserve license notices, retain copyright attributions, and make modified source code available under GPLv3. If you reuse parts of this project, credit back to [`errorcode26/cloudstream-desktop-unofficial`](https://github.com/errorcode26/cloudstream-desktop-unofficial) is appreciated.
