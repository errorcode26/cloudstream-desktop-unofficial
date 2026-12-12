package com.lagradost.cloudstream3.desktop.os.linux

import com.lagradost.cloudstream3.desktop.os.linux.browser.LinuxBrowserBackend
import com.lagradost.cloudstream3.desktop.os.linux.player.LinuxPlayerNativeHost
import com.lagradost.cloudstream3.desktop.os.linux.sandbox.LinuxSandboxBackend
import com.lagradost.cloudstream3.desktop.os.linux.window.LinuxPlatformHostServices
import com.lagradost.cloudstream3.desktop.os.linux.window.LinuxPlatformWindowBackend
import com.lagradost.cloudstream3.desktop.platform.PlatformBackendProvider
import com.lagradost.cloudstream3.desktop.platform.PlatformHostServices
import com.lagradost.cloudstream3.desktop.platform.PlatformWindowBackend
import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserBackend
import com.lagradost.cloudstream3.desktop.platform.browser.PosixCookieVaultBackend
import com.lagradost.cloudstream3.desktop.platform.browser.SecureCookieVaultBackend
import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.common.platform.PlatformPaths

class LinuxPlatformBackendProvider : PlatformBackendProvider {
    override val supportedOS: PlatformPaths.OS = PlatformPaths.OS.LINUX

    override fun createWindowBackend(): PlatformWindowBackend = LinuxPlatformWindowBackend()
    override fun createHostServices(): PlatformHostServices = LinuxPlatformHostServices
    override fun createSandboxBackend(): SandboxedWorkerBackend = LinuxSandboxBackend
    override fun createPlayerNativeHost(): PlayerNativeHost = LinuxPlayerNativeHost
    override fun createBrowserBackend(): EmbeddedBrowserBackend = LinuxBrowserBackend
    override fun createCookieVault(): SecureCookieVaultBackend = PosixCookieVaultBackend
}
