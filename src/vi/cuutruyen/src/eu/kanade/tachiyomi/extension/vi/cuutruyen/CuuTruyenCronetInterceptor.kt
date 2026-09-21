package eu.kanade.tachiyomi.extension.vi.cuutruyen

import android.app.Application
import android.os.Build
import android.util.Log
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.ExperimentalCronetEngine
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import org.chromium.net.impl.NativeCronetProvider
import org.json.JSONObject
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection

class CuuTruyenCronetInterceptor(
    private val baseUrl: () -> String,
) : Interceptor {

    private val transport by lazy { CronetTransport() }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val currentBaseUrl = baseUrl()
        val isApiRequest = request.url.toString().startsWith("$currentBaseUrl/api/")
        val isKnownImageHost = request.url.host.equals(LEGACY_IMAGE_HOST, ignoreCase = true) ||
            request.url.host.equals(ACTIVE_IMAGE_HOST, ignoreCase = true)
        val isImageRequest = isKnownImageHost || request.header("Accept")?.contains("image/") == true

        if (!isApiRequest && !isImageRequest) return chain.proceed(request)

        val transportRequest = if (request.url.host.equals(LEGACY_IMAGE_HOST, ignoreCase = true)) {
            request.newBuilder()
                .url(request.url.newBuilder().host(ACTIVE_IMAGE_HOST).build())
                .build()
        } else {
            request
        }

        val cronetResponse = runCatching { transport.fetch(transportRequest) }
            .onFailure { Log.w(TAG, "Cronet request failed for ${request.url}", it) }
            .getOrElse { return chain.proceed(request) }

        val contentType = cronetResponse.headers.entries
            .firstOrNull { it.key.equals("content-type", ignoreCase = true) }
            ?.value
            ?.firstOrNull()

        return Response.Builder()
            .request(request)
            .protocol(cronetResponse.protocol)
            .code(cronetResponse.status)
            .message("Cronet HTTP ${cronetResponse.status}")
            .apply {
                cronetResponse.headers.forEach { (name, values) ->
                    if (!name.equals("content-length", ignoreCase = true)) {
                        values.forEach { value -> addHeader(name, value) }
                    }
                }
            }
            .body(cronetResponse.body.toResponseBody(contentType?.toMediaTypeOrNull()))
            .build()
    }

    private class CronetTransport {
        private val executor = Executors.newSingleThreadExecutor()
        private val engines = ConcurrentHashMap<String, CronetEngine>()
        private val dnsResolver = DnsOverHttpsResolver()

        fun fetch(okHttpRequest: okhttp3.Request): CronetResponse {
            val latch = CountDownLatch(1)
            var result: CronetResponse? = null
            var error: Throwable? = null
            val output = ByteArrayOutputStream()

            val callback = object : UrlRequest.Callback() {
                private var responseInfo: UrlResponseInfo? = null
                private val buffer = ByteBuffer.allocateDirect(BUFFER_SIZE)

                override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                    request.followRedirect()
                }

                override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                    responseInfo = info
                    request.read(buffer)
                }

                override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                    byteBuffer.flip()
                    val bytes = ByteArray(byteBuffer.remaining())
                    byteBuffer.get(bytes)
                    output.write(bytes)
                    byteBuffer.clear()
                    request.read(byteBuffer)
                }

                override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                    val finalInfo = responseInfo ?: info
                    result = CronetResponse(
                        status = finalInfo.httpStatusCode,
                        protocol = if (finalInfo.negotiatedProtocol.contains("h2")) Protocol.HTTP_2 else Protocol.HTTP_1_1,
                        headers = finalInfo.allHeaders,
                        body = output.toByteArray(),
                    )
                    latch.countDown()
                }

                override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, cronetError: CronetException) {
                    error = cronetError
                    latch.countDown()
                }

                override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                    error = IOException("CuuTruyen Cronet request canceled")
                    latch.countDown()
                }
            }

            val builder = engineFor(okHttpRequest.url.host)
                .newUrlRequestBuilder(okHttpRequest.url.toString(), callback, executor)
                .setHttpMethod(okHttpRequest.method)
            okHttpRequest.headers.forEach { (name, value) ->
                if (!name.equals("host", ignoreCase = true) && !name.equals("connection", ignoreCase = true)) {
                    builder.addHeader(name, value)
                }
            }
            val request = builder.build()
            request.start()

            if (!latch.await(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                request.cancel()
                throw IOException("CuuTruyen Cronet request timed out")
            }

            return result ?: throw IOException("CuuTruyen Cronet request failed", error)
        }

        private fun engineFor(host: String): CronetEngine = engines[host] ?: synchronized(engines) {
            engines[host] ?: buildEngine(host).also { engines[host] = it }
        }

        private fun buildEngine(host: String): CronetEngine {
            val context = Injekt.get<Application>()
            val address = dnsResolver.resolve(host)
                ?: throw IOException("Could not resolve $host using DNS-over-HTTPS")
            val options = JSONObject()
                .put("AsyncDNS", JSONObject().put("enable", true))
                .put("QUIC", JSONObject().put("host_whitelist", host))
                .put(
                    "HostResolverRules",
                    JSONObject().put("host_resolver_rules", "MAP $host $address"),
                )
                .toString()

            Log.i(TAG, "Resolved $host to $address using DNS-over-HTTPS")
            return (NativeCronetProvider(context).createBuilder() as ExperimentalCronetEngine.Builder)
                .setLibraryLoader(
                    object : CronetEngine.Builder.LibraryLoader() {
                        override fun loadLibrary(libName: String) = CronetNativeLibrary.load(context)
                    },
                )
                .enableHttp2(true)
                .enableQuic(true)
                .addQuicHint(host, HTTPS_PORT, HTTPS_PORT)
                .setExperimentalOptions(options)
                .build()
        }
    }

    private class DnsOverHttpsResolver {
        fun resolve(host: String): String? = DNS_OVER_HTTPS_ENDPOINTS.firstNotNullOfOrNull { endpoint ->
            runCatching { query(endpoint, host) }
                .onFailure { Log.w(TAG, "DNS-over-HTTPS failed via $endpoint", it) }
                .getOrNull()
        }

        private fun query(endpoint: String, host: String): String? {
            val encodedHost = URLEncoder.encode(host, Charsets.UTF_8.name())
            val connection = URL("$endpoint?name=$encodedHost&type=A").openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = DNS_TIMEOUT_MILLIS
                connection.readTimeout = DNS_TIMEOUT_MILLIS
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/dns-json")

                if (connection.responseCode !in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE) {
                    return null
                }

                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val answers = JSONObject(response).optJSONArray("Answer") ?: return null
                for (index in 0 until answers.length()) {
                    val answer = answers.optJSONObject(index) ?: continue
                    if (answer.optInt("type") == DNS_TYPE_A) {
                        answer.optString("data").takeIf(IPV4_REGEX::matches)?.let { return it }
                    }
                }
                return null
            } finally {
                connection.disconnect()
            }
        }
    }

    private data class CronetResponse(
        val status: Int,
        val protocol: Protocol,
        val headers: Map<String, List<String>>,
        val body: ByteArray,
    )

    private object CronetNativeLibrary {
        @Volatile
        private var loaded = false

        @Synchronized
        fun load(context: Application) {
            if (loaded) return

            val applicationInfo = context.packageManager.getApplicationInfo(EXTENSION_PACKAGE, 0)
            ZipFile(applicationInfo.sourceDir).use { apk ->
                val entry = Build.SUPPORTED_ABIS
                    .asSequence()
                    .mapNotNull { abi -> apk.getEntry("lib/$abi/$CRONET_LIBRARY_FILE")?.let { abi to it } }
                    .firstOrNull()
                    ?: throw IOException("No compatible CuuTruyen Cronet library found")

                val libraryDir = File(context.codeCacheDir, "cuutruyen-cronet/${entry.first}").apply { mkdirs() }
                val libraryFile = File(libraryDir, CRONET_LIBRARY_FILE)
                if (!libraryFile.exists() || libraryFile.length() != entry.second.size) {
                    apk.getInputStream(entry.second).use { input ->
                        FileOutputStream(libraryFile).use { output -> input.copyTo(output) }
                    }
                }
                System.load(libraryFile.absolutePath)
            }
            loaded = true
        }
    }

    companion object {
        private const val TAG = "CuuTruyenCronet"
        private const val BUFFER_SIZE = 64 * 1024
        private const val REQUEST_TIMEOUT_SECONDS = 45L
        private const val DNS_TIMEOUT_MILLIS = 10_000
        private const val DNS_TYPE_A = 1
        private const val HTTPS_PORT = 443
        private const val EXTENSION_PACKAGE = "eu.kanade.tachiyomi.extension.vi.cuutruyen"
        private const val CRONET_LIBRARY_FILE = "libcronet.119.0.6045.31.so"
        private const val LEGACY_IMAGE_HOST = "storage-ct.lrclib.net"
        private const val ACTIVE_IMAGE_HOST = "storage-bravo.cuutruyen.net"
        private val DNS_OVER_HTTPS_ENDPOINTS = listOf(
            "https://cloudflare-dns.com/dns-query",
            "https://dns.google/resolve",
        )
        private val IPV4_REGEX = Regex("""(?:\d{1,3}\.){3}\d{1,3}""")
    }
}
