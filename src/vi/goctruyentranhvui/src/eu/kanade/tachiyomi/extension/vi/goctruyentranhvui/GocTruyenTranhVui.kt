package eu.kanade.tachiyomi.extension.vi.goctruyentranhvui

import android.annotation.SuppressLint
import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.asObservableSuccess
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.utils.getPreferences
import keiyoushi.utils.parseAs
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class GocTruyenTranhVui :
    HttpSource(),
    ConfigurableSource {
    override val lang = "vi"

    override val baseUrl: String
        get() = getOverrideBaseUrlOrNull() ?: LINK_PAGE_URL

    override val name = "Goc Truyen Tranh Vui"

    private fun apiUrl(currentBaseUrl: String): String = "$currentBaseUrl/api/v2"

    override val supportsLatest: Boolean = true

    private val preferences: SharedPreferences = getPreferences()

    @Volatile
    private var lastWebSessionRefresh = 0L

    @Volatile
    private var cachedWebViewUserAgent: String? = null

    override val client: OkHttpClient = network.cloudflareClient.newBuilder()
        .addInterceptor { chain ->
            val request = chain.request()
            val webViewCookie = runCatching {
                CookieManager.getInstance().getCookie("${request.url.scheme}://${request.url.host}/")
            }.getOrNull()
            val newRequest = if (webViewCookie.isNullOrBlank() || request.header("Cookie") != null) {
                request
            } else {
                request.newBuilder()
                    .header("Cookie", webViewCookie)
                    .build()
            }

            val response = chain.proceed(newRequest)
            if (
                response.code !in CLOUDFLARE_RETRY_CODES ||
                request.header(CLOUDFLARE_RETRY_HEADER) != null ||
                !GOC_DOMAIN_REGEX.matches(request.url.host)
            ) {
                return@addInterceptor response
            }

            response.close()
            val retryBaseUrl = request.url.toCleanBaseUrl()
            refreshWebSessionIfNeeded(retryBaseUrl, force = true)
            val refreshedCookie = runCatching {
                CookieManager.getInstance().getCookie("$retryBaseUrl/")
            }.getOrNull()

            chain.proceed(
                request.newBuilder()
                    .header(CLOUDFLARE_RETRY_HEADER, "1")
                    .apply {
                        if (!refreshedCookie.isNullOrBlank()) {
                            header("Cookie", refreshedCookie)
                        }
                        cachedWebViewUserAgent?.let { header("User-Agent", it) }
                    }
                    .build(),
            )
        }
        .rateLimit(3)
        .build()

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Referer", "$baseUrl/")
        .add("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7")
        .add("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7")
        .add("Cache-Control", "max-age=0")
        .add("Sec-Ch-Ua-Mobile", "?1")
        .add("Sec-Ch-Ua-Platform", "\"Android\"")
        .add("Sec-Fetch-Dest", "document")
        .add("Sec-Fetch-Mode", "navigate")
        .add("Sec-Fetch-Site", "same-origin")
        .add("Sec-Fetch-User", "?1")
        .add("Upgrade-Insecure-Requests", "1")
        .apply {
            cachedWebViewUserAgent?.let { set("User-Agent", it) }
        }

    private fun headersFor(currentBaseUrl: String): Headers = headersBuilder()
        .set("Referer", "$currentBaseUrl/")
        .build()

    private fun xhrHeadersFor(currentBaseUrl: String): Headers = headersFor(currentBaseUrl)
        .newBuilder()
        .set("X-Requested-With", "XMLHttpRequest")
        .build()

    override fun popularMangaRequest(page: Int): Request {
        val currentBaseUrl = requestBaseUrl()
        return GET(
            apiUrl(currentBaseUrl).toHttpUrl().newBuilder().apply {
                addPathSegments("home/filter")
                addQueryParameter("p", (page - 1).toString())
                addQueryParameter("value", "recommend")
            }.build(),
            xhrHeadersFor(currentBaseUrl),
        )
    }

    override fun fetchPopularManga(page: Int): Observable<MangasPage> = refreshSession().flatMap { super.fetchPopularManga(page) }

    override fun popularMangaParse(response: Response): MangasPage {
        val res = response.parseAs<ResultDto<ListingDto>>()
        val hasNextPage = res.result.next
        val currentBaseUrl = response.request.url.toCleanBaseUrl()
        return MangasPage(res.result.data.map { it.toSManga(currentBaseUrl) }, hasNextPage)
    }

    override fun latestUpdatesRequest(page: Int): Request = searchMangaRequest(
        page,
        "",
        FilterList(
            SortByList(getSortByList()).apply {
                state[3].state = true
            },
        ),
    )

    override fun fetchLatestUpdates(page: Int): Observable<MangasPage> = refreshSession().flatMap { super.fetchLatestUpdates(page) }

    override fun latestUpdatesParse(response: Response): MangasPage = popularMangaParse(response)

    override fun getMangaUrl(manga: SManga) = "$baseUrl/truyen/${manga.url.substringAfter(':')}"

    private fun mangaWebUrl(manga: SManga, currentBaseUrl: String) = "$currentBaseUrl/truyen/${manga.url.substringAfter(':')}"

    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> {
        // B1: call manga detail url refresh cookie
        val currentBaseUrl = requestBaseUrl()
        val refreshReq = GET(mangaWebUrl(manga, currentBaseUrl), headersFor(currentBaseUrl))

        return client.newCall(refreshReq)
            .asObservableSuccess()
            .flatMap { _ ->
                // B2: recall chapter list request
                client.newCall(chapterListRequest(manga))
                    .asObservableSuccess()
                    .map(::chapterListParse)
            }
    }

    override fun chapterListRequest(manga: SManga): Request {
        val currentBaseUrl = requestBaseUrl()
        val mangaId = manga.url.substringBefore(':')
        val slug = manga.url.substringAfter(':')
        return GET("$currentBaseUrl/api/comic/$mangaId/chapter?limit=-1#$slug", xhrHeadersFor(currentBaseUrl))
    }

    override fun chapterListParse(response: Response): List<SChapter> {
        val slug = response.request.url.fragment!!
        val chapterJson = runCatching { response.parseAs<ResultDto<ChapterListDto>>() }.getOrNull()
        if (chapterJson == null || chapterJson.result.chapters.isEmpty()) {
            throw Exception("Có thể: Phiên làm việc đã hết hạn, vui lòng tải lại.")
        }
        return chapterJson.result.chapters.map { it.toSChapter(slug) }
    }

    override fun getChapterUrl(chapter: SChapter): String {
        val url = chapter.url
        val slug = url.substringAfter("/truyen/").substringBefore("/chuong-")
        val numberChapter = url.substringAfter("/chuong-").substringBefore("#")
        return "$baseUrl/truyen/$slug/chuong-$numberChapter"
    }

    private fun chapterWebUrl(chapter: SChapter, currentBaseUrl: String): String {
        val url = chapter.url
        val slug = url.substringAfter("/truyen/").substringBefore("/chuong-")
        val numberChapter = url.substringAfter("/chuong-").substringBefore("#")
        return "$currentBaseUrl/truyen/$slug/chuong-$numberChapter"
    }

    override fun mangaDetailsRequest(manga: SManga): Request {
        val currentBaseUrl = requestBaseUrl()
        return GET(mangaWebUrl(manga, currentBaseUrl), headersFor(currentBaseUrl))
    }

    override fun mangaDetailsParse(response: Response): SManga = SManga.create().apply {
        val document = response.asJsoup()
        title = document.select(".v-card-title").text()
        genre = document.select(".group-content > .v-chip-link").joinToString { it.text() }
        thumbnail_url = document.selectFirst("img.image")?.absUrl("src")
        status = parseStatus(document.selectFirst(".mb-1:contains(Trạng thái:) span")?.text())
        author = document.selectFirst(".mb-1:contains(Tác giả:) span")?.text()
        description = document.select(".v-card-text").joinToString { it.wholeText().trim() }
    }

    private fun parseStatus(status: String?) = when {
        status == null -> SManga.UNKNOWN
        status.contains("Đang thực hiện", ignoreCase = true) -> SManga.ONGOING
        status.contains("Hoàn thành", ignoreCase = true) -> SManga.COMPLETED
        else -> SManga.UNKNOWN
    }

    override fun pageListRequest(chapter: SChapter): Request {
        val currentBaseUrl = requestBaseUrl()
        val url = chapter.url
        val slug = url.substringAfter("/truyen/").substringBefore("/chuong-")
        val numberChapter = url.substringAfter("/chuong-").substringBefore("#")
        val comicId = url.substringAfter("#")

        val body = FormBody.Builder()
            .add("comicId", comicId)
            .add("chapterNumber", numberChapter)
            .add("nameEn", slug)
            .build()

        return POST("$currentBaseUrl/api/chapter/loadAll", pageHeadersFor(currentBaseUrl), body)
    }

    override fun fetchPageList(chapter: SChapter): Observable<List<Page>> {
        val currentBaseUrl = requestBaseUrl()
        return refreshSession().flatMap {
            client.newCall(GET(chapterWebUrl(chapter, currentBaseUrl), headersFor(currentBaseUrl)))
                .asObservableSuccess()
                .flatMap {
                    client.newCall(pageListRequest(chapter))
                        .asObservableSuccess()
                        .map(::pageListParse)
                }
        }
    }

    override fun pageListParse(response: Response): List<Page> {
        val jsonResult = runCatching { response.parseAs<ResultDto<ImageListDto>>() }
        jsonResult.onFailure {
            throw Exception("Có thể: Phiên làm việc đã hết hạn, vui lòng tải lại")
        }

        val imageList = jsonResult.getOrThrow().result.data
        if (imageList.isNullOrEmpty()) {
            throw Exception("Chưa đăng nhập trong WebView. Hoặc không có ảnh!")
        }

        val currentBaseUrl = response.request.url.toCleanBaseUrl()
        return imageList.mapIndexed { i, url ->
            val finalUrl = if (url.startsWith("/image/")) {
                currentBaseUrl + url
            } else {
                url
            }
            Page(i, imageUrl = finalUrl)
        }
    }

    private fun pageHeadersFor(currentBaseUrl: String): Headers = token(currentBaseUrl)?.let {
        headersFor(currentBaseUrl)
            .newBuilder()
            .set("X-Requested-With", "XMLHttpRequest")
            .set("Origin", currentBaseUrl)
            .set("Authorization", it)
            .build()
    } ?: xhrHeadersFor(currentBaseUrl)

    private var cachedToken: String? = null
    private var cachedTokenBaseUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    private fun token(currentBaseUrl: String): String? {
        customToken()?.takeUnless { it.isBlank() }?.let { return it }
        cachedToken?.takeIf { cachedTokenBaseUrl == currentBaseUrl }?.also { return it }

        val handler = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)

        handler.post {
            val webview = WebView(Injekt.get<Application>())
            with(webview.settings) {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                blockNetworkImage = false
                cachedWebViewUserAgent = userAgentString
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webview, true)
            webview.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    handler.postDelayed({
                        view!!.evaluateJavascript("window.localStorage.getItem('Authorization')") { token ->
                            cachedToken = token.takeUnless { it == "null" }?.removeSurrounding("\"")
                            cachedTokenBaseUrl = currentBaseUrl
                            latch.countDown()
                            webview.destroy()
                        }
                    }, WEB_SESSION_SETTLE_MS)
                }
            }
            webview.loadUrl("$currentBaseUrl/trang-chu")
        }

        latch.await(10, TimeUnit.SECONDS)
        return cachedToken
    }

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val currentBaseUrl = requestBaseUrl()
        val url = apiUrl(currentBaseUrl).toHttpUrl().newBuilder().apply {
            addPathSegments("search")
            addQueryParameter("p", (page - 1).toString())
            if (query.isNotEmpty()) addQueryParameter("searchValue", query)
            for (filter in filters) {
                when (filter) {
                    is FilterGroup ->
                        for (checkbox in filter.state) {
                            if (checkbox.state) addQueryParameter(filter.query, checkbox.id)
                        }

                    else -> {}
                }
            }
        }.build()
        return GET(url, xhrHeadersFor(currentBaseUrl))
    }

    override fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> = refreshSession().flatMap { super.fetchSearchManga(page, query, filters) }

    override fun searchMangaParse(response: Response): MangasPage = popularMangaParse(response)

    override fun getFilterList() = FilterList(
        StatusList(getStatusList()),
        SortByList(getSortByList()),
        GenreList(getGenreList()),
    )

    private fun refreshSession(): Observable<Unit> = Observable.fromCallable {
        val currentBaseUrl = requestBaseUrl()
        refreshWebSessionIfNeeded(currentBaseUrl)
        runCatching {
            client.newCall(GET("$currentBaseUrl/trang-chu", headersFor(currentBaseUrl))).execute().use { }
        }
        Unit
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun refreshWebSessionIfNeeded(currentBaseUrl: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && hasWebSessionCookie(currentBaseUrl) && now - lastWebSessionRefresh < SESSION_REFRESH_INTERVAL_MS) return

        val handler = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)

        handler.post {
            runCatching {
                val webview = WebView(Injekt.get<Application>())
                fun complete() {
                    if (completed.compareAndSet(false, true)) {
                        CookieManager.getInstance().flush()
                        lastWebSessionRefresh = System.currentTimeMillis()
                        latch.countDown()
                        webview.destroy()
                    }
                }

                with(webview.settings) {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    blockNetworkImage = false
                    cachedWebViewUserAgent = userAgentString
                }
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(webview, true)
                webview.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        handler.postDelayed({ complete() }, WEB_SESSION_SETTLE_MS)
                    }
                }
                webview.loadUrl("$currentBaseUrl/trang-chu")
                handler.postDelayed({ complete() }, WEB_SESSION_TIMEOUT_MS)
            }.onFailure {
                if (completed.compareAndSet(false, true)) {
                    latch.countDown()
                }
            }
        }

        latch.await(WEB_SESSION_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun hasWebSessionCookie(currentBaseUrl: String): Boolean = runCatching {
        CookieManager.getInstance()
            .getCookie("$currentBaseUrl/")
            .orEmpty()
            .contains("X-TOKEN=")
    }.getOrDefault(false)

    private fun customToken(): String? = preferences.getString(CUSTOM_TOKEN, null)

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val defaultBaseUrl = LINK_PAGE_URL

        EditTextPreference(screen.context).apply {
            key = BASE_URL_PREF
            title = BASE_URL_PREF_TITLE
            summary = BASE_URL_PREF_SUMMARY
            setDefaultValue(defaultBaseUrl)
            dialogTitle = BASE_URL_PREF_TITLE
            dialogMessage = "Default: $defaultBaseUrl"
            setOnPreferenceChangeListener { _, _ ->
                Toast.makeText(screen.context, RESTART_APP, Toast.LENGTH_LONG).show()
                true
            }
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = CUSTOM_TOKEN
            title = "Authorization Token"
            summary = "Enter token manually"
            dialogTitle = "Authorization Token"
            customToken()?.let { dialogMessage = if (it.isNotEmpty()) "Token: ${customToken()}" else "Only show manually entered token, do not show token from WebView" }
            setOnPreferenceChangeListener { _, _ ->
                Toast.makeText(screen.context, RESTART_APP, Toast.LENGTH_LONG).show()
                true
            }
        }.also(screen::addPreference)
    }

    private fun requestBaseUrl(): String = getOverrideBaseUrlOrNull() ?: LINK_PAGE_URL

    private fun getOverrideBaseUrlOrNull(): String? = preferences.getString(BASE_URL_PREF, null)
        ?.trimEnd('/')
        ?.takeUnless { it.isBlank() }
        ?.takeUnless { it == LINK_PAGE_URL }
        ?.takeUnless { it in STALE_BASE_URLS }

    private fun resolveBaseUrl(): String = runCatching {
        network.cloudflareClient.newCall(GET(LINK_PAGE_URL)).execute().use { response ->
            response.asJsoup().extractBaseUrlFromLinkPage()
                ?: response.request.url.takeIf { GOC_DOMAIN_REGEX.matches(it.host) && it.host != LINK_PAGE_HOST }
                    ?.toCleanBaseUrl()
                ?: throw IllegalStateException("Could not resolve GocTruyenTranhVui domain from $LINK_PAGE_URL")
        }
    }.recoverCatching {
        resolveBaseUrlWithWebView()
    }.getOrThrow()

    private fun org.jsoup.nodes.Document.extractBaseUrlFromLinkPage(): String? {
        select("a[href], meta[http-equiv=refresh][content], script, body")
            .asSequence()
            .mapNotNull { element ->
                when (element.normalName()) {
                    "a" -> element.absUrl("href")
                    "meta" -> REFRESH_URL_REGEX.find(element.attr("content"))?.groupValues?.getOrNull(1)
                    else -> GOC_URL_REGEX.find(element.html())?.value
                }
            }
            .mapNotNull(::cleanCandidateBaseUrl)
            .firstOrNull { it.host != LINK_PAGE_HOST }
            ?.let { return it.toCleanBaseUrl() }

        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveBaseUrlWithWebView(): String {
        val handler = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        var resolvedUrl: String? = null

        handler.post {
            runCatching {
                val webview = WebView(Injekt.get<Application>())

                fun complete(value: String?) {
                    if (completed.compareAndSet(false, true)) {
                        resolvedUrl = value
                        latch.countDown()
                        webview.destroy()
                    }
                }

                with(webview.settings) {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    blockNetworkImage = true
                }

                webview.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        val directUrl = cleanCandidateBaseUrl(url)
                            ?.takeIf { it.host != LINK_PAGE_HOST }
                            ?.toCleanBaseUrl()

                        if (directUrl != null) {
                            complete(directUrl)
                            return
                        }

                        view?.evaluateJavascript(
                            """
                            (function() {
                                var values = [];
                                Array.prototype.forEach.call(document.querySelectorAll('a[href], meta[http-equiv="refresh"], script'), function(el) {
                                    values.push(el.href || el.content || el.textContent || '');
                                });
                                values.push(document.body ? document.body.innerText : '');
                                return values.join('\n');
                            })();
                            """.trimIndent(),
                        ) { payload ->
                            val unescaped = payload
                                ?.removeSurrounding("\"")
                                ?.replace("\\n", "\n")
                                ?.replace("\\/", "/")
                                .orEmpty()
                            GOC_URL_REGEX.find(unescaped)
                                ?.value
                                ?.let(::cleanCandidateBaseUrl)
                                ?.takeIf { it.host != LINK_PAGE_HOST }
                                ?.toCleanBaseUrl()
                                ?.let(::complete)
                        }
                    }
                }

                webview.loadUrl(LINK_PAGE_URL)
                handler.postDelayed({ complete(null) }, LINK_RESOLVE_TIMEOUT_MS)
            }.onFailure {
                latch.countDown()
            }
        }

        latch.await(LINK_RESOLVE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        return resolvedUrl ?: throw IllegalStateException("Could not resolve GocTruyenTranhVui domain with WebView")
    }

    private fun cleanCandidateBaseUrl(value: String?): okhttp3.HttpUrl? {
        val raw = value
            ?.trim()
            ?.trim('"', '\'', ' ', '\n', '\r', '\t')
            ?.replace("\\/", "/")
            ?: return null

        val url = if (raw.startsWith("//")) "https:$raw" else raw
        return runCatching { url.toHttpUrl() }
            .getOrNull()
            ?.takeIf { GOC_DOMAIN_REGEX.matches(it.host) }
    }

    private fun okhttp3.HttpUrl.toCleanBaseUrl(): String = newBuilder()
        .encodedPath("/")
        .query(null)
        .fragment(null)
        .build()
        .toString()
        .trimEnd('/')

    companion object {
        private const val LINK_PAGE_URL = "https://goctruyentranhvui41.com"
        private const val LINK_PAGE_HOST = "goctruyentranhvui41.com"
        private val STALE_BASE_URLS = setOf(
            "https://goctruyentranhvui23.com",
            "https://goctruyentranhvui30.com",
            "https://goctruyentranhvui31.com",
        )
        private const val LINK_RESOLVE_TIMEOUT_SECONDS = 45L
        private val LINK_RESOLVE_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(LINK_RESOLVE_TIMEOUT_SECONDS)
        private const val SESSION_REFRESH_INTERVAL_MS = 30 * 60 * 1000L
        private const val WEB_SESSION_SETTLE_MS = 8000L
        private const val WEB_SESSION_TIMEOUT_SECONDS = 35L
        private val WEB_SESSION_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(WEB_SESSION_TIMEOUT_SECONDS)
        private const val CLOUDFLARE_RETRY_HEADER = "X-GTT-CF-Retry"
        private val CLOUDFLARE_RETRY_CODES = setOf(403, 503)
        private const val BASE_URL_PREF_TITLE = "Ghi de URL co so"
        private const val BASE_URL_PREF = "overrideBaseUrl"
        private const val BASE_URL_PREF_SUMMARY =
            "Chi dung tam thoi khi trang link bi loi; cap nhat tien ich se xoa cai dat cu."
        private const val CUSTOM_TOKEN = "custom_token"
        private const val RESTART_APP = "Khởi chạy lại ứng dụng để áp dụng token mới nhập."
        private val GOC_DOMAIN_REGEX = Regex("""^(www\.)?goctruyentranhvui\d+\.com$""")
        private val GOC_URL_REGEX = Regex("""https?:(?:\\?/|/){2}(?:www\.)?goctruyentranhvui\d+\.com(?:/[^"'\s<>]*)?""")
        private val REFRESH_URL_REGEX = Regex("""url=['"]?([^'";]+)""", RegexOption.IGNORE_CASE)
    }
}
