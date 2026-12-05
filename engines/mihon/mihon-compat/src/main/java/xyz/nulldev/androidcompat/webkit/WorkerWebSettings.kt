package xyz.nulldev.androidcompat.webkit

import android.webkit.WebSettings

class WorkerWebSettings : WebSettings() {
    private var navDumps = false
    private var supportZoomFlag = false
    private var mediaPlaybackRequiresUserGesture = true
    private var builtInZoomControls = false
    private var displayZoomControls = true
    private var allowFileAccess = true
    private var allowContentAccess = true
    private var pluginsEnabled = false
    private var loadWithOverviewMode = false
    private var enableSmoothTransition = false
    private var useWebViewBackgroundForOverscrollBackground = false
    private var saveFormData = true
    private var savePassword = false
    private var acceptThirdPartyCookies = true
    private var lightTouchEnabled = false
    private var useWideViewPort = true
    private var supportMultipleWindows = false
    private var loadsImagesAutomatically = true
    private var blockNetworkImage = false
    private var blockNetworkLoads = false
    private var javaScriptEnabled = true
    private var allowUniversalAccessFromFileURLs = false
    private var allowFileAccessFromFileURLs = false
    private var domStorageEnabled = true
    private var geolocationEnabled = true
    private var javaScriptCanOpenWindowsAutomatically = false
    private var needInitialFocus = false
    private var offscreenPreRaster = false
    private var videoOverlayForEmbeddedEncryptedVideoEnabled = false
    private var safeBrowsingEnabled = true

    private var textZoom = 100
    private var minimumFontSize = 8
    private var minimumLogicalFontSize = 8
    private var defaultFontSize = 16
    private var defaultFixedFontSize = 13
    private var cacheMode = LOAD_DEFAULT
    private var mixedContentMode = MIXED_CONTENT_ALWAYS_ALLOW
    private var disabledActionModeMenuItems = 0

    private var databasePath: String? = null
    private var defaultTextEncodingName: String? = "UTF-8"
    private var userAgentString: String? = null
    private var standardFontFamily: String? = null
    private var fixedFontFamily: String? = null
    private var sansSerifFontFamily: String? = null
    private var serifFontFamily: String? = null
    private var cursiveFontFamily: String? = null
    private var fantasyFontFamily: String? = null

    private var defaultZoom: ZoomDensity? = null
    private var layoutAlgorithm: LayoutAlgorithm? = null
    private var pluginState: PluginState? = null

    @Deprecated("Deprecated in Java")
    override fun setNavDump(enabled: Boolean) {
        navDumps = enabled
    }

    @Deprecated("Deprecated in Java")
    override fun getNavDump(): Boolean = navDumps

    override fun setSupportZoom(support: Boolean) {
        supportZoomFlag = support
    }

    override fun supportZoom(): Boolean = supportZoomFlag

    override fun setMediaPlaybackRequiresUserGesture(require: Boolean) {
        mediaPlaybackRequiresUserGesture = require
    }

    override fun getMediaPlaybackRequiresUserGesture(): Boolean = mediaPlaybackRequiresUserGesture

    override fun setBuiltInZoomControls(enabled: Boolean) {
        builtInZoomControls = enabled
    }

    override fun getBuiltInZoomControls(): Boolean = builtInZoomControls

    override fun setDisplayZoomControls(enabled: Boolean) {
        displayZoomControls = enabled
    }

    override fun getDisplayZoomControls(): Boolean = displayZoomControls

    override fun setAllowFileAccess(allow: Boolean) {
        allowFileAccess = allow
    }

    override fun getAllowFileAccess(): Boolean = allowFileAccess

    override fun setAllowContentAccess(allow: Boolean) {
        allowContentAccess = allow
    }

    override fun getAllowContentAccess(): Boolean = allowContentAccess

    override fun setLoadWithOverviewMode(overview: Boolean) {
        loadWithOverviewMode = overview
    }

    override fun getLoadWithOverviewMode(): Boolean = loadWithOverviewMode

    @Deprecated("Deprecated in Java")
    override fun setPluginsEnabled(flag: Boolean) {
        pluginsEnabled = flag
    }

    @Deprecated("Deprecated in Java")
    override fun getPluginsEnabled(): Boolean = pluginsEnabled

    @Deprecated("Deprecated in Java")
    override fun setEnableSmoothTransition(enable: Boolean) {
        enableSmoothTransition = enable
    }

    @Deprecated("Deprecated in Java")
    override fun enableSmoothTransition(): Boolean = enableSmoothTransition

