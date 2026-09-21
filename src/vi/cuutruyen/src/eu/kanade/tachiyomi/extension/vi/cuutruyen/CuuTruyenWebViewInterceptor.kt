package eu.kanade.tachiyomi.extension.vi.cuutruyen

import android.annotation.SuppressLint
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CuuTruyenWebViewInterceptor(
    private val baseUrl: () -> String,
) : Interceptor {

    private val transport by lazy { WebViewTransport(baseUrl) }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val currentBaseUrl = baseUrl()
        val isApiRequest = request.url.toString().startsWith("$currentBaseUrl/api/")
        val isImageRequest = request.header("Accept")?.contains("image/") == true &&
            request.url.host.contains("cuutruyen", ignoreCase = true)

        if (!isApiRequest && !isImageRequest) return chain.proceed(request)

        val webResponse = runCatching {
            transport.fetch(
                request.url.newBuilder().fragment(null).build().toString(),
                binary = isImageRequest,
            )
        }.getOrElse { return chain.proceed(request) }

        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(webResponse.status)
            .message(if (webResponse.status in 200..299) "OK" else "WebView HTTP ${webResponse.status}")
            .header("Content-Type", webResponse.contentType)
            .body(webResponse.body.toResponseBody(webResponse.contentType.toMediaTypeOrNull()))
            .build()
    }

    private class WebViewTransport(
        private val baseUrl: () -> String,
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private val bridge = Bridge()

        @Volatile
        private var webView: WebView? = null

        @Volatile
        private var readyBaseUrl: String? = null

        @Synchronized
        fun fetch(url: String, binary: Boolean): WebResponse {
            ensureReady()

            val latch = CountDownLatch(1)
            var result: WebResponse? = null
            var error: String? = null
            bridge.prepare(
                onSuccess = { status, contentType, body ->
                    result = WebResponse(
                        status,
                        contentType.ifBlank { if (binary) "image/jpeg" else "application/json" },
                        if (binary) android.util.Base64.decode(body, android.util.Base64.DEFAULT) else body.toByteArray(StandardCharsets.UTF_8),
                    )
                    latch.countDown()
                },
                onError = {
                    error = it
                    latch.countDown()
                },
            )

            val quotedUrl = JSONObject.quote(url)
            handler.post {
                webView?.evaluateJavascript(fetchScript(quotedUrl, binary), null)
                    ?: bridge.fail("WebView is not ready")
            }

            if (!latch.await(FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                bridge.clear()
                throw IOException("CuuTruyen WebView request timed out")
            }

            return result ?: throw IOException(error ?: "CuuTruyen WebView request failed")
        }

        @SuppressLint("SetJavaScriptEnabled")
        private fun ensureReady() {
            val currentBaseUrl = baseUrl()
            if (webView != null && readyBaseUrl == currentBaseUrl) return

            val latch = CountDownLatch(1)
            val completed = AtomicBoolean(false)
            var setupError: Throwable? = null

            handler.post {
                runCatching {
                    webView?.destroy()
                    val view = WebView(Injekt.get<Application>())
                    webView = view
                    with(view.settings) {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        blockNetworkImage = true
                    }
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                    view.addJavascriptInterface(bridge, BRIDGE_NAME)
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (completed.compareAndSet(false, true)) {
                                readyBaseUrl = currentBaseUrl
                                CookieManager.getInstance().flush()
                                latch.countDown()
                            }
                        }
                    }
                    view.loadUrl(currentBaseUrl)
                }.onFailure {
                    setupError = it
                    if (completed.compareAndSet(false, true)) latch.countDown()
                }
            }

            if (!latch.await(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw IOException("CuuTruyen WebView initialization timed out")
            }
            setupError?.let { throw IOException("Could not initialize CuuTruyen WebView", it) }
        }

        private fun fetchScript(quotedUrl: String, binary: Boolean): String = if (binary) {
            """
                (async function() {
                    try {
                        const response = await fetch($quotedUrl, { credentials: 'include' });
                        const bytes = new Uint8Array(await response.arrayBuffer());
                        let binary = '';
                        const chunkSize = 32768;
                        for (let i = 0; i < bytes.length; i += chunkSize) {
                            binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunkSize));
                        }
                        $BRIDGE_NAME.success(response.status, response.headers.get('content-type') || '', btoa(binary));
                    } catch (error) {
                        $BRIDGE_NAME.failure(String(error));
                    }
                })();
            """.trimIndent()
        } else {
            """
                (async function() {
                    try {
                        const response = await fetch($quotedUrl, {
                            credentials: 'include',
                            headers: { 'Accept': 'application/json' }
                        });
                        $BRIDGE_NAME.success(
                            response.status,
                            response.headers.get('content-type') || 'application/json',
                            await response.text()
                        );
                    } catch (error) {
                        $BRIDGE_NAME.failure(String(error));
                    }
                })();
            """.trimIndent()
        }
    }

    private class Bridge {
        @Volatile
        private var onSuccess: ((Int, String, String) -> Unit)? = null

        @Volatile
        private var onError: ((String) -> Unit)? = null

        fun prepare(
            onSuccess: (Int, String, String) -> Unit,
            onError: (String) -> Unit,
        ) {
            this.onSuccess = onSuccess
            this.onError = onError
        }

        @JavascriptInterface
        fun success(status: Int, contentType: String, body: String) {
            onSuccess?.invoke(status, contentType, body)
            clear()
        }

        @JavascriptInterface
        fun failure(message: String) = fail(message)

        fun fail(message: String) {
            onError?.invoke(message)
            clear()
        }

        fun clear() {
            onSuccess = null
            onError = null
        }
    }

    private data class WebResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray,
    )

    companion object {
        private const val BRIDGE_NAME = "CuuBridge"
        private const val LOAD_TIMEOUT_SECONDS = 30L
        private const val FETCH_TIMEOUT_SECONDS = 45L
    }
}
