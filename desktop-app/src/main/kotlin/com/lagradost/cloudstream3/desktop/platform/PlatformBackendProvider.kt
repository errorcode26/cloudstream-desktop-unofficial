package com.lagradost.cloudstream3.desktop.platform

import com.lagradost.cloudstream3.desktop.platform.browser.CookieByteProtector
import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserBackend
import com.lagradost.cloudstream3.desktop.platform.browser.PosixOwnerOnlyCookieProtector
import com.lagradost.cloudstream3.desktop.platform.browser.SecureCookieVaultBackend
import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.common.platform.PlatformPaths
import java.util.ServiceLoader

interface PlatformBackendProvider {
    val supportedOS: PlatformPaths.OS
    fun createWindowBackend(): PlatformWindowBackend
    fun createHostServices(): PlatformHostServices
    fun createSandboxBackend(): SandboxedWorkerBackend
    fun createPlayerNativeHost(): PlayerNativeHost
    fun createBrowserBackend(): EmbeddedBrowserBackend
    fun createCookieVault(): SecureCookieVaultBackend
    fun createCookieProtector(): CookieByteProtector = PosixOwnerOnlyCookieProtector
}

internal object PlatformBackendRegistry {
    val activeProvider: PlatformBackendProvider? by lazy {
        val os = PlatformPaths.currentOS
        ServiceLoader.load(PlatformBackendProvider::class.java)
            .firstOrNull { it.supportedOS == os }
    }
}
