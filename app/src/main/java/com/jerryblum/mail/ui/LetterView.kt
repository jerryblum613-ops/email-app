package com.jerryblum.mail.ui

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.jerryblum.mail.Graph
import com.jerryblum.mail.R
import com.jerryblum.mail.graph
import com.jerryblum.mail.parse.Html
import kotlinx.coroutines.runBlocking
import okhttp3.CacheControl
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLDecoder

/**
 * Shows designed mail. The page has no scripts, storage or network of its own. The only thing it
 * may ask for is a picture, and that request passes through [Pictures].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LetterView(html: String, messageId: String, pictures: Boolean, onLink: (String) -> Unit, modifier: Modifier = Modifier) {
    val palette = colors
    val zoom = (LocalDensity.current.fontScale * 100).toInt()
    val link by rememberUpdatedState(onLink)
    val app = LocalContext.current.applicationContext
    val page = remember(html, palette) { page(html, palette) }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setBackgroundColor(AndroidColor.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                overScrollMode = WebView.OVER_SCROLL_NEVER
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    setGeolocationEnabled(false)
                    useWideViewPort = true
                    loadWithOverviewMode = true
                }
                // Some web views claim this and then refuse. A light page is better than no page.
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true) }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        link(request.url.toString())
                        return true
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                        Pictures.answer(app.graph, messageId, request.url.toString(), view.tag == true)
                }
            }
        },
        update = { view ->
            val key = page.hashCode() to pictures
            if (view.getTag(R.id.shown_page) != key) {
                view.setTag(R.id.shown_page, key)
                view.tag = pictures
                view.settings.textZoom = zoom
                view.loadDataWithBaseURL("https://letter.mail.invalid/", page, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.stopLoading(); it.destroy() },
    )
}

private fun page(html: String, p: Palette): String {
    fun hex(c: androidx.compose.ui.graphics.Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)
    val head = """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: data:; style-src 'unsafe-inline'">
<meta name="viewport" content="width=device-width">
<style>:root{color-scheme:light dark}html{background:${hex(p.paper)};color:${hex(p.ink)}}
body{margin:0;padding:0 ${if ("<table" in html) 0 else 24}px;font-family:sans-serif;line-height:1.5;overflow-wrap:anywhere}img{max-width:100%;height:auto}a{color:${hex(p.accentText)}}</style>"""
    val at = html.indexOf("<head>")
    return if (at >= 0) html.substring(0, at + 6) + head + html.substring(at + 6) else "<html><head>$head</head><body>$html</body></html>"
}

object Pictures {
    private val none get() = WebResourceResponse("image/gif", null, 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    /** Runs on the WebView's own worker thread, so waiting here never holds up the screen. */
    fun answer(graph: Graph, messageId: String, url: String, allowed: Boolean): WebResourceResponse = runCatching {
        val inline = "https://${Html.INLINE_HOST}/"
        if (url.startsWith(inline, true)) {
            val cid = URLDecoder.decode(url.drop(inline.length).replace("+", "%2B"), "UTF-8")
            val file = runBlocking {
                val a = graph.repo.dao.attachments(messageId).firstOrNull { it.cid.equals(cid, true) } ?: return@runBlocking null
                a.mime to graph.repo.download(a.key)
            } ?: return none
            return if (file.first.startsWith("image/")) WebResourceResponse(file.first, null, file.second.inputStream()) else none
        }
        if (!allowed) return none
        val (type, bytes) = fetch(graph, url) ?: return none
        WebResourceResponse(type, null, ByteArrayInputStream(bytes))
    }.getOrDefault(none)

    /** Only pictures, only over https, never a known tracker. Works offline once seen. */
    fun fetch(graph: Graph, url: String): Pair<String, ByteArray>? {
        if (!url.startsWith("https://") || Html.isTracker(url)) return null
        val request = Request.Builder().url(url).cacheControl(if (graph.online.value) CacheControl.Builder().build() else CacheControl.FORCE_CACHE).build()
        return graph.pictures.newCall(request).execute().use { r ->
            val type = r.body.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty()
            if (!r.isSuccessful || !type.startsWith("image/") || r.body.contentLength() > 15_000_000) null else type to r.body.bytes()
        }
    }

    /** Product pictures for parcels, scaled down and kept in the app's own cache. */
    fun thumbnail(graph: Graph, cache: File, url: String, px: Int): android.graphics.Bitmap? = runCatching {
        val dir = File(cache, "thumbs").apply { mkdirs() }
        val file = File(dir, Integer.toHexString(url.hashCode()) + "-$px")
        if (!file.exists()) {
            val bytes = fetch(graph, url)?.second ?: return null
            val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
            // Anything this small is a spacer or a pixel, not a product.
            if (size.outWidth < 40 || size.outHeight < 40) return null
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(size.outWidth, size.outHeight) / px) }
            val image = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            file.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        android.graphics.BitmapFactory.decodeFile(file.path)
    }.getOrNull()
}
