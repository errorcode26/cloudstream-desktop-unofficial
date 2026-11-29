# Third-Party Licenses & Attributions

CloudStream Desktop is distributed under the [GNU General Public License v3.0](LICENSE) (see [NOTICE](NOTICE) for project copyright and upstream notices). It incorporates or interfaces with the open-source projects, runtimes, and Creative Commons assets below.

---

## Upstream Project & Open Specifications

- **[CloudStream-3](https://github.com/Lagradost/CloudStream-3)** & **[`recloudstream/cloudstream`](https://github.com/recloudstream/cloudstream)** (tracked in `android-reference/`): Original Android project and core `:library` interfaces (`MainAPI`, extractors, metaproviders) — **GNU GPL v3.0**.
- **[Stremio Addon SDK Specification](https://github.com/Stremio/stremio-addon-sdk)**: Open HTTP/JSON protocol specification used as the basis for native addon client compatibility.

---

## Core Frameworks, Libraries & Runtimes

License details follow each component's upstream repository or Maven artifact POM metadata:

| Component | Purpose | License |
| :--- | :--- | :--- |
| **[mpv](https://mpv.io/)** (`shinchiro/mpv-winbuild-cmake` Windows build) | Native hardware-accelerated media playback (`libmpv-2.dll`) | GPLv2+ / LGPLv2.1+ (Windows build bundles GPL dependencies under GPLv3) |
| **[Kotlin & kotlinx.coroutines](https://kotlinlang.org/)** | Language runtime & structured concurrency | Apache-2.0 |
| **[Compose Multiplatform](https://www.jetbrains.com/lp/compose-multiplatform/)** | Desktop UI framework (Skiko / Compose Material3) | Apache-2.0 |
| **[Haze](https://github.com/chrisbanes/haze)** (`dev.chrisbanes.haze`) | Real-time backdrop frosted glass / blur effects | Apache-2.0 |
| **[Decompose](https://github.com/arkivanov/Decompose)** | Lifecycle-aware screen navigation & state components | Apache-2.0 |
| **[Coil 3](https://github.com/coil-kt/coil)** (`coil-compose`, `coil-network-okhttp`, `coil-svg`) | Asynchronous image & SVG loading | Apache-2.0 |
| **[Dex2jar](https://github.com/pxb1988/dex2jar)** (`de.femtopedia.dex2jar:dex-tools`) | Dalvik bytecode translation to JVM bytecode | Apache-2.0 |
| **[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)** | Upstream media extractor utilities (via `:library` & `:desktop-app`) | GPL-3.0 |
| **[Mozilla Rhino](https://github.com/mozilla/rhino)** | Embedded JavaScript evaluation runtime | MPL-2.0 |
| **[NiceHttp](https://github.com/Blatzar/NiceHttp)** | Kotlin HTTP wrapper used by upstream contracts | MIT |
| **[OkHttp](https://square.github.io/okhttp/)** (`okhttp`, `okhttp-dnsoverhttps`, `mockwebserver`) | HTTP/2 client, DoH resolver, and HTTP test server | Apache-2.0 |
| **[Ktor](https://ktor.io/)** (`ktor-server-core`, `ktor-server-netty`) | Embedded local stream/subtitle proxy server | Apache-2.0 |
| **[SQLDelight](https://github.com/cashapp/sqldelight)** (`sqlite-driver`, `coroutines-extensions`) | Type-safe SQLite database and schema generation | Apache-2.0 |
| **[JNA](https://github.com/java-native-access/jna)** (`jna`, `jna-platform`) | Native interop for `libmpv` and Win32 APIs | Apache-2.0 / LGPL-2.1+ |
| **[ObjectWeb ASM](https://asm.ow2.io/)** (`asm`, `asm-tree`, `asm-commons`) | Bytecode scanning & verification | BSD-3-Clause |
| **[Bouncy Castle](https://www.bouncycastle.org/)** (`bcprov-jdk18on`) | JVM cryptographic provider support | MIT (Bouncy Castle License) |
| **[Conscrypt](https://github.com/google/conscrypt)** (`conscrypt-openjdk-uber`) | TLS / JSSE security provider | Apache-2.0 |
| **[apk-parser](https://github.com/hsiafan/apk-parser)** (`net.dongliu:apk-parser`) | Android XML / manifest inspection for plugin discovery | BSD-2-Clause |
| **[Jackson](https://github.com/FasterXML/jackson)** & **[Gson](https://github.com/google/gson)** | JSON serialization & plugin compatibility | Apache-2.0 |
| **[org.json](https://github.com/stleary/JSON-java)** | JSON compatibility for plugins (`JSONObject` / `JSONArray`) | Public Domain / JSON License |
| **[Clikt](https://github.com/ajalt/clikt)** | Sandbox CLI harness parsing (`plugin-sandbox`) | Apache-2.0 |
| **[SLF4J](https://www.slf4j.org/)** & **[Logback](https://logback.qos.ch/)** | Runtime logging facade & appenders | MIT / EPL-1.0 / LGPL-2.1 |
| **[Microsoft Edge WebView2](https://developer.microsoft.com/en-us/microsoft-edge/webview2/)** | Embedded transparent browser overlay for player UI & verification | Microsoft Edge WebView2 SDK / Runtime Terms |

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
