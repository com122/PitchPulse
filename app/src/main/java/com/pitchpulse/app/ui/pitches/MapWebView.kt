package com.pitchpulse.app.ui.pitches

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray

/** Callbacks from the Leaflet page. Invoked on the JavaBridge thread, re-posted to main. */
class MapJsBridge(
    private val onReady: () -> Unit,
    private val onClick: (Double, Double, String) -> Unit,
    private val onTiles: (Boolean) -> Unit,
    private val onCornersMoved: (List<Pair<Double, Double>>, String) -> Unit = { _, _ -> },
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onReady() { main.post { onReady.invoke() } }

    @JavascriptInterface
    fun onMapClick(lat: Double, lng: Double, layer: String) { main.post { onClick(lat, lng, layer) } }

    @JavascriptInterface
    fun onTileStatus(ok: Boolean, @Suppress("UNUSED_PARAMETER") errors: Int) { main.post { onTiles(ok) } }

    @JavascriptInterface
    fun onCornersMoved(json: String, layer: String) {
        val pts = runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { i ->
                val item = arr.getJSONArray(i)
                item.getDouble(0) to item.getDouble(1)
            }
        }.getOrNull() ?: return
        main.post { onCornersMoved.invoke(pts, layer) }
    }
}

/**
 * Leaflet map bundled in assets (served via WebViewAssetLoader from an https origin so tile
 * servers receive a proper Referer). Explicitly enforces MATCH_PARENT layout params and calls
 * `PP.invalidate()` on every layout/size transition to prevent zero-height map containers.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MapWebView(
    modifier: Modifier,
    layerId: String,
    centerLat: Double,
    centerLng: Double,
    overlayJson: String,
    /** Each increment zooms the map to the current rectangle. */
    fitRequest: Int,
    onMapClick: (Double, Double, String) -> Unit,
    onTileStatus: (Boolean) -> Unit,
    panLat: Double? = null,
    panLng: Double? = null,
    panRequest: Int = 0,
    userLat: Double? = null,
    userLng: Double? = null,
    userAcc: Float? = null,
    reloadRequest: Int = 0,
    zoomInRequest: Int = 0,
    zoomOutRequest: Int = 0,
    tapToAdd: Boolean = false,
    pickCenterRequest: Int = 0,
    walkTrackJson: String = "[]",
    onCornersMoved: (List<Pair<Double, Double>>, String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    val clickCb = rememberUpdatedState(onMapClick)
    val tilesCb = rememberUpdatedState(onTileStatus)
    val movedCb = rememberUpdatedState(onCornersMoved)

    val webView = remember {
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)
            }
            addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val newW = right - left
                val newH = bottom - top
                val oldW = oldRight - oldLeft
                val oldH = oldBottom - oldTop
                if (newW > 0 && newH > 0 && (newW != oldW || newH != oldH)) {
                    v.post {
                        (v as? WebView)?.evaluateJavascript("if(window.PP){PP.invalidate();}", null)
                    }
                }
            }
            addJavascriptInterface(
                MapJsBridge(
                    onReady = { ready = true },
                    onClick = { lat, lng, layer -> clickCb.value(lat, lng, layer) },
                    onTiles = { tilesCb.value(it) },
                    onCornersMoved = { pts, layer -> movedCb.value(pts, layer) },
                ),
                "Android",
            )
            loadUrl("https://appassets.androidplatform.net/assets/map/index.html")
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.removeJavascriptInterface("Android")
            webView.destroy()
        }
    }

    LaunchedEffect(ready, layerId) {
        if (!ready) return@LaunchedEffect
        webView.evaluateJavascript("PP.setLayer('$layerId');", null)
        if (fitRequest > 0) {
            webView.evaluateJavascript("PP.setOverlay($overlayJson); PP.fit();", null)
        } else {
            webView.evaluateJavascript("PP.setView($centerLat, $centerLng, 18);", null)
        }
    }

    LaunchedEffect(ready, overlayJson) {
        if (!ready) return@LaunchedEffect
        webView.evaluateJavascript("PP.setOverlay($overlayJson);", null)
    }

    LaunchedEffect(ready, fitRequest) {
        if (!ready || fitRequest == 0) return@LaunchedEffect
        webView.evaluateJavascript("PP.setOverlay($overlayJson); PP.fit();", null)
    }

    LaunchedEffect(ready, panRequest) {
        if (!ready || panRequest == 0 || panLat == null || panLng == null) return@LaunchedEffect
        webView.evaluateJavascript("PP.setView($panLat, $panLng, 18);", null)
    }

    LaunchedEffect(ready, layerId, userLat, userLng, userAcc) {
        if (!ready) return@LaunchedEffect
        if (userLat != null && userLng != null) {
            val acc = userAcc ?: 12f
            webView.evaluateJavascript("PP.setUserLocation($userLat, $userLng, $acc);", null)
        } else {
            webView.evaluateJavascript("PP.setUserLocation(null, null, null);", null)
        }
    }

    LaunchedEffect(ready, reloadRequest) {
        if (!ready || reloadRequest == 0) return@LaunchedEffect
        webView.evaluateJavascript("PP.reloadTiles();", null)
    }

    LaunchedEffect(ready, zoomInRequest) {
        if (!ready || zoomInRequest == 0) return@LaunchedEffect
        webView.evaluateJavascript("PP.zoomIn();", null)
    }

    LaunchedEffect(ready, zoomOutRequest) {
        if (!ready || zoomOutRequest == 0) return@LaunchedEffect
        webView.evaluateJavascript("PP.zoomOut();", null)
    }

    LaunchedEffect(ready, tapToAdd) {
        if (!ready) return@LaunchedEffect
        webView.evaluateJavascript("PP.setTapToAdd($tapToAdd);", null)
    }

    LaunchedEffect(ready, pickCenterRequest) {
        if (!ready || pickCenterRequest == 0) return@LaunchedEffect
        webView.evaluateJavascript("PP.pickCenter();", null)
    }

    LaunchedEffect(ready, walkTrackJson) {
        if (!ready) return@LaunchedEffect
        webView.evaluateJavascript("PP.setWalkTrack($walkTrackJson);", null)
    }

    AndroidView(
        factory = { webView },
        update = { v ->
            if (v.visibility == View.VISIBLE && v.height > 0) {
                v.evaluateJavascript("if(window.PP){PP.invalidate();}", null)
            }
        },
        modifier = modifier,
    )
}
