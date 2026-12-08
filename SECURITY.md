# Security Policy

## Reporting a Vulnerability

If you discover a security issue in **CloudStream Desktop** (`errorcode26/cloudstream-desktop-unofficial`), please **do not disclose exploit details in a public GitHub Issue** before maintainers have had a chance to review and patch it.

Instead:
- Use **GitHub Private Vulnerability Reporting** (`Security -> Advisories -> Report a vulnerability`) if enabled on the repository, or
- Reach out privately to repository maintainers via the project's [Discord server](https://discord.gg/cgy9GZcdAH) so a private triage thread can be arranged.

Please include:
- Affected app version / commit SHA
- Minimal reproduction steps or proof of concept
- Expected security boundary vs. actual behavior

---

## In-Scope Security Boundaries

We actively triage reports affecting core client isolation and credential safety, including:

- **CloudStream Worker AppContainer Sandbox (`CloudStream.PluginWorker.Sandbox.v2`):** Bypasses allowing untrusted `.cs3` / `.jar` extensions to escape `CloudStream-Worker.exe`, Win32 Job Object limits, filesystem ACLs, ASM bytecode rewrite stubs / ClassLoader rules, or bounded host IPC boundaries.
- **Mihon Worker AppContainer Sandbox (`Mihon.PluginWorker.Sandbox.v1`, Experimental):** Bypasses allowing untrusted `.apk` / `.jar` manga extensions to escape `CloudStream-Worker.exe`, Win32 Job Object limits, filesystem ACLs, or `webviewSolve` SSRF/URL validation. *(Note: Mihon extensions rely on OS AppContainer, Job Object, and DACL isolation plus compatibility shims rather than CloudStream's ASM API-rewrite stubs or APK signing-key pinning.)*
- **Stremio Addon HTTP Client (Experimental):** Addon manifests, catalogs, streams, and subtitles are **HTTP/JSON-only** (no `.jar` / `.apk` / DEX loading or script execution) and execute in-process in the desktop JVM without AppContainer isolation. Local/private-network SSRF issues or manifest/response parsing bugs are in scope.
- **Native Bridges & Player UI:** Memory safety or arbitrary code execution issues in `player_bridge.cpp`, WebView2 host-to-page messaging, or local HTTP proxy servers (`127.0.0.1`).
- **Token & Credential Handling:** Unintended leakage, plain-text exposure in logs, or mishandling of user OAuth/API keys stored locally via SQLite (`DesktopDataStore`).
- **Release & Auto-Updater Integrity:** Signature/checksum validation issues during installer downloads or updates.

## Out of Scope

- Content availability, uptime, or malicious behavior hosted entirely on third-party extension/addon servers outside this codebase.
- Bugs inside third-party `.cs3`, `.jar`, or `.apk` extensions themselves unless they exploit a flaw in CloudStream Desktop's sandbox or runtime.

> [!IMPORTANT]
> Only install third-party extensions, repositories, and Stremio addon manifests from sources you trust. While CloudStream Desktop enforces process-level AppContainer sandboxing on CloudStream and Mihon workers (and runs Stremio addons strictly as HTTP/JSON without executing plugin code), no runtime isolation can guarantee safety against every social-engineering or network-level risk from untrusted endpoints.