    @Deprecated("Deprecated in Java")
    override fun setUseWebViewBackgroundForOverscrollBackground(view: Boolean) {
        useWebViewBackgroundForOverscrollBackground = view
    }

    @Deprecated("Deprecated in Java")
    override fun getUseWebViewBackgroundForOverscrollBackground(): Boolean = useWebViewBackgroundForOverscrollBackground

    @Deprecated("Deprecated in Java")
    override fun setSaveFormData(save: Boolean) {
        saveFormData = save
    }

    @Deprecated("Deprecated in Java")
    override fun getSaveFormData(): Boolean = saveFormData

    @Deprecated("Deprecated in Java")
    override fun setSavePassword(save: Boolean) {
        savePassword = save
    }

    @Deprecated("Deprecated in Java")
    override fun getSavePassword(): Boolean = savePassword

    override fun setTextZoom(textZoom: Int) {
        this.textZoom = textZoom
    }

    override fun getTextZoom(): Int = textZoom

    @Deprecated("Deprecated in Java")
    override fun setDefaultZoom(zoom: ZoomDensity?) {
        defaultZoom = zoom
    }

    override fun setAcceptThirdPartyCookies(accept: Boolean) {
        acceptThirdPartyCookies = accept
    }

    override fun getAcceptThirdPartyCookies(): Boolean = acceptThirdPartyCookies

    @Deprecated("Deprecated in Java")
    override fun getDefaultZoom(): ZoomDensity? = defaultZoom

    @Deprecated("Deprecated in Java")
    override fun setLightTouchEnabled(enabled: Boolean) {
        lightTouchEnabled = enabled
    }

    @Deprecated("Deprecated in Java")
    override fun getLightTouchEnabled(): Boolean = lightTouchEnabled

    @Deprecated("Deprecated in Java")
    override fun setUserAgent(ua: Int) {}

    @Deprecated("Deprecated in Java")
    override fun getUserAgent(): Int = 0

    override fun setUseWideViewPort(use: Boolean) {
        useWideViewPort = use
    }

    override fun getUseWideViewPort(): Boolean = useWideViewPort

    override fun setSupportMultipleWindows(support: Boolean) {
        supportMultipleWindows = support
    }

    override fun supportMultipleWindows(): Boolean = supportMultipleWindows

    override fun setLayoutAlgorithm(l: LayoutAlgorithm?) {
        layoutAlgorithm = l
    }

    override fun getLayoutAlgorithm(): LayoutAlgorithm? = layoutAlgorithm

    override fun setStandardFontFamily(font: String?) {
        standardFontFamily = font
    }

    override fun getStandardFontFamily(): String? = standardFontFamily

    override fun setFixedFontFamily(font: String?) {
        fixedFontFamily = font
    }

    override fun getFixedFontFamily(): String? = fixedFontFamily

    override fun setSansSerifFontFamily(font: String?) {
        sansSerifFontFamily = font
    }

    override fun getSansSerifFontFamily(): String? = sansSerifFontFamily

    override fun setSerifFontFamily(font: String?) {
        serifFontFamily = font
    }

    override fun getSerifFontFamily(): String? = serifFontFamily

    override fun setCursiveFontFamily(font: String?) {
        cursiveFontFamily = font
    }

    override fun getCursiveFontFamily(): String? = cursiveFontFamily

    override fun setFantasyFontFamily(font: String?) {
        fantasyFontFamily = font
    }

    override fun getFantasyFontFamily(): String? = fantasyFontFamily

    override fun setMinimumFontSize(size: Int) {
        minimumFontSize = size
    }

    override fun getMinimumFontSize(): Int = minimumFontSize

    override fun setMinimumLogicalFontSize(size: Int) {
        minimumLogicalFontSize = size
    }

    override fun getMinimumLogicalFontSize(): Int = minimumLogicalFontSize

    override fun setDefaultFontSize(size: Int) {
        defaultFontSize = size
    }

    override fun getDefaultFontSize(): Int = defaultFontSize

    override fun setDefaultFixedFontSize(size: Int) {
        defaultFixedFontSize = size
    }

    override fun getDefaultFixedFontSize(): Int = defaultFixedFontSize

    override fun setLoadsImagesAutomatically(flag: Boolean) {
        loadsImagesAutomatically = flag
    }

    override fun getLoadsImagesAutomatically(): Boolean = loadsImagesAutomatically

    override fun setBlockNetworkImage(flag: Boolean) {
        blockNetworkImage = flag
    }

    override fun getBlockNetworkImage(): Boolean = blockNetworkImage

