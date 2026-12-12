package com.lagradost.cloudstream3.desktop.sandbox.worker

internal object LinuxSandboxGuard {
    @JvmStatic
    external fun installSeccompFilter(): Boolean

    fun lockdownOrFail() {
        val preloadPath = System.getProperty("cloudstream.linux.sandbox.preload")?.takeIf { it.isNotBlank() }
        if (preloadPath != null) {
            System.load(preloadPath)
        } else {
            System.loadLibrary("cs3_linux_sandbox")
        }
        check(installSeccompFilter()) {
            "Linux seccomp TSYNC filter refused activation."
        }
    }
}
