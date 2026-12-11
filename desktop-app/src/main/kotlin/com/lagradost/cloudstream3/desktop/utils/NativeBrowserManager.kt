package com.lagradost.cloudstream3.desktop.utils

import com.lagradost.cloudstream3.desktop.platform.DesktopPlatformHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

object NativeBrowserManager {

    private val _systemBrowser = MutableStateFlow<String?>(null)
    val systemBrowser = _systemBrowser.asStateFlow()

    private val _systemBrowserExecutable = MutableStateFlow<File?>(null)
    val systemBrowserExecutable = _systemBrowserExecutable.asStateFlow()

    init {
        checkInstalled()
    }

    private fun checkInstalled() {
        val installed = DesktopPlatformHost.services.chromiumBrowserCandidates()
            .firstOrNull { it.executable.exists() }
        _systemBrowser.value = installed?.family
        _systemBrowserExecutable.value = installed?.executable
    }
}
