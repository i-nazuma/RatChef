package com.ratchef.net

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Opens a page in an invisible WebView (a real browser, with JavaScript and the app's Instagram
 * login cookies) and reads something from the finished page with a script. Used where plain
 * requests only get an empty shell: Instagram since late 2025, and sites that build pages in JS.
 */
object WebPageReader {

    /**
     * Polls [script] until it returns non-empty text or [timeoutMs] runs out; then, if given,
     * returns what [fallbackScript] gives once. Returns null when nothing usable came back.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun read(
        context: Context,
        url: String,
        script: String,
        timeoutMs: Long = 14_000,
        fallbackScript: String? = null,
    ): String? = withContext(Dispatchers.Main) {
        var view: WebView? = null
        var done = false
        val main = Handler(Looper.getMainLooper())
        val result = withTimeoutOrNull(timeoutMs + 3_000) {
            suspendCancellableCoroutine<String?> { cont ->
                val wv = WebView(context.applicationContext)
                view = wv
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.settings.blockNetworkImage = true // faster; text is all we need
                val chrome = Regex("""Chrome/[\d.]+""").find(wv.settings.userAgentString)?.value ?: "Chrome/131.0.0.0"
                wv.settings.userAgentString = "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL}) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) $chrome Mobile Safari/537.36"
                // Give the page a real size: some pages lay out nothing at 0×0.
                wv.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2200, View.MeasureSpec.EXACTLY),
                )
                wv.layout(0, 0, 1080, 2200)

                fun finish(value: String?) {
                    if (done) return
                    done = true
                    if (cont.isActive) cont.resume(value)
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                var started = false
                val poll = object : Runnable {
                    override fun run() {
                        if (done) return
                        wv.evaluateJavascript(script) { raw ->
                            val text = decode(raw)
                            when {
                                !text.isNullOrBlank() -> finish(text)
                                System.currentTimeMillis() < deadline -> main.postDelayed(this, 700)
                                fallbackScript != null -> wv.evaluateJavascript(fallbackScript) { finish(decode(it)) }
                                else -> finish(null)
                            }
                        }
                    }
                }
                fun start() {
                    if (!started) {
                        started = true
                        main.postDelayed(poll, 600)
                    }
                }
                wv.webViewClient = object : WebViewClient() {
                    // Stay on the web page: no hand-over to the Instagram app (intent://, instagram://).
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val scheme = request.url.scheme?.lowercase()
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageFinished(view: WebView?, url: String?) = start()
                }
                main.postDelayed({ start() }, 4_000) // in case onPageFinished never comes
                wv.loadUrl(url)
                cont.invokeOnCancellation { done = true }
            }
        }
        done = true
        view?.let { wv -> main.post { wv.stopLoading(); wv.destroy() } }
        result
    }

    /** evaluateJavascript hands back a JSON value; strings come quoted and escaped. */
    private fun decode(raw: String?): String? {
        if (raw == null || raw == "null" || raw == "\"\"") return null
        return runCatching { org.json.JSONArray("[$raw]").optString(0) }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }
    }
}
