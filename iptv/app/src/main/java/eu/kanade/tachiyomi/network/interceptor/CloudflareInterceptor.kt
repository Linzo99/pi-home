package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import eu.kanade.tachiyomi.network.AndroidCookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Cloudflare's "checking your browser" page: solved in a hidden WebView, whose cf_clearance
 * cookie (shared through [AndroidCookieJar]) then lets the request through. Adapted from Mihon's,
 * without its in-frame message listener.
 */
class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    private val defaultUserAgentProvider: () -> String,
) : Interceptor {
    private val main = Handler(Looper.getMainLooper())
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()

    private fun shouldIntercept(response: Response): Boolean =
        response.header("cf-mitigated") == "challenge" && response.header("Server") in SERVER_CHECK

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val lock = hostLocks.computeIfAbsent(request.url.host) { ReentrantReadWriteLock() }
        val (response, clearance) = lock.read {
            val response = chain.proceed(request)
            if (!shouldIntercept(response)) return response
            response to clearance(request.url)
        }
        lock.write {
            response.close()
            if (!isCleared(request.url, clearance)) {
                cookieManager.remove(request.url, COOKIE_NAMES, 0)
                try {
                    resolveWithWebView(request, clearance)
                } catch (e: Exception) {
                    throw IOException("Cloudflare bloque ce site : ouvrez-le une fois dans un navigateur, puis réessayez", e)
                }
            }
        }
        return chain.proceed(request)
    }

    private fun clearance(url: HttpUrl): String? = cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value

    private fun isCleared(url: HttpUrl, previous: String?): Boolean {
        val c = clearance(url)
        return !c.isNullOrBlank() && c != previous
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveWithWebView(request: Request, previous: String?) {
        val latch = CountDownLatch(1)
        var webview: WebView? = null
        var bypassed = false
        val url = if (request.method == "GET") request.url.toString()
        else request.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        val headers = request.headers.toMultimap().mapValues { it.value.firstOrNull().orEmpty() }
            .filterKeys { !it.equals("user-agent", true) }
        main.post {
            val w = WebView(context)
            webview = w
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.settings.userAgentString = request.header("User-Agent") ?: defaultUserAgentProvider()
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, finished: String) {
                    if (isCleared(request.url, previous)) {
                        bypassed = true
                        latch.countDown()
                    }
                }

                override fun onReceivedHttpError(view: WebView?, r: WebResourceRequest?, e: WebResourceResponse?) {
                    if (r?.isForMainFrame == true && e?.responseHeaders?.get("cf-mitigated") != "challenge") latch.countDown()
                }
            }
            w.loadUrl(url, headers)
        }
        // the challenge reloads the page a few times: the cookie is checked each time
        val deadline = System.currentTimeMillis() + 30_000
        while (!bypassed && System.currentTimeMillis() < deadline && !latch.await(1, TimeUnit.SECONDS)) {
            if (isCleared(request.url, previous)) bypassed = true
        }
        main.post {
            webview?.stopLoading()
            webview?.destroy()
        }
        if (!bypassed) throw IOException("Cloudflare")
    }
}

private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")
