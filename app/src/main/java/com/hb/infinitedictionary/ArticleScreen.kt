package com.hb.infinitedictionary

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

/**
 * Pages and images are served from encyclopedia.db under Android's address reserved for app content; nothing
 * ever leaves the phone (the app has no network permission). The page itself is served too, rather than passed
 * in directly: a page passed in directly is limited in size, and long articles failed to load.
 */
private const val HOST = "appassets.androidplatform.net"
private const val PAGE = "_article_.html"
private const val BASE = "https://$HOST/"

/**
 * An encyclopedia article, in the app's colors and type. JavaScript is off, every request outside [HOST] is
 * refused, and links to other articles open here. [onArticle] receives the article id a link leads to.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArticleScreen(article: Article, encyclopedia: Encyclopedia, onArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val attribution = stringResource(R.string.encyclopedia_attribution, encyclopedia.source)
    val page = remember(article.id, dark) { page(article, colors.background, colors.onBackground, colors.onSurfaceVariant,
                                                  colors.surface, attribution) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                setBackgroundColor(colors.background.toArgb())
            }
        },
        update = { view ->
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val url = request.url
                    if (url.host == HOST) {
                        val path = url.path.orEmpty().removePrefix("/")
                        if (path == PAGE) {
                            return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(page.toByteArray()))
                        }
                        font(path)?.let { res ->
                            return WebResourceResponse("font/ttf", null, context.resources.openRawResource(res))
                        }
                        encyclopedia.media(path)?.let { (mime, bytes) ->
                            return WebResourceResponse(mime, null, ByteArrayInputStream(bytes))
                        }
                    }
                    return WebResourceResponse("text/plain", null, 404, "Not here", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) android.util.Log.w("ArticleScreen", "page failed: ${error.errorCode} ${error.description}")
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url: Uri = request.url
                    if (url.host == HOST) encyclopedia.idOf(url.path.orEmpty().removePrefix("/"))?.let(onArticle)
                    return true // never navigate the view itself, and never to the web
                }
            }
            if (view.tag != page.hashCode()) {
                view.tag = page.hashCode()
                view.loadUrl("$BASE$PAGE?${article.id}")
            }
        },
    )
}

private fun font(path: String) = when (path) {
    "_font_/regular.ttf" -> R.font.gentium_book_plus_regular
    "_font_/italic.ttf" -> R.font.gentium_book_plus_italic
    else -> null
}

private fun css(color: Color) = "#%06X".format(color.toArgb() and 0xFFFFFF)

private fun page(article: Article, background: Color, ink: Color, muted: Color, surface: Color, attribution: String): String {
    val title = android.text.TextUtils.htmlEncode(article.title)
    return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
@font-face { font-family: Gentium; src: url(_font_/regular.ttf); }
@font-face { font-family: Gentium; font-style: italic; src: url(_font_/italic.ttf); }
html { background: ${css(background)}; color: ${css(ink)}; }
body { font-family: Gentium, serif; font-size: 18px; line-height: 1.55; margin: 28px 22px 40px; overflow-wrap: break-word; }
h1 { font-size: 34px; line-height: 1.15; font-weight: normal; margin: 0 0 18px; }
h2 { font-size: 24px; font-weight: normal; font-style: italic; margin: 30px 0 8px; }
h3, h4 { font-size: 19px; margin: 22px 0 6px; }
a { color: inherit; text-decoration-color: ${css(muted)}; }
img { max-width: 100%; height: auto; }
figure, .thumb { margin: 18px 0; } figcaption, .thumbcaption, .infobox-caption { color: ${css(muted)}; font-size: 15px; }
table { display: block; overflow-x: auto; border-collapse: collapse; font-size: 15px; max-width: 100%; }
td, th { border-top: 1px solid ${css(muted)}55; padding: 4px 6px; vertical-align: top; text-align: left; }
.infobox { background: ${css(surface)}; margin: 0 0 18px; }
sup.reference, .mw-cite-backlink { font-size: 11px; color: ${css(muted)}; }
.reflist, .references, .mw-references-wrap { font-size: 14px; color: ${css(muted)}; }
.attribution { margin-top: 36px; font-size: 13px; color: ${css(muted)}; }
</style></head><body><h1>$title</h1>${article.html}<p class="attribution">${android.text.TextUtils.htmlEncode(attribution)}</p></body></html>"""
}