    override fun setBlockNetworkLoads(flag: Boolean) {
        blockNetworkLoads = flag
    }

    override fun getBlockNetworkLoads(): Boolean = blockNetworkLoads

    override fun setJavaScriptEnabled(flag: Boolean) {
        javaScriptEnabled = flag
    }

    override fun getJavaScriptEnabled(): Boolean = javaScriptEnabled

    @Deprecated("Deprecated in Java")
    override fun setAllowUniversalAccessFromFileURLs(flag: Boolean) {
        allowUniversalAccessFromFileURLs = flag
    }

    override fun getAllowUniversalAccessFromFileURLs(): Boolean = allowUniversalAccessFromFileURLs

    @Deprecated("Deprecated in Java")
    override fun setAllowFileAccessFromFileURLs(flag: Boolean) {
        allowFileAccessFromFileURLs = flag
    }

    override fun getAllowFileAccessFromFileURLs(): Boolean = allowFileAccessFromFileURLs

    @Deprecated("Deprecated in Java")
    override fun setPluginState(state: PluginState?) {
        pluginState = state
    }

    @Deprecated("Deprecated in Java")
    override fun getPluginState(): PluginState? = pluginState

    @Deprecated("Deprecated in Java")
    override fun setDatabasePath(databasePath: String?) {
        this.databasePath = databasePath
    }

    @Deprecated("Deprecated in Java")
    override fun getDatabasePath(): String = databasePath ?: ""

    @Deprecated("Deprecated in Java")
    override fun setGeolocationDatabasePath(databasePath: String?) {}

    @Deprecated("Deprecated in Java")
    override fun setAppCacheEnabled(flag: Boolean) {}

    @Deprecated("Deprecated in Java")
    override fun setAppCachePath(appCachePath: String?) {}

    @Deprecated("Deprecated in Java")
    override fun setAppCacheMaxSize(appCacheMaxSize: Long) {}

    @Deprecated("Deprecated in Java")
    override fun setDatabaseEnabled(flag: Boolean) {}

    @Deprecated("Deprecated in Java")
    override fun getDatabaseEnabled(): Boolean = true

    override fun setDomStorageEnabled(flag: Boolean) {
        domStorageEnabled = flag
    }

    override fun getDomStorageEnabled(): Boolean = domStorageEnabled

    override fun setGeolocationEnabled(flag: Boolean) {
        geolocationEnabled = flag
    }

    override fun setJavaScriptCanOpenWindowsAutomatically(flag: Boolean) {
        javaScriptCanOpenWindowsAutomatically = flag
    }

    override fun getJavaScriptCanOpenWindowsAutomatically(): Boolean = javaScriptCanOpenWindowsAutomatically

    override fun setDefaultTextEncodingName(encoding: String?) {
        defaultTextEncodingName = encoding
    }

    override fun getDefaultTextEncodingName(): String = defaultTextEncodingName ?: "UTF-8"

    override fun setUserAgentString(ua: String?) {
        userAgentString = ua
    }

    override fun getUserAgentString(): String =
        userAgentString ?: System.getProperty("http.agent")
            ?: "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    override fun setNeedInitialFocus(flag: Boolean) {
        needInitialFocus = flag
    }

    @Deprecated("Deprecated in Java")
    override fun setRenderPriority(priority: RenderPriority?) {}

    override fun setCacheMode(mode: Int) {
        cacheMode = mode
    }

    override fun getCacheMode(): Int = cacheMode

    override fun setMixedContentMode(mode: Int) {
        mixedContentMode = mode
    }

    override fun getMixedContentMode(): Int = mixedContentMode

    override fun setOffscreenPreRaster(enabled: Boolean) {
        offscreenPreRaster = enabled
    }

    override fun getOffscreenPreRaster(): Boolean = offscreenPreRaster

    override fun setVideoOverlayForEmbeddedEncryptedVideoEnabled(embed: Boolean) {
        videoOverlayForEmbeddedEncryptedVideoEnabled = embed
    }

    override fun getVideoOverlayForEmbeddedEncryptedVideoEnabled(): Boolean = videoOverlayForEmbeddedEncryptedVideoEnabled

    override fun setSafeBrowsingEnabled(enabled: Boolean) {
        safeBrowsingEnabled = enabled
    }

    override fun getSafeBrowsingEnabled(): Boolean = safeBrowsingEnabled

    override fun setDisabledActionModeMenuItems(menuItems: Int) {
        disabledActionModeMenuItems = menuItems
    }

    override fun getDisabledActionModeMenuItems(): Int = disabledActionModeMenuItems
}
