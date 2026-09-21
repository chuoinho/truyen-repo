package eu.kanade.tachiyomi.extension.vi.truyenggvn

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.utils.tryParse
import okhttp3.CacheControl
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class TruyenGGVN : HttpSource() {

    override val name = "TruyenGGVN"

    override val lang = "vi"

    override val baseUrl = "https://truyenggvn.com"

    override val supportsLatest = true

    override val client: OkHttpClient = network.cloudflareClient.newBuilder()
        .rateLimit(2)
        .build()

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .add("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7")
        .add("Referer", "$baseUrl/")

    private val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
    }

    private var genreList: List<Genre> = emptyList()

    private var fetchGenresAttempts = 0

    // Popular
    override fun popularMangaRequest(page: Int): Request = GET(pagedUrl("top-ngay", page), headers)

    override fun popularMangaParse(response: Response): MangasPage = listingParse(response)

    // Latest
    override fun latestUpdatesRequest(page: Int): Request = GET(pagedUrl("truyen-moi-cap-nhat", page), headers)

    override fun latestUpdatesParse(response: Response): MangasPage = listingParse(response)

    private fun listingParse(response: Response): MangasPage {
        val document = response.asJsoup()
        val mangas = document.select("ul.list_grid > li")
            .mapNotNull { it.toSManga() }
            .distinctBy { it.url }

        return MangasPage(mangas, document.hasNextPage())
    }

    // Search
    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        if (query.isNotBlank()) {
            val body = FormBody.Builder()
                .add("search", query)
                .add("type", "0")
                .build()

            val ajaxHeaders = headersBuilder()
                .add("X-Requested-With", "XMLHttpRequest")
                .build()

            return POST("$baseUrl/frontend/search/search", ajaxHeaders, body)
        }

        val filterList = filters.ifEmpty { getFilterList() }
        val url = pagedUrl("tim-kiem-nang-cao", page).toHttpUrl().newBuilder().apply {
            filterList.forEach { filter ->
                when (filter) {
                    is GenreList -> {
                        addQueryParameter(
                            "category",
                            filter.state
                                .filter { it.state == Filter.TriState.STATE_INCLUDE }
                                .joinToString(",") { it.id },
                        )
                        addQueryParameter(
                            "notcategory",
                            filter.state
                                .filter { it.state == Filter.TriState.STATE_EXCLUDE }
                                .joinToString(",") { it.id },
                        )
                    }
                    is UriPartFilter -> addQueryParameter(filter.param, filter.selected.id)
                    else -> {}
                }
            }
        }.build()

        return GET(url, headers)
    }

    override fun searchMangaParse(response: Response): MangasPage {
        if (response.request.method == "POST") {
            val document = response.asJsoup()
            val mangas = document.select("li")
                .mapNotNull { it.toSearchSManga() }
                .distinctBy { it.url }
            return MangasPage(mangas, false)
        }

        return listingParse(response)
    }

    // Details
    override fun mangaDetailsRequest(manga: SManga): Request = GET(manga.url.toMangaPath().toAbsoluteUrl(), headers)

    override fun getMangaUrl(manga: SManga): String = manga.url.toMangaPath().toAbsoluteUrl()

    override fun mangaDetailsParse(response: Response): SManga {
        val document = response.asJsoup()
        return SManga.create().apply {
            title = document.selectFirst(".book_other h1[itemprop=name], h1[itemprop=name]")!!.text()
            author = document.bookCountValue("Tác giả")
            genre = document.select(".book-genres a, ul.list01 a").joinToString { it.text() }
            description = document.selectFirst(".story-detail-info")?.wholeText()?.cleanText()
            thumbnail_url = document.selectFirst(".book_detail .book_avatar img, .book_avatar img")?.imageUrl()
                ?: document.selectFirst("meta[property=og:image], meta[name=thumbnail]")?.attr("content")
            status = parseStatus(document.bookCountValue("Tình trạng"))
        }
    }

    private fun parseStatus(status: String?): Int = when {
        status == null -> SManga.UNKNOWN
        status.contains("hoàn", ignoreCase = true) -> SManga.COMPLETED
        status.contains("đang", ignoreCase = true) -> SManga.ONGOING
        status.contains("tạm", ignoreCase = true) -> SManga.ON_HIATUS
        else -> SManga.UNKNOWN
    }

    // Chapters
    override fun chapterListRequest(manga: SManga): Request = mangaDetailsRequest(manga)

    override fun chapterListParse(response: Response): List<SChapter> {
        val document = response.asJsoup()
        return document.select(".works-chapter-list .works-chapter-item").mapNotNull { element ->
            val anchor = element.selectFirst(".name-chap a[href], a[href]") ?: return@mapNotNull null
            val chapterName = anchor.text()
            val chapterNumber = CHAPTER_NUMBER_REGEX.find(chapterName)
                ?.groupValues
                ?.getOrNull(1)
                ?.toFloatOrNull()
                ?: -1f
            SChapter.create().apply {
                setUrlWithoutDomain(anchor.absUrl("href").toChapterPath(chapterName, chapterNumber))
                name = chapterName
                date_upload = dateFormat.tryParse(element.selectFirst(".time-chap")?.text()?.trim())
                chapter_number = chapterNumber
            }
        }
    }

    // Pages
    override fun pageListRequest(chapter: SChapter): Request = GET(chapter.toChapterUrl(), headers)

    override fun getChapterUrl(chapter: SChapter): String = chapter.toChapterUrl()

    override fun pageListParse(response: Response): List<Page> {
        val chapterHtml = response.readChapterHtml()
        val html = chapterHtml.html
        val chapterUrl = response.request.url.toString()
        val rawImageUrls = CHAPTER_IMAGE_REGEX.findAll(html)
            .map { it.value.cleanImageUrl() }
            .distinctBy { it.substringBefore('?') }
            .toList()

        var domImageCount = 0
        val imageUrls = rawImageUrls.ifEmpty {
            val document = response.asJsoup(html)
            document.select(CHAPTER_IMAGE_SELECTOR)
                .mapNotNull { it.imageUrl() }
                .map { it.cleanImageUrl() }
                .filter { it.toHttpUrlOrNull() != null }
                .distinctBy { it.substringBefore('?') }
                .also { domImageCount = it.size }
        }

        if (imageUrls.isEmpty()) {
            throw Exception(pageListDebugMessage(response, chapterHtml, rawImageUrls.size, domImageCount))
        }

        return imageUrls.mapIndexed { index, imageUrl -> Page(index, chapterUrl, imageUrl) }
    }

    override fun imageRequest(page: Page): Request {
        val referer = page.url.takeIf { it.isNotBlank() } ?: "$baseUrl/"
        val imageHeaders = headers.newBuilder()
            .set("Referer", referer)
            .set("Origin", baseUrl)
            .set("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
            .build()
        return GET(page.imageUrl!!, imageHeaders)
    }

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    private fun Response.readChapterHtml(): ChapterHtml {
        val html = body.string()
        if (html.isNotBlank()) return ChapterHtml(html, code, 0)

        val retryRequest = request.newBuilder()
            .cacheControl(CacheControl.FORCE_NETWORK)
            .removeHeader("If-Modified-Since")
            .removeHeader("If-None-Match")
            .header("Accept-Encoding", "identity")
            .header("Connection", "close")
            .build()

        return client.newCall(retryRequest).execute().use { retryResponse ->
            ChapterHtml(retryResponse.body.string(), retryResponse.code, 1)
        }
    }

    // Filters
    override fun getFilterList(): FilterList {
        fetchGenres()

        return FilterList(
            Filter.Header("Không dùng chung với tìm kiếm bằng tên"),
            CountryFilter(),
            StatusFilter(),
            ChapterCountFilter(),
            SortByFilter(),
            GenreList(genreList.ifEmpty { getGenreList() }),
        )
    }

    private fun fetchGenres() {
        if (genreList.isNotEmpty() || fetchGenresAttempts >= 3) return
        fetchGenresAttempts++

        runCatching {
            client.newCall(GET("$baseUrl/tim-kiem-nang-cao.html", headers)).execute().use { response ->
                response.asJsoup()
                    .select(".genre-item")
                    .mapNotNull { element ->
                        val id = element.selectFirst("[data-id]")
                            ?.attr("data-id")
                            ?.takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        val name = element.ownText()
                            .ifBlank { element.text() }
                            .cleanGenreName()
                        if (name.isBlank()) null else Genre(name, id)
                    }
                    .distinctBy { it.id }
                    .takeIf { it.isNotEmpty() }
                    ?.also { genreList = it }
            }
        }
    }

    private fun String.cleanGenreName(): String = replace(WHITESPACE_REGEX, " ").trim()

    private fun pagedUrl(path: String, page: Int): String = if (page <= 1) {
        "$baseUrl/$path.html"
    } else {
        "$baseUrl/$path/trang-$page.html"
    }

    private fun String.toAbsoluteUrl(): String = "$baseUrl${toPath()}"

    private fun SChapter.toChapterUrl(): String = url.toChapterPath(name, chapter_number).toAbsoluteUrl()

    private fun String.toChapterPath(name: String = "", chapterNumber: Float = -1f): String {
        val path = toPath()
        if (path.isChapterPath()) {
            return if (path.endsWith(".html", ignoreCase = true)) path else "$path.html"
        }

        val chapterSlug = chapterNumber.toChapterSlug()
            ?: CHAPTER_NUMBER_REGEX.find(name)
                ?.groupValues
                ?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }

        return if (chapterSlug != null && path.contains("/truyen-tranh/")) {
            "${path.toMangaPath()}-chap-$chapterSlug.html"
        } else {
            path
        }
    }

    private fun String.toMangaPath(): String = toPath().replace(CHAPTER_PATH_REGEX, "")

    private fun String.toPath(): String {
        toHttpUrlOrNull()?.let { return it.encodedPath.cleanPath() }

        var path = trim()
            .replace('\\', '/')
            .substringBefore('#')
            .substringBefore('?')

        val hostIndex = path.indexOf(TRUYENGGVN_HOST, ignoreCase = true)
        if (hostIndex >= 0) {
            path = path.substring(hostIndex + TRUYENGGVN_HOST.length)
        }

        return path.cleanPath()
    }

    private fun String.cleanPath(): String {
        val path = replace(DOUBLE_SLASH_REGEX, "/")
            .replace(DUPLICATE_HTML_REGEX, ".html")
            .trim()

        return if (path.startsWith("/")) path else "/$path"
    }

    private fun String.isChapterPath(): Boolean = CHAPTER_PATH_REGEX.containsMatchIn(this)

    private fun Float.toChapterSlug(): String? {
        if (this < 0f) return null
        val intValue = toInt()
        return if (this == intValue.toFloat()) {
            intValue.toString()
        } else {
            toString().trimEnd('0').trimEnd('.')
        }
    }

    private fun Element.mangaAnchor(): Element? = select(".book_name a[href], .book_avatar a[href], a[href]")
        .firstOrNull { it.absUrl("href").toMangaPath().contains("/truyen-tranh/") }

    private fun Element.toSManga(): SManga? {
        val anchor = mangaAnchor() ?: return null
        val title = anchor.attr("title")
            .ifBlank { anchor.text() }
            .ifBlank { selectFirst("img[alt]")?.attr("alt").orEmpty() }
        if (title.isBlank()) return null

        return SManga.create().apply {
            setUrlWithoutDomain(anchor.absUrl("href").toMangaPath())
            this.title = title
            thumbnail_url = selectFirst(".book_avatar img, img")?.imageUrl()
        }
    }

    private fun Element.toSearchSManga(): SManga? {
        val anchor = mangaAnchor() ?: return null
        val title = selectFirst(".search_info .name")?.text()
            ?.ifBlank { anchor.attr("title") }
            ?.ifBlank { anchor.text() }
            ?: return null

        return SManga.create().apply {
            setUrlWithoutDomain(anchor.absUrl("href").toMangaPath())
            this.title = title
            thumbnail_url = selectFirst(".search_avatar img, img")?.imageUrl()
        }
    }

    private fun Element.imageUrl(): String? = absUrl("data-original")
        .ifBlank { absUrl("data-src") }
        .ifBlank { absUrl("data-cdn") }
        .ifBlank { absUrl("src") }
        .takeIf { it.isNotBlank() }

    private fun String.cleanImageUrl(): String = replace("\\/", "/")
        .replace("&amp;", "&")

    private fun pageListDebugMessage(response: Response, chapterHtml: ChapterHtml, rawImageCount: Int, domImageCount: Int): String {
        val html = chapterHtml.html
        val title = TITLE_REGEX.find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?.cleanDebug()
            .orEmpty()
            .ifBlank { "-" }
        val path = response.request.url.encodedPath.cleanDebug()
        val userAgent = response.request.header("User-Agent")
            ?.cleanDebug()
            .orEmpty()
            .ifBlank { "-" }

        return "TGGDBG c=${response.code} rc=${chapterHtml.code} r=${chapterHtml.retryCount} " +
            "l=${html.length} raw=$rawImageCount dom=$domImageCount " +
            "tv=${html.hasMarker("truyenvua")} pc=${html.hasMarker("page-chapter")} " +
            "cf=${html.hasAnyMarker("cloudflare", "just a moment")} " +
            "nf=${html.hasAnyMarker("404", "not found")} " +
            "p=$path t=$title ua=$userAgent"
    }

    private fun String.hasMarker(marker: String): Int = if (contains(marker, ignoreCase = true)) 1 else 0

    private fun String.hasAnyMarker(vararg markers: String): Int = if (markers.any { contains(it, ignoreCase = true) }) 1 else 0

    private fun String.cleanDebug(): String = replace(WHITESPACE_REGEX, " ")
        .replace("|", "/")
        .trim()
        .take(80)

    private fun Document.hasNextPage(): Boolean {
        if (selectFirst("link[rel=next]") != null) return true

        val nextPage = selectFirst(".page_redirect p.active")
            ?.parent()
            ?.nextElementSibling()
            ?.attr("href")

        return !nextPage.isNullOrBlank() && !nextPage.startsWith("javascript:")
    }

    private fun Document.bookCountValue(label: String): String? = select(".book-counts li")
        .firstOrNull { it.selectFirst(".book-counts__label")?.text()?.contains(label, ignoreCase = true) == true }
        ?.selectFirst(".book-counts__value")
        ?.text()
        ?.trim()
        ?.ifBlank { null }

    private fun String.cleanText(): String = replace(HORIZONTAL_SPACE_REGEX, " ")
        .replace(MULTI_NEWLINE_REGEX, "\n")
        .trim()

    private class Genre(name: String, val id: String) : Filter.TriState(name) {
        override fun toString(): String = name
    }

    private data class ChapterHtml(val html: String, val code: Int, val retryCount: Int)

    private class GenreList(state: List<Genre>) : Filter.Group<Genre>("Thể loại", state)

    private class SelectOption(val name: String, val id: String) {
        override fun toString(): String = name
    }

    private open class UriPartFilter(
        name: String,
        val param: String,
        options: Array<SelectOption>,
    ) : Filter.Select<SelectOption>(name, options) {
        val selected: SelectOption get() = values[state]
    }

    private class CountryFilter : UriPartFilter("Quốc gia", "country", COUNTRY_OPTIONS)

    private class StatusFilter : UriPartFilter("Tình trạng", "status", STATUS_OPTIONS)

    private class ChapterCountFilter : UriPartFilter("Số lượng chương", "minchapter", CHAPTER_COUNT_OPTIONS)

    private class SortByFilter : UriPartFilter("Sắp xếp", "sort", SORT_OPTIONS)

    private fun getGenreList() = listOf(
        Genre("Action", "26"),
        Genre("Adventure", "27"),
        Genre("Anime", "62"),
        Genre("Chuyển Sinh", "91"),
        Genre("Cổ Đại", "90"),
        Genre("Comedy", "28"),
        Genre("Comic", "60"),
        Genre("Demons", "99"),
        Genre("Detective", "100"),
        Genre("Doujinshi", "96"),
        Genre("Drama", "29"),
        Genre("Fantasy", "30"),
        Genre("Gender Bender", "45"),
        Genre("Harem", "47"),
        Genre("Historical", "51"),
        Genre("Horror", "44"),
        Genre("Huyền Huyễn", "468"),
        Genre("Isekai", "85"),
        Genre("Josei", "54"),
        Genre("Mafia", "69"),
        Genre("Magic", "58"),
        Genre("Manga", "469"),
        Genre("Manhua", "35"),
        Genre("Manhwa", "49"),
        Genre("Martial Arts", "41"),
        Genre("Military", "101"),
        Genre("Mystery", "39"),
        Genre("Ngôn Tình", "87"),
        Genre("One shot", "95"),
        Genre("Psychological", "40"),
        Genre("Romance", "36"),
        Genre("School Life", "37"),
        Genre("Sci-fi", "43"),
        Genre("Seinen", "42"),
        Genre("Shoujo", "38"),
        Genre("Shoujo Ai", "98"),
        Genre("Shounen", "31"),
        Genre("Shounen Ai", "86"),
        Genre("Slice of life", "46"),
        Genre("Sports", "57"),
        Genre("Supernatural", "32"),
        Genre("Tragedy", "52"),
        Genre("Trọng Sinh", "82"),
        Genre("Truyện Màu", "92"),
        Genre("Webtoon", "55"),
        Genre("Xuyên Không", "88"),
    )

    companion object {
        private val HORIZONTAL_SPACE_REGEX = Regex("[\\t\\x0B\\f\\r ]+")
        private val MULTI_NEWLINE_REGEX = Regex("\\n{2,}")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val CHAPTER_PATH_REGEX = Regex("""-chap(?:ter)?-[^/]+(?:\.html)?$""", RegexOption.IGNORE_CASE)
        private val CHAPTER_NUMBER_REGEX = Regex("""(?:chap|chapter|chương)\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)
        private val CHAPTER_IMAGE_REGEX = Regex("""https?:\\?/\\?/i\d+\.truyenvua\.com(?:\\?/|/)[^"'\s<>]+?\.(?:jpg|jpeg|png|webp)(?:\?[^"'\s<>]*)?""", RegexOption.IGNORE_CASE)
        private const val CHAPTER_IMAGE_SELECTOR = "#chapter_content .page-chapter img, .chapter_content .page-chapter img"
        private val TITLE_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val DOUBLE_SLASH_REGEX = Regex("/{2,}")
        private val DUPLICATE_HTML_REGEX = Regex("""(?:\.html)+$""", RegexOption.IGNORE_CASE)
        private const val TRUYENGGVN_HOST = "truyenggvn.com"

        private val COUNTRY_OPTIONS = arrayOf(
            SelectOption("Tất cả", "0"),
            SelectOption("Trung Quốc", "1"),
            SelectOption("Việt Nam", "2"),
            SelectOption("Hàn Quốc", "3"),
            SelectOption("Nhật Bản", "4"),
            SelectOption("Mỹ", "5"),
        )

        private val STATUS_OPTIONS = arrayOf(
            SelectOption("Tất cả", "-1"),
            SelectOption("Đang tiến hành", "0"),
            SelectOption("Hoàn thành", "2"),
        )

        private val CHAPTER_COUNT_OPTIONS = arrayOf(
            SelectOption("> 0", "0"),
            SelectOption(">= 50", "50"),
            SelectOption(">= 100", "100"),
            SelectOption(">= 200", "200"),
            SelectOption(">= 300", "300"),
            SelectOption(">= 400", "400"),
            SelectOption(">= 500", "500"),
        )

        private val SORT_OPTIONS = arrayOf(
            SelectOption("Ngày đăng giảm dần", "0"),
            SelectOption("Ngày đăng tăng dần", "1"),
            SelectOption("Ngày cập nhật giảm dần", "2"),
            SelectOption("Ngày cập nhật tăng dần", "3"),
            SelectOption("Lượt xem giảm dần", "4"),
            SelectOption("Lượt xem tăng dần", "5"),
        )
    }
}
