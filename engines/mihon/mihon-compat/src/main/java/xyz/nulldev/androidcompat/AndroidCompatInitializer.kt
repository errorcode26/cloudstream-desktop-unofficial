package xyz.nulldev.androidcompat

import android.webkit.WebView
import xyz.nulldev.androidcompat.config.MihonCompatConfig
import xyz.nulldev.androidcompat.webkit.WorkerWebViewProvider
import java.io.File

/**
 * Initializes the Android compatibility module using worker-scoped directories.
 */
class AndroidCompatInitializer {
    fun init(compatRootDir: File? = null) {
        if (compatRootDir != null) {
            MihonCompatConfig.configureRootDir(compatRootDir)
        }

        WebView.setProviderFactory { view: WebView -> WorkerWebViewProvider(view) }

        System.setProperty(
            "http.agent",
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        )
    }
}
