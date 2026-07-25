package eu.kanade.tachiyomi.extension.vi.luottruyen

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.utils.firstInstanceOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Element
import java.util.Calendar
import java.util.TimeZone

class LuotTruyen : HttpSource() {

    override val name = "LuotTruyen"

    override val lang = "vi"

    override val baseUrl: String
        get() = REDIRECT_URL.trimEnd('/')

    override val supportsLatest = true

    private val resolvedBaseUrl by lazy { resolveBaseUrl() }

    override val client = network.client.newBuilder()
        .build()

    private var genreList: Array<Pair<String, String>> = emptyArray()

    private var fetchGenresAttempts = 0

    // Strip "wv" from User-Agent so Google login works in this source.
    // Google deny login when User-Agent contains the WebView token.
    override fun headersBuilder() = headersBuilderFor(baseUrl)

    private fun headersBuilderFor(currentBaseUrl: String) = super.headersBuilder()
        .add("Referer", "$currentBaseUrl/")
        .apply {
            build()["user-agent"]?.let { userAgent ->
                set("user-agent", removeWebViewToken(userAgent))
            }
        }

    private fun headersFor(currentBaseUrl: String) = headersBuilderFor(currentBaseUrl).build()

    private fun removeWebViewToken(userAgent: String): String = userAgent.replace(WEBVIEW_TOKEN_REGEX, ")")

    // ============================== Popular ===============================

    override fun popularMangaRequest(page: Int): Request {
        val currentBaseUrl = requestBaseUrl()
        return GET("$currentBaseUrl/tim-truyen?status=-1&sort=10" + if (page > 1) "&page=$page" else "", headersFor(currentBaseUrl))
    }

