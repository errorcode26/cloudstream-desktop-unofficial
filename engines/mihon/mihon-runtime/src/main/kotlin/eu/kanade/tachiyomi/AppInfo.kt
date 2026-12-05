package eu.kanade.tachiyomi

import suwayomi.tachidesk.manga.impl.util.storage.ImageUtil

/**
 * Runtime host metadata exposed to loaded extensions.
 */
object AppInfo {
    const val VERSION_CODE = 140
    const val VERSION_NAME = "0.14.0"

    fun getVersionCode(): Int = VERSION_CODE

    fun getVersionName(): String = VERSION_NAME

    fun getSupportedImageMimeTypes(): List<String> = ImageUtil.ImageType.entries.map { it.mime }
}
