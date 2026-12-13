package com.pitchpulse.app.ui.components

import android.graphics.Color as AndroidColor
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val INTRO_FINISHED = "pitchpulse-intro://complete"

@Composable
internal fun StartupAnimation(onFinished: () -> Unit) {
    val context = LocalContext.current
    var html by remember { mutableStateOf<String?>(null) }
    var pageVisible by remember { mutableStateOf(false) }
    BackHandler(onBack = onFinished)

    LaunchedEffect(Unit) {
        html = withContext(Dispatchers.IO) {
            runCatching { context.assets.open("startup/intro.html").bufferedReader().use { it.readText() } }.getOrNull()
        }
        if (html == null) {
            onFinished()
        } else {
            delay(4200L)
            onFinished()
        }
    }

    Box(Modifier.fillMaxSize()) {
        html?.let { content ->
            AndroidView(
                factory = { viewContext ->
                    WebView(viewContext).apply {
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        settings.apply {
                            javaScriptEnabled = true
                            blockNetworkLoads = true
                            allowFileAccess = false
                            allowContentAccess = false
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageCommitVisible(view: WebView, url: String) {
                                pageVisible = true
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (request.isForMainFrame && request.url.toString() == INTRO_FINISHED) onFinished()
                                return true
                            }

                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                onFinished()
                                return true
                            }
                        }
                        loadDataWithBaseURL("https://appassets.androidplatform.net/", content, "text/html", "UTF-8", null)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.destroy() },
            )
        }
        if (!pageVisible) Box(Modifier.fillMaxSize().background(Color(0xFF050607)))
    }
}