    override fun popularMangaParse(response: Response): MangasPage {
        val document = response.asJsoup()

        val mangaList = document.select("div.item").mapNotNull { element ->
            val linkElement: Element = element.selectFirst("figcaption h3 a[href], a.jtip[href]") ?: return@mapNotNull null
            val href = linkElement.absUrl("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val titleText = linkElement.attr("title")
                .ifBlank { linkElement.text() }
                .ifBlank { element.selectFirst("img[alt]")?.attr("alt").orEmpty() }
                .takeIf { it.isNotBlank() }
                ?: return@mapNotNull null

            SManga.create().apply {
                title = titleText
                setUrlWithoutDomain(href)
                thumbnail_url = element.selectFirst("div.image a img")?.absUrl("src")
            }
        }

        val hasNextPage = document.selectFirst("li.next:not(.disabled) a, li:not(.disabled).next a") != null

        return MangasPage(mangaList, hasNextPage)
    }

    // =============================== Latest ===============================

    override fun latestUpdatesRequest(page: Int): Request {
        val currentBaseUrl = requestBaseUrl()
        return GET("$currentBaseUrl/?page=$page&typegroup=0", headersFor(currentBaseUrl))
    }

    override fun latestUpdatesParse(response: Response): MangasPage {
        val document = response.asJsoup()

        val mangaList = document.select("#ctl00_divCenter .row > .item").mapNotNull { element ->
            val linkElement: Element = element.selectFirst("figcaption h3 a[href], a.jtip[href]") ?: return@mapNotNull null
            val href = linkElement.absUrl("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val titleText = linkElement.attr("title")
                .ifBlank { linkElement.text() }
                .ifBlank { element.selectFirst("img[alt]")?.attr("alt").orEmpty() }
                .takeIf { it.isNotBlank() }
                ?: return@mapNotNull null

            SManga.create().apply {
                title = titleText
                setUrlWithoutDomain(href)
                thumbnail_url = element.selectFirst("div.image a img")?.absUrl("src")
            }
        }

        val hasNextPage = document.selectFirst("li.next:not(.disabled) a, li:not(.disabled).next a") != null

        return MangasPage(mangaList, hasNextPage)
    }

    // =============================== Search ===============================

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val currentBaseUrl = requestBaseUrl()
        if (query.isNotBlank()) {
            val url = "$currentBaseUrl/tim-truyen".toHttpUrl().newBuilder().apply {
                addQueryParameter("keyword", query)
                if (page > 1) addQueryParameter("page", page.toString())
            }.build()
            return GET(url, headersFor(currentBaseUrl))
        }

        val genreSlug = filters.firstInstanceOrNull<GenreFilter>()?.toUriPart()
        val sortValue = filters.firstInstanceOrNull<SortFilter>()?.toUriPart()
        val statusValue = filters.firstInstanceOrNull<StatusFilter>()?.toUriPart()

        if (genreSlug != null) {
            val url = "$currentBaseUrl/tim-truyen/$genreSlug".toHttpUrl().newBuilder().apply {
                if (page > 1) addQueryParameter("page", page.toString())
            }.build()
            return GET(url, headersFor(currentBaseUrl))
        }

        val url = "$currentBaseUrl/tim-truyen".toHttpUrl().newBuilder().apply {
            if (sortValue != null) {
                addQueryParameter("sort", sortValue)
            }
            if (statusValue != null) {
                addQueryParameter("status", statusValue)
            }
            if (page > 1) addQueryParameter("page", page.toString())
        }.build()

        return GET(url, headersFor(currentBaseUrl))
    }

    override fun searchMangaParse(response: Response): MangasPage = popularMangaParse(response)

    // =============================== Details ==============================

    override fun mangaDetailsRequest(manga: SManga): Request {
        val currentBaseUrl = requestBaseUrl()
        return GET(currentBaseUrl + manga.url, headersFor(currentBaseUrl))
    }

    override fun mangaDetailsParse(response: Response): SManga {
        val document = response.asJsoup()

        return SManga.create().apply {
            title = document.selectFirst("article#item-detail h1.title-detail, article#item-detail h1, h1.title-detail")?.text()
                ?.ifBlank { document.title().substringBefore("|").trim() }
                .orEmpty()
            val infoElement: Element? = document.selectFirst("article#item-detail")
            if (infoElement != null) {
                author = infoElement.selectFirst("li.author p.col-xs-8")?.text()
                status = infoElement.selectFirst("li.status p.col-xs-8")?.text().toStatus()
                genre = infoElement.select("li.kind p.col-xs-8 a").joinToString { it.text() }
                description = infoElement.select("div.detail-content p").joinToString("\n") { it.text() }
                thumbnail_url = infoElement.selectFirst("div.col-image img")?.absUrl("src")
            }
        }
    }

    private fun String?.toStatus(): Int = when {
        this == null -> SManga.UNKNOWN
        this.contains("Đang tiến hành", ignoreCase = true) -> SManga.ONGOING
        this.contains("Đang cập nhật", ignoreCase = true) -> SManga.ONGOING
        this.contains("Hoàn thành", ignoreCase = true) -> SManga.COMPLETED
        else -> SManga.UNKNOWN
    }

    // ============================== Chapters ==============================

    override fun chapterListRequest(manga: SManga): Request {
        val currentBaseUrl = requestBaseUrl()
        val storyId = manga.url.substringAfterLast("-")

        val formBody = FormBody.Builder()
            .add("StoryID", storyId)
            .build()

        val chapterHeaders = headersBuilderFor(currentBaseUrl)
            .add("X-Requested-With", "XMLHttpRequest")
            .add("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .build()

        return POST("$currentBaseUrl/Story/ListChapterByStoryID", chapterHeaders, formBody)
    }

    override fun chapterListParse(response: Response): List<SChapter> {
        val document = response.asJsoup()

        return document.select("li.row:not(.heading)").map { element ->
            SChapter.create().apply {
                val chapterLinkElement: Element? = element.selectFirst("div.chapter a, a")
                if (chapterLinkElement != null) {
                    name = chapterLinkElement.text()
                    setUrlWithoutDomain(chapterLinkElement.absUrl("href"))
                }
                date_upload = parseRelativeDate(element.selectFirst("div.col-xs-4")?.text())
            }
        }
    }

    private fun parseRelativeDate(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return 0L

        val calendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        val number = RELATIVE_DATE_NUMBER_REGEX.find(dateStr)?.value?.toIntOrNull() ?: return 0L

        when {
            dateStr.contains("giây") -> calendar.add(Calendar.SECOND, -number)
            dateStr.contains("phút") -> calendar.add(Calendar.MINUTE, -number)
            dateStr.contains("giờ") -> calendar.add(Calendar.HOUR_OF_DAY, -number)
            dateStr.contains("ngày") -> calendar.add(Calendar.DAY_OF_MONTH, -number)
            dateStr.contains("tuần") -> calendar.add(Calendar.WEEK_OF_YEAR, -number)
            dateStr.contains("tháng") -> calendar.add(Calendar.MONTH, -number)
            dateStr.contains("năm") -> calendar.add(Calendar.YEAR, -number)
            else -> return 0L
        }

        return calendar.timeInMillis
    }

    // =============================== Pages ================================

    override fun pageListRequest(chapter: SChapter): Request {
        val currentBaseUrl = requestBaseUrl()
        return GET(currentBaseUrl + chapter.url, headersFor(currentBaseUrl))
    }

    override fun pageListParse(response: Response): List<Page> {
        val document = response.asJsoup()

        val images = document.select("#view-chapter img")
            .ifEmpty {
                document.select(".chapter-content img, .reading-content img, .content-chapter img, .reading-detail .page-chapter img[data-index]")
            }

        if (images.isEmpty()) {
            val hasLoginHint = document.selectFirst(
                "a[href*='/Account/Login'], a[href*='/dang-nhap'], a[href*='returnUrl='], .login-page-wrapper",
            ) != null ||
                document.title().contains("đăng nhập", ignoreCase = true) ||
                document.title().contains("login", ignoreCase = true)
            if (hasLoginHint) {
                throw Exception(LOGIN_WEBVIEW_MESSAGE)
            }
            throw Exception("Không tìm thấy hình ảnh")
        }

        return images.mapNotNull { img ->
            img.absUrl("data-src")
                .ifBlank { img.absUrl("data-original") }
                .ifBlank { img.absUrl("src") }
                .takeIf { it.isNotBlank() }
        }
            .distinct()
            .mapIndexed { i, imageUrl -> Page(i, imageUrl = imageUrl) }
    }

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    private fun requestBaseUrl(): String = resolvedBaseUrl

    private fun resolveBaseUrl(): String = runCatching {
        network.client.newCall(GET(REDIRECT_URL)).execute().use { response ->
            val redirectedUrl = response.request.url
            if (redirectedUrl.host.equals(REDIRECT_HOST, ignoreCase = true)) {
                throw IllegalStateException("Could not resolve LuotTruyen domain from $REDIRECT_URL")
            }

            redirectedUrl.newBuilder()
                .encodedPath("/")
                .query(null)
                .fragment(null)
                .build()
                .toString()
                .trimEnd('/')
        }
    }.getOrThrow()

    companion object {
        private const val REDIRECT_URL = "https://LuotTruyen.Com"
        private const val REDIRECT_HOST = "luottruyen.com"
        private val WEBVIEW_TOKEN_REGEX = Regex(""";\s*wv\)""")
        private val RELATIVE_DATE_NUMBER_REGEX = Regex("\\d+")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val LOGIN_WEBVIEW_MESSAGE = "Vui lòng đăng nhập bằng Webview để xem chương này"
    }

    // ============================== Filters ===============================

    override fun getFilterList(): FilterList {
        fetchGenres()
        return if (genreList.isEmpty()) getFilters() else getFilters(genreList)
    }

    private fun fetchGenres() {
        if (genreList.isNotEmpty() || fetchGenresAttempts >= 3) return
        fetchGenresAttempts++

        runCatching {
            val currentBaseUrl = requestBaseUrl()
            client.newCall(GET("$currentBaseUrl/tim-truyen", headersFor(currentBaseUrl))).execute().use { response ->
                val genres = response.asJsoup()
                    .select("a[href*=/tim-truyen/]")
                    .mapNotNull { element ->
                        val slug = element.absUrl("href")
                            .substringAfter("/tim-truyen/", "")
                            .substringBefore("?")
                            .substringBefore("#")
                            .trim('/')
                            .takeIf { it.isNotBlank() && !it.startsWith("trang-") }
                            ?: return@mapNotNull null
                        val name = element.text().replace(WHITESPACE_REGEX, " ").trim()
                        if (name.isBlank()) null else Pair(name, slug)
                    }
                    .distinctBy { it.second }

                if (genres.isNotEmpty()) {
                    genreList = arrayOf(Pair("Tất cả", "")) + genres.toTypedArray()
                }
            }
        }
    }
}
