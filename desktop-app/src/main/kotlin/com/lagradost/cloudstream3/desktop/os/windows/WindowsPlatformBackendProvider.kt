package com.lagradost.cloudstream3.desktop.os.windows

import com.lagradost.cloudstream3.desktop.os.windows.player.WindowsPlayerNativeHost
import com.lagradost.cloudstream3.desktop.os.windows.sandbox.WindowsAppContainerBackend
import com.lagradost.cloudstream3.desktop.os.windows.webview.WindowsBrowserBackend
import com.lagradost.cloudstream3.desktop.os.windows.webview.WindowsDpapiCookieProtector
import com.lagradost.cloudstream3.desktop.os.windows.webview.WindowsDpapiVaultAdapter
import com.lagradost.cloudstream3.desktop.os.windows.window.WindowsPlatformHostServices
import com.lagradost.cloudstream3.desktop.os.windows.window.WindowsPlatformWindowBackend
import com.lagradost.cloudstream3.desktop.platform.PlatformBackendProvider
import com.lagradost.cloudstream3.desktop.platform.PlatformHostServices
import com.lagradost.cloudstream3.desktop.platform.PlatformWindowBackend
import com.lagradost.cloudstream3.desktop.platform.browser.CookieByteProtector
import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserBackend
import com.lagradost.cloudstream3.desktop.platform.browser.SecureCookieVaultBackend
import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.common.platform.PlatformPaths

class WindowsPlatformBackendProvider : PlatformBackendProvider {
    override val supportedOS: PlatformPaths.OS = PlatformPaths.OS.WINDOWS

    override fun createWindowBackend(): PlatformWindowBackend = WindowsPlatformWindowBackend()
    override fun createHostServices(): PlatformHostServices = WindowsPlatformHostServices
    override fun createSandboxBackend(): SandboxedWorkerBackend = WindowsAppContainerBackend
    override fun createPlayerNativeHost(): PlayerNativeHost = WindowsPlayerNativeHost
    override fun createBrowserBackend(): EmbeddedBrowserBackend = WindowsBrowserBackend
    override fun createCookieVault(): SecureCookieVaultBackend = WindowsDpapiVaultAdapter
    override fun createCookieProtector(): CookieByteProtector = WindowsDpapiCookieProtector
}
