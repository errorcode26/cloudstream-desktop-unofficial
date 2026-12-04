package com.lagradost.cloudstream3.desktop.init

import ch.qos.logback.core.PropertyDefinerBase
import com.lagradost.common.platform.PlatformPaths

class DesktopLogDirectory : PropertyDefinerBase() {
    override fun getPropertyValue(): String = PlatformPaths.logsDir.absolutePath
}
