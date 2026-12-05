package xyz.nulldev.androidcompat.webkit

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.net.http.SslCertificate
import android.os.Bundle
import android.os.Handler
import android.os.Message
import android.print.PrintDocumentAdapter
import android.util.SparseArray
import android.view.DragEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.DownloadListener
import android.webkit.ValueCallback
import android.webkit.WebBackForwardList
import android.webkit.WebChromeClient
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebView.HitTestResult
import android.webkit.WebView.PictureListener
import android.webkit.WebView.VisualStateCallback
import android.webkit.WebViewClient
import android.webkit.WebViewProvider
import android.webkit.WebViewProvider.ScrollDelegate
import android.webkit.WebViewProvider.ViewDelegate
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import app.cash.quickjs.QuickJs
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * Headless WebViewProvider for AppContainer workers (zero nested Chromium/CEF subprocesses).
 * Delegates URL loads to [onLoadUrlRequest] (bridged to host WebView2 over IPC) and evaluates
 * standalone JS snippets with QuickJs.
 */
class WorkerWebViewProvider(
    private val view: WebView,
) : WebViewProvider {

    companion object {
        @Volatile
        var onLoadUrlRequest: ((view: WebView, url: String, headers: Map<String, String>) -> Unit)? = null
    }

    private val settings = WorkerWebSettings()
    private var viewClient = WebViewClient()
    private var chromeClient = WebChromeClient()
    private var renderProcessClient: WebViewRenderProcessClient? = null
    private val jsInterfaces = ConcurrentHashMap<String, Any>()
    private var currentUrl: String? = null
    private var originalUrl: String? = null
    private var title: String? = null
    private var paused = false
    private val handler = Handler(view.webViewLooper)

    private val viewDelegate = object : ViewDelegate {
        override fun shouldDelayChildPressedState(): Boolean = false
        override fun onProvideVirtualStructure(structure: android.view.ViewStructure) {}
        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? = null
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {}
        override fun onInitializeAccessibilityEvent(event: AccessibilityEvent) {}
        override fun performAccessibilityAction(action: Int, arguments: Bundle): Boolean = false
        override fun setOverScrollMode(mode: Int) {}
        override fun setScrollBarStyle(style: Int) {}
        override fun onDrawVerticalScrollBar(canvas: Canvas, scrollBar: Drawable, l: Int, t: Int, r: Int, b: Int) {}
        override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {}
        override fun onWindowVisibilityChanged(visibility: Int) {}
        override fun onDraw(canvas: Canvas) {}
        override fun setLayoutParams(layoutParams: LayoutParams) {}
        override fun performLongClick(): Boolean = false
        override fun onConfigurationChanged(newConfig: Configuration) {}
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? = null
        override fun onDragEvent(event: DragEvent): Boolean = false
        override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean = false
        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = false
        override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = false
        override fun onAttachedToWindow() {}
        override fun onDetachedFromWindow() {}
        override fun onVisibilityChanged(changedView: View, visibility: Int) {}
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {}
        override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect) {}
        override fun setFrame(left: Int, top: Int, right: Int, bottom: Int): Boolean = false
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {}
        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {}
        override fun dispatchKeyEvent(event: KeyEvent): Boolean = false
        override fun onTouchEvent(ev: MotionEvent): Boolean = false
        override fun onHoverEvent(event: MotionEvent): Boolean = false
        override fun onGenericMotionEvent(event: MotionEvent): Boolean = false
        override fun onTrackballEvent(ev: MotionEvent): Boolean = false
        override fun requestFocus(direction: Int, previouslyFocusedRect: Rect): Boolean = false
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {}
        override fun requestChildRectangleOnScreen(child: View, rect: Rect, immediate: Boolean): Boolean = false
        override fun setBackgroundColor(color: Int) {}
        override fun setLayerType(layerType: Int, paint: Paint?) {}
        override fun preDispatchDraw(canvas: Canvas) {}
        override fun onStartTemporaryDetach() {}
        override fun onFinishTemporaryDetach() {}
        override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent) {}
        override fun getHandler(originalHandler: Handler): Handler = handler
        override fun findFocus(originalFocusedView: View): View = view
    }

    private val scrollDelegate = object : ScrollDelegate {
        override fun computeHorizontalScrollRange(): Int = 0
        override fun computeHorizontalScrollOffset(): Int = 0
        override fun computeVerticalScrollRange(): Int = 0
        override fun computeVerticalScrollOffset(): Int = 0
        override fun computeVerticalScrollExtent(): Int = 0
        override fun computeScroll() {}
    }

    override fun init(javaScriptInterfaces: MutableMap<String, Any>?, privateBrowsing: Boolean) {
        if (javaScriptInterfaces != null) {
            jsInterfaces.putAll(javaScriptInterfaces)
        }
    }

    override fun setHorizontalScrollbarOverlay(overlay: Boolean) {}
    override fun setVerticalScrollbarOverlay(overlay: Boolean) {}
    override fun overlayHorizontalScrollbar(): Boolean = false
    override fun overlayVerticalScrollbar(): Boolean = false
    override fun getVisibleTitleHeight(): Int = 0
    override fun getCertificate(): SslCertificate? = null
    override fun setCertificate(certificate: SslCertificate?) {}
    override fun savePassword(host: String?, username: String?, password: String?) {}
    override fun setHttpAuthUsernamePassword(host: String?, realm: String?, username: String?, password: String?) {}
    override fun getHttpAuthUsernamePassword(host: String?, realm: String?): Array<String>? = null
    override fun destroy() {
        jsInterfaces.clear()
    }

    override fun setNetworkAvailable(networkUp: Boolean) {}
    override fun saveState(outState: Bundle?): WebBackForwardList? = null
    override fun savePicture(b: Bundle?, dest: File?): Boolean = false
    override fun restorePicture(b: Bundle?, src: File?): Boolean = false
    override fun restoreState(inState: Bundle?): WebBackForwardList? = null

    override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
        currentUrl = url
        originalUrl = originalUrl ?: url
        val hook = onLoadUrlRequest
        if (hook != null) {
            hook.invoke(view, url, additionalHttpHeaders)
        } else {
            viewClient.onPageStarted(view, url, null)
            viewClient.onPageFinished(view, url)
        }
    }

    override fun loadUrl(url: String) {
        loadUrl(url, mutableMapOf())
    }

    override fun postUrl(url: String, postData: ByteArray?) {
        loadUrl(url, mutableMapOf())
    }

    override fun loadData(data: String?, mimeType: String?, encoding: String?) {}
    override fun loadDataWithBaseURL(baseUrl: String?, data: String?, mimeType: String?, encoding: String?, historyUrl: String?) {
        currentUrl = baseUrl ?: historyUrl
    }

    override fun evaluateJavaScript(script: String, resultCallback: ValueCallback<String>?) {
        val result = try {
            QuickJs.create().use { qjs ->
                jsInterfaces.forEach { (name, obj) -> qjs.set(name, Any::class.java, obj) }
                qjs.evaluate(script)?.toString()
            }
        } catch (_: Throwable) {
            null
        }
        resultCallback?.onReceiveValue(result)
    }

    override fun saveWebArchive(filename: String?) {}
    override fun saveWebArchive(basename: String?, autoname: Boolean, callback: ValueCallback<String>?) {
        callback?.onReceiveValue(null)
    }

    override fun stopLoading() {}
    override fun reload() {
        currentUrl?.let { loadUrl(it) }
    }

    override fun canGoBack(): Boolean = false
    override fun goBack() {}
    override fun canGoForward(): Boolean = false
    override fun goForward() {}
    override fun canGoBackOrForward(steps: Int): Boolean = false
    override fun goBackOrForward(steps: Int) {}
    override fun isPrivateBrowsingEnabled(): Boolean = false
    override fun pageUp(top: Boolean): Boolean = false
    override fun pageDown(bottom: Boolean): Boolean = false
    override fun insertVisualStateCallback(requestId: Long, callback: VisualStateCallback?) {}
    override fun clearView() {}
    override fun capturePicture(): Picture = Picture()
    override fun createPrintDocumentAdapter(documentName: String?): PrintDocumentAdapter? = null
    override fun getScale(): Float = 1f
    override fun setInitialScale(scaleInPercent: Int) {}
    override fun invokeZoomPicker() {}
    override fun getHitTestResult(): HitTestResult = HitTestResult()
    override fun requestFocusNodeHref(hrefMsg: Message?) {}
    override fun requestImageRef(msg: Message?) {}
    override fun getUrl(): String? = currentUrl
    override fun getOriginalUrl(): String? = originalUrl
    override fun getTitle(): String? = title
    override fun getFavicon(): Bitmap? = null
    override fun getTouchIconUrl(): String? = null
    override fun getProgress(): Int = 100
    override fun getContentHeight(): Int = 0
    override fun getContentWidth(): Int = 0
    override fun pauseTimers() {}
    override fun resumeTimers() {}
    override fun onPause() {
        paused = true
    }

    override fun onResume() {
        paused = false
    }

    override fun isPaused(): Boolean = paused
    override fun freeMemory() {}
    override fun clearCache(includeDiskFiles: Boolean) {}
    override fun clearFormData() {}
    override fun clearHistory() {}
    override fun clearSslPreferences() {}
    override fun copyBackForwardList(): WebBackForwardList? = null
    override fun setFindListener(listener: WebView.FindListener?) {}
    override fun findNext(forward: Boolean) {}
    override fun findAll(find: String?): Int = 0
    override fun findAllAsync(find: String?) {}
    override fun showFindDialog(text: String?, showIme: Boolean): Boolean = false
    override fun clearMatches() {}
    override fun documentHasImages(response: Message?) {}
    override fun setWebViewClient(client: WebViewClient?) {
        viewClient = client ?: WebViewClient()
    }

    override fun getWebViewClient(): WebViewClient = viewClient
    override fun getWebViewRenderProcess(): WebViewRenderProcess? = null
    override fun setWebViewRenderProcessClient(executor: Executor?, client: WebViewRenderProcessClient?) {
        renderProcessClient = client
    }

    override fun getWebViewRenderProcessClient(): WebViewRenderProcessClient? = renderProcessClient
    override fun setDownloadListener(listener: DownloadListener?) {}
    override fun setWebChromeClient(client: WebChromeClient?) {
        chromeClient = client ?: WebChromeClient()
    }

    override fun getWebChromeClient(): WebChromeClient = chromeClient
    override fun setPictureListener(listener: PictureListener?) {}
    override fun addJavascriptInterface(obj: Any?, interfaceName: String?) {
        if (obj != null && !interfaceName.isNullOrBlank()) {
            jsInterfaces[interfaceName] = obj
        }
    }

    override fun removeJavascriptInterface(interfaceName: String?) {
        if (!interfaceName.isNullOrBlank()) {
            jsInterfaces.remove(interfaceName)
        }
    }

    override fun createWebMessageChannel(): Array<WebMessagePort> = emptyArray()
    override fun postMessageToMainFrame(message: WebMessage?, targetOrigin: Uri?) {}
    override fun getSettings(): WebSettings = settings
    override fun setMapTrackballToArrowKeys(setMap: Boolean) {}
    override fun flingScroll(vx: Int, vy: Int) {}
    override fun getZoomControls(): View? = null
    override fun canZoomIn(): Boolean = false
    override fun canZoomOut(): Boolean = false
    override fun zoomBy(zoomFactor: Float): Boolean = false
    override fun zoomIn(): Boolean = false
    override fun zoomOut(): Boolean = false
    override fun dumpViewHierarchyWithProperties(out: BufferedWriter?, level: Int) {}
    override fun findHierarchyView(className: String?, hashCode: Int): View? = null
    override fun setRendererPriorityPolicy(rendererRequestedPriority: Int, waivedWhenNotVisible: Boolean) {}
    override fun getRendererRequestedPriority(): Int = 0
    override fun getRendererPriorityWaivedWhenNotVisible(): Boolean = false
    override fun getViewDelegate(): ViewDelegate = viewDelegate
    override fun getScrollDelegate(): ScrollDelegate = scrollDelegate
    override fun notifyFindDialogDismissed() {}
}
