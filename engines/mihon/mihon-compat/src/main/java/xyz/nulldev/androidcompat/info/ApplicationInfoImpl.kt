package xyz.nulldev.androidcompat.info

import android.content.pm.ApplicationInfo
import xyz.nulldev.androidcompat.config.MihonCompatConfig

class ApplicationInfoImpl : ApplicationInfo() {
    val debug: Boolean
        get() = MihonCompatConfig.debug

    init {
        super.packageName = MihonCompatConfig.packageName
    }
}
