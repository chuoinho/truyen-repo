package eu.kanade.tachiyomi.extension.vi.minotruyen

import android.util.Base64
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.interceptor.rateLimitHost
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import keiyoushi.utils.parseAs
import keiyoushi.utils.tryParse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class MinoTruyen(
    override val name: String,
    private val fixedCategory: String,
    override val id: Long,
) : HttpSource() {

    override val lang = "vi"

    override val baseUrl: String
        get() = resolvedBaseUrl

    private val redirectUrl = "https://minotruyen.pages.dev/r/manga"

    private val resolvedBaseUrl by lazy { resolveBaseUrl() }

    private val apiUrl = "https://api.cloudkk-v1.xyz/api"

    override val supportsLatest = true

    private val genreOptions by lazy { resolveGenreOptions() }

    override fun headersBuilder() = super.headersBuilder()
        .add("Referer", "$baseUrl/")

    private val apiHeaders by lazy { headersBuilder().add("Origin", baseUrl).build() }

    override val client = network.cloudflareClient.newBuilder()
        .rateLimitHost(apiUrl.toHttpUrl(), 3)
        .addInterceptor(MinoImageInterceptor())
        .build()

    // ============================== Popular ===============================

    override fun popularMangaRequest(page: Int): Request = apiMangaListRequest(page, featured = true)

    override fun popularMangaParse(response: Response): MangasPage = parseApiMangaPage(response)

    // =============================== Latest ===============================

    override fun latestUpdatesRequest(page: Int): Request = apiMangaListRequest(page, featured = false)

    override fun latestUpdatesParse(response: Response): MangasPage = parseApiMangaPage(response)

    private fun Book.toSManga() = SManga.create().apply {
        url = "/books/$bookId"
        title = this@toSManga.title.trim()
        thumbnail_url = resolveThumbnailUrl(covers.firstOrNull()?.url)
        status = parseStatus(this@toSManga.status)
    }

    private fun ApiBook.toSManga() = SManga.create().apply {
        url = "/${category ?: DEFAULT_CATEGORY}/books/$bookId"
        title = info?.title?.trim().orEmpty()
        thumbnail_url = resolveThumbnailUrl(cover?.imageUrl)
        description = this@toSManga.description
        genre = tags.joinToString { it.name }
        status = parseStatus(this@toSManga.status)
    }

    // =============================== Search ===============================

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val url = "$apiUrl/books".toHttpUrl().newBuilder()
            .addQueryParameter("take", PAGE_SIZE.toString())
            .addQueryParameter("page", page.toString())

        if (query.isNotBlank()) {
            url.addQueryParameter("q", query)
        }
        val category = filters.filterIsInstance<CategoryFilter>().firstOrNull()
            ?.toUriPart()
            ?: fixedCategory
        url.addQueryParameter("category", category)
        filters.filterIsInstance<OrderFilter>().firstOrNull()
            ?.toUriPart()
            ?.let { url.addQueryParameter("order", it) }
        filters.filterIsInstance<GenreFilter>().firstOrNull()
            ?.selectedValues()
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(",")
            ?.let { url.addQueryParameter("genres", it) }
        filters.filterIsInstance<FeaturedFilter>().firstOrNull()
            ?.takeIf { it.state }
            ?.let { url.addQueryParameter("isFeatured", "true") }
        filters.filterIsInstance<AuthorFilter>().firstOrNull()
            ?.state
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { url.addQueryParameter("author", it) }

        return GET(url.build(), apiHeaders)
    }

    override fun searchMangaParse(response: Response): MangasPage = parseApiMangaPage(response)

    override fun getFilterList(): FilterList = FilterList(
        Filter.Header("Bo loc dung chung voi tim kiem"),
        OrderFilter(),
        GenreFilter(genreOptions.map { Genre(it.first, it.second) }),
        FeaturedFilter(),
        AuthorFilter(),
    )

    private fun resolveGenreOptions(): List<Pair<String, String>> = (fetchGenreOptions() + fallbackGenreOptions())
        .distinctBy { it.second }
        .sortedBy { it.first.lowercase(Locale.ROOT) }

    private fun fetchGenreOptions(): List<Pair<String, String>> = runCatching {
        CATEGORY_OPTIONS.drop(1).flatMap { category ->
            (1..GENRE_FETCH_PAGES).flatMap { page ->
                val url = "$baseUrl/${category.second}".toHttpUrl().newBuilder()
                    .apply {
                        if (page > 1) {
                            addQueryParameter("page", page.toString())
                        }
                    }
                    .build()

                client.newCall(GET(url, headers)).execute().use { response ->
                    if (!response.isSuccessful) {
                        emptyList()
                    } else {
                        parseGenreOptionsFromHtml(response.body.string())
                    }
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun parseGenreOptionsFromHtml(html: String): List<Pair<String, String>> {
        val content = decodeNextData(html).ifBlank { html }
        return TAG_REGEX.findAll(content)
            .mapNotNull { match ->
                val name = decodeJsonString(match.groupValues[1]).cleanGenreName()
                val slug = decodeJsonString(match.groupValues[2]).trim()
                if (name.isBlank() || slug.isBlank()) {
                    null
                } else {
                    name to slug
                }
            }
            .distinctBy { it.second }
            .toList()
    }

    private fun decodeJsonString(value: String): String = runCatching { "\"$value\"".parseAs<String>() }.getOrDefault(value)

    private fun String.cleanGenreName(): String = replace(WHITESPACE_REGEX, " ").trim()

    private fun fallbackGenreOptions(): Array<Pair<String, String>> = MANGA_GENRE_OPTIONS + HENTAI_GENRE_OPTIONS

    private fun apiMangaListRequest(page: Int, featured: Boolean): Request {
        val url = "$apiUrl/books".toHttpUrl().newBuilder()
            .addQueryParameter("take", PAGE_SIZE.toString())
            .addQueryParameter("page", page.toString())
            .apply {
                addQueryParameter("category", fixedCategory)
                if (featured) {
                    addQueryParameter("isFeatured", "true")
                }
            }
            .build()

        return GET(url, apiHeaders)
    }

    private fun parseApiMangaPage(response: Response): MangasPage {
        response.use {
            val result = it.parseAs<ApiBooksResponse>()
            val currentPage = it.request.url.queryParameter("page")?.toIntOrNull() ?: 1
            val hasNextPage = result.meta?.pageCount?.let { pageCount -> currentPage < pageCount }
                ?: result.data.books.isNotEmpty()
            return MangasPage(result.data.books.map { book -> book.toSManga() }, hasNextPage)
        }
    }

    // =============================== Details ==============================

    override fun mangaDetailsRequest(manga: SManga): Request {
        val bookId = extractBookId(manga.url)
        return GET("$apiUrl/books/$bookId", apiHeaders)
    }

    override fun getMangaUrl(manga: SManga): String {
        val category = extractCategory(manga.url)
        return "$baseUrl/$category/books/${extractBookId(manga.url)}"
    }

    override fun mangaDetailsParse(response: Response): SManga {
        val result = response.parseAs<ApiBookDetailResponse>()
        return result.data.book.toSManga()
    }

    private fun parseStatus(status: Int?): Int = when (status) {
        1 -> SManga.ONGOING
        2 -> SManga.COMPLETED
        else -> SManga.UNKNOWN
    }

    private fun parseStatus(status: String?): Int = when (status?.lowercase(Locale.ROOT)) {
        "main", "ongoing" -> SManga.ONGOING
        "completed", "complete", "done" -> SManga.COMPLETED
        else -> SManga.UNKNOWN
    }

    // ============================== Chapters ==============================

    override fun chapterListRequest(manga: SManga): Request {
        val bookId = extractBookId(manga.url)
        val url = "$apiUrl/books/$bookId/chapters".toHttpUrl().newBuilder()
            .addQueryParameter("order", "desc")
            .addQueryParameter("take", "5000")
            .build()
        return GET(url, apiHeaders)
    }

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/${extractCategory(chapter.url)}${chapter.url}"

    override fun chapterListParse(response: Response): List<SChapter> {
        val bookId = response.request.url.encodedPath
            .substringAfter("/books/")
            .substringBefore("/")
        val result = response.parseAs<ApiChaptersResponse>()
        return result.data.chapters.map { chapter ->
            SChapter.create().apply {
                url = "/books/$bookId/chapters/${chapter.chapterId}/${chapter.chapterNumber}"
                name = chapter.title?.takeIf { it.isNotBlank() }
                    ?.let { "Chapter ${chapter.chapterNumber}: $it" }
                    ?: "Chapter ${chapter.chapterNumber}"
                date_upload = parseDate(chapter.createdAt)
            }
        }
    }

    private fun parseDate(dateStr: String?): Long = dateStr
        ?.takeIf { it.isNotBlank() }
        ?.let { date ->
            dateFormats.firstNotNullOfOrNull { format -> format.tryParse(date) }
        }
        ?: 0L

    // =============================== Pages ================================

    override fun pageListRequest(chapter: SChapter): Request {
        val bookId = chapter.url.substringAfter("/books/").substringBefore("/")
        if (chapter.url.contains("/chapters/")) {
            val chapterId = chapter.url.substringAfter("/chapters/").substringBefore("/")
            return GET("$apiUrl/books/$bookId/chapters/$chapterId", apiHeaders)
        }

        val chapterNumber = chapter.url.substringAfter("/books/$bookId/").substringBefore("/")
        val url = "$apiUrl/books/$bookId/chapters".toHttpUrl().newBuilder()
            .addQueryParameter("order", "desc")
            .addQueryParameter("take", "5000")
            .addQueryParameter("targetChapter", chapterNumber)
            .build()
        return GET(url, apiHeaders)
    }

    private fun extractBookId(url: String): String = url.substringAfter("/books/").substringBefore("/")
        .ifBlank { url.substringAfterLast("/") }

    private fun extractCategory(url: String): String {
        val firstPathSegment = url.trimStart('/').substringBefore("/")
        return CATEGORY_OPTIONS.firstOrNull { it.second == firstPathSegment }?.second ?: DEFAULT_CATEGORY
    }

    override fun pageListParse(response: Response): List<Page> {
        response.request.url.queryParameter("targetChapter")?.let { targetChapter ->
            val chapters = response.parseAs<ApiChaptersResponse>().data.chapters
            val chapter = chapters.firstOrNull { it.chapterNumber == targetChapter }
                ?: throw Exception("Chapter $targetChapter not found")
            val bookId = response.request.url.encodedPath
                .substringAfter("/books/")
                .substringBefore("/")

            client.newCall(GET("$apiUrl/books/$bookId/chapters/${chapter.chapterId}", apiHeaders)).execute().use {
                return parseApiPages(it.parseAs<ApiChapterResponse>())
            }
        }

        val result = response.parseAs<ApiChapterResponse>()
        return parseApiPages(result)
    }

    private fun parseApiPages(result: ApiChapterResponse): List<Page> {
        val chapter = result.data.chapter ?: throw Exception("Chapter images not found")
        return chapter.images
            .sortedBy { it.order }
            .mapIndexed { index, image ->
                val server = selectApiImageServer(image.servers)
                    ?: throw Exception("No image server found")
                Page(index, imageUrl = buildImageUrl(server))
            }
    }

    private fun selectImageServer(servers: List<ChapterServer>): ChapterServer? {
        val candidates = servers.filter { it.content.isNotEmpty() }
        if (candidates.isEmpty()) return null

        return candidates.firstOrNull { server ->
            server.content.any { page ->
                val host = normalizeImageUrl(page.imageUrl).toHttpUrlOrNull()?.host.orEmpty()
                host.isNotEmpty() && !host.contains("ibyteimg.com", ignoreCase = true)
            }
        } ?: candidates.first()
    }

    private fun selectApiImageServer(servers: List<ApiImageServer>): ApiImageServer? {
        if (servers.isEmpty()) return null
        return servers.firstOrNull { server ->
            val host = normalizeImageUrl(server.imageUrl).toHttpUrlOrNull()?.host.orEmpty()
            host.isNotEmpty() && !host.contains("ibyteimg.com", ignoreCase = true)
        } ?: servers.first()
    }

    private fun buildImageUrl(server: ApiImageServer): String {
        val normalizedImageUrl = normalizeImageUrl(server.imageUrl)
        return server.drmData
            ?.let { decodeDrmMap(it) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { strips ->
                val map = strips.joinToString(",") { "${it.destY}-${it.height}" }
                normalizedImageUrl.toHttpUrl().newBuilder()
                    .fragment("$DRM_FRAGMENT_PREFIX$map")
                    .build()
                    .toString()
            }
            ?: normalizedImageUrl
    }

    private fun normalizeImageUrl(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        url.startsWith("/") -> "$baseUrl$url"
        else -> url
    }

    private fun resolveBaseUrl(): String = runCatching {
        resolveBaseUrlFromRedirect()
    }.getOrNull() ?: FALLBACK_BASE_URL

    private fun resolveBaseUrlFromRedirect(): String? {
        val response = network.cloudflareClient.newCall(GET(redirectUrl)).execute()
        response.use {
            val redirectedUrl = it.request.url
            if (redirectedUrl.host != REDIRECT_HOST) {
                return redirectedUrl.newBuilder()
                    .encodedPath("")
                    .query(null)
                    .fragment(null)
                    .build()
                    .toString()
                    .trimEnd('/')
            }

            val html = it.body.string()
            parseMinoBaseUrl(html)?.let { url -> return url }

            SCRIPT_SRC_REGEX.findAll(html)
                .map { match -> match.groupValues[1].replace("&amp;", "&") }
                .filter { src -> src.contains("/app/r/") }
                .forEach { src ->
                    val scriptUrl = redirectedUrl.resolve(src) ?: return@forEach
                    network.cloudflareClient.newCall(GET(scriptUrl)).execute().use { scriptResponse ->
                        parseMinoBaseUrl(scriptResponse.body.string())?.let { url -> return url }
                    }
                }
        }

        return null
    }

    private fun parseMinoBaseUrl(content: String): String? = MINO_BASE_URL_REGEX.find(content)?.value?.trimEnd('/')

    private fun parseMangasFromNextData(nextData: String): List<SManga> = extractBookJsons(nextData)
        .mapNotNull { json ->
            runCatching { json.parseAs<Book>().toSManga() }
                .getOrElse { runCatching { json.parseAs<ApiBook>().toSManga() }.getOrNull() }
        }
        .filter { it.title.isNotBlank() }
        .distinctBy { it.url }

    private fun parseMangaDetailFromHtml(html: String): SManga = extractBookJsons(decodeNextData(html))
        .firstNotNullOfOrNull { json ->
            runCatching {
                val book = json.parseAs<BookDetail>()
                SManga.create().apply {
                    url = "/books/${book.bookId}"
                    title = book.title.trim()
                    thumbnail_url = resolveThumbnailUrl(book.covers.firstOrNull()?.url)
                    author = book.author
                    description = book.description
                    genre = book.tags.joinToString { it.tag.name }
                    status = parseStatus(book.status)
                }
            }.getOrElse {
                runCatching { json.parseAs<ApiBook>().toSManga() }.getOrNull()
            }
        }
        ?: throw Exception("Could not find book data")

    private fun decodeNextData(html: String): String = NEXT_DATA_REGEX.findAll(html)
        .joinToString("") { match ->
            runCatching { "\"${match.groupValues[1]}\"".parseAs<String>() }.getOrDefault("")
        }

    private fun extractBookJsons(content: String): List<String> {
        val results = mutableListOf<String>()
        var searchIndex = 0

        while (true) {
            val keyIndex = content.indexOf(BOOK_KEY, searchIndex)
            if (keyIndex == -1) break

            val objectStart = content.indexOf('{', keyIndex + BOOK_KEY.length)
            if (objectStart == -1) break

            val objectEnd = findJsonObjectEnd(content, objectStart)
            if (objectEnd == -1) break

            results += content.substring(objectStart, objectEnd + 1)
            searchIndex = objectEnd + 1
        }

        return results
    }

    private fun findJsonObjectEnd(content: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false

        for (index in start until content.length) {
            val char = content[index]

            if (escaped) {
                escaped = false
                continue
            }

            when {
                char == '\\' && inString -> escaped = true
                char == '"' -> inString = !inString
                !inString && char == '{' -> depth++
                !inString && char == '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }

        return -1
    }

    private fun resolveThumbnailUrl(url: String?): String? {
        val normalized = url
            ?.takeIf { it.isNotBlank() }
            ?.let(::normalizeImageUrl)
            ?: return null

        val parsed = normalized.toHttpUrlOrNull() ?: return normalized
        if (!parsed.host.contains("ibyteimg.com", ignoreCase = true)) return normalized
        if (parsed.encodedPath.contains("~tplv-", ignoreCase = true)) return normalized
        if (!parsed.encodedPath.startsWith("/obj/")) return normalized

        val host = parsed.host.replace(IBYTE_AD_MARKER, IBYTE_LP_MARKER)
        val objectPath = parsed.encodedPath.removePrefix("/obj/")
        return "https://$host/$objectPath$IBYTE_THUMBNAIL_SUFFIX"
    }

    private fun decodeDrmMap(drmData: String): List<StripInfo> {
        val encrypted = Base64.decode(drmData, Base64.DEFAULT)

        val key = DRM_XOR_KEY.toByteArray(StandardCharsets.US_ASCII)
        val plainBytes = ByteArray(encrypted.size)
        for (i in encrypted.indices) {
            plainBytes[i] = (encrypted[i].toInt() xor key[i % key.size].toInt()).toByte()
        }

        val plain = plainBytes.toString(StandardCharsets.UTF_8)
        if (!plain.startsWith(DRM_MAP_PREFIX)) {
            return emptyList()
        }

        return plain.removePrefix(DRM_MAP_PREFIX)
            .split('|')
            .mapNotNull { token ->
                val dy = token.substringBefore('-').toIntOrNull()
                val height = token.substringAfter('-', "").toIntOrNull()
                if (dy == null || height == null || height <= 0 || dy < 0) {
                    null
                } else {
                    StripInfo(destY = dy, height = height)
                }
            }
    }

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    private class OrderFilter : Filter.Select<String>("Sap xep", ORDER_OPTIONS.map { it.first }.toTypedArray()) {
        fun toUriPart(): String? = ORDER_OPTIONS[state].second.ifBlank { null }
    }

    private class CategoryFilter : Filter.Select<String>("Kho truyen", CATEGORY_OPTIONS.map { it.first }.toTypedArray()) {
        fun toUriPart(): String? = CATEGORY_OPTIONS[state].second.ifBlank { null }
    }

    private class Genre(name: String, val value: String) : Filter.CheckBox(name)

    private class GenreFilter(genres: List<Genre>) : Filter.Group<Genre>("The loai", genres) {
        fun selectedValues(): List<String> = state.filter { it.state }.map { it.value }
    }

    private class FeaturedFilter : Filter.CheckBox("Chi truyen noi bat")

    private class AuthorFilter : Filter.Text("Tac gia")

    companion object {
        private const val AES_KEY = "GCERKSmf28E6nWwrnR8Lz4f7TacKpzMy7aK0rxSB"
        private val ENCRYPTED_DATA_REGEX = Regex("""([a-f0-9]{32}:U2FsdGVk[A-Za-z0-9+/=]+)""")
        private const val DRM_XOR_KEY = "3141592653589793"
        private const val DRM_MAP_PREFIX = "#mino-v1|"
        private const val DRM_FRAGMENT_PREFIX = "mino:"
        private const val IBYTE_AD_MARKER = "-ad-"
        private const val IBYTE_LP_MARKER = "-lp-"
        private const val IBYTE_THUMBNAIL_SUFFIX = "~tplv-375lmtcpo0-resize:200:200.webp"
        private const val REDIRECT_HOST = "minotruyen.pages.dev"
        private const val FALLBACK_BASE_URL = "https://minotruyenv7.xyz"
        private const val DEFAULT_CATEGORY = "manga"
        private const val PAGE_SIZE = 24
        private const val GENRE_FETCH_PAGES = 2
        private val CATEGORY_OPTIONS = arrayOf(
            "Tat ca" to "",
            "Manga" to "manga",
            "Comics" to "comics",
            "Hentai" to "hentai",
        )
        private val ORDER_OPTIONS = arrayOf(
            "Moi nhat" to "",
            "Cu nhat" to "asc",
        )
        private val MANGA_GENRE_OPTIONS = arrayOf(
            "Action" to "action",
            "Adventure" to "adventure",
            "Bá Đạo" to "ba-dao",
            "Bi kịch" to "bi-kich",
            "Chất lượng cao" to "chat-luong-cao",
            "Cổ Đại" to "co-dai",
            "Comedy" to "comedy",
            "Đời thường" to "doi-thuong",
            "Doujinshi" to "doujinshi",
            "Drama" to "drama",
            "Ecchi" to "ecchi",
            "Fantasy" to "fantasy",
            "Gender Bender" to "gender-bender",
            "Hài Hước" to "hai-huoc",
            "Hành Động" to "hanh-dong",
            "Harem" to "harem",
            "Hệ Thống" to "he-thong",
            "Hiện Đại" to "hien-dai",
            "Historical" to "historical",
            "Học Đường" to "hoc-duong",
            "Huyền Huyễn" to "huyen-huyen",
            "Isekai" to "isekai",
            "Lãng Mạn" to "lang-man",
            "Manga" to "manga",
            "Manhua" to "manhua",
            "Manhwa" to "manhwa",
            "Martial Arts" to "martial-arts",
            "Mạt Thế" to "mat-the",
            "Mature" to "mature",
            "Mystery" to "mystery",
            "Ngôn Tình" to "ngon-tinh",
            "OneShot" to "oneshot",
            "Phiêu lưu" to "phieu-luu",
            "Psychological" to "psychological",
            "Romance" to "romance",
            "School Life" to "school-life",
            "Sci-Fi" to "scifi",
            "Seinen" to "seinen",
            "Shoujo" to "shoujo",
            "Shounen" to "shounen",
            "Siêu nhiên" to "sieu-nhien",
            "Slice of Life" to "slice-of-life",
            "Super Power" to "super-power",
            "Supernatural" to "supernatural",
            "Tâm lý" to "tam-ly",
            "Tội phạm" to "toi-pham",
            "Tragedy" to "tragedy",
            "Trọng Sinh" to "trong-sinh",
            "Truyện Màu" to "truyen-mau",
            "Tu Tiên" to "tu-tien",
            "Việt Nam" to "viet-nam",
            "Webtoon" to "webtoon",
            "Xuyên Không" to "xuyen-khong",
        )
        private val HENTAI_GENRE_OPTIONS = arrayOf(
            "18+" to "18",
            "Adult" to "adult",
            "Ahegao" to "ahegao",
            "Armpit" to "armpit",
            "Bạo Dâm" to "bao-dam",
            "BBM" to "bbm",
            "Big Boobs" to "big-boobs",
            "Bikini" to "bikini",
            "Black mail" to "black-mail",
            "Black skin" to "black-skin",
            "Blowjob" to "blowjob",
            "Breast Sucking" to "breast-sucking",
            "Brother" to "brother",
            "Bunny Girl" to "bunny-girl",
            "Catgirl" to "catgirl",
            "Chơi Hai Lỗ" to "choi-hai-lo",
            "Clothed M nude F" to "clothed-m-nude-f",
            "Có che" to "co-che",
            "Collar" to "collar",
            "Color" to "color",
            "Comedy" to "comedy",
            "Cunnilingus" to "cunnilingus",
            "Deepthroat" to "deepthroat",
            "DILF" to "dilf",
            "Dirty Old Man" to "dirty-old-man",
            "Double Penetration" to "double-penetration",
            "Doujinshi" to "doujinshi",
            "Ecchi" to "ecchi",
            "Elf" to "elf",
            "Exhibitionist" to "exhibitionist",
            "Face Mask" to "face-mask",
            "Fantasy" to "fantasy",
            "FFM Threesome" to "ffm-threesome",
            "Filming" to "filming",
            "Fingering" to "fingering",
            "Gangbang" to "gangbang",
            "Gender Bender" to "gender-bender",
            "Group" to "group",
            "Gyaru" to "gyaru",
            "Hairy" to "hairy",
            "Handjob" to "handjob",
            "Harem" to "harem",
            "HentaiVN" to "hentaivn",
            "Housewife" to "housewife",
            "Huge Ass" to "huge-ass",
            "Huge Boobs" to "huge-boobs",
            "Huge Dick" to "huge-dick",
            "Imouto" to "imouto",
            "Impregnation" to "impregnation",
            "Incest" to "incest",
            "Isekai" to "isekai",
            "Kemonomimi" to "kemonomimi",
            "Khỏa thân" to "khoa-than",
            "Kissing" to "kissing",
            "Lactation" to "lactation",
            "Lỗ nhị" to "anal",
            "Loli" to "loli",
            "Manga" to "manga",
            "Masturbation" to "masturbation",
            "Mature" to "mature",
            "Milf" to "milf",
            "Mind Break" to "mind-break",
            "Mind Control" to "mind-control",
            "MMF Threesome" to "mmf-threesome",
            "Monster Girl" to "monster-girl",
            "Nakadashi" to "nakadashi",
            "Netori" to "netori",
            "Ngực Lớn" to "nguc-lon",
            "Nipple stimulation" to "nipple-stimulation",
            "Nô Lệ" to "no-le",
            "NTR" to "ntr",
            "OneShot" to "oneshot",
            "Paizuri" to "paizuri",
            "Pantyhose" to "pantyhose",
            "Pregnant" to "pregnant",
            "Public" to "public",
            "Rape" to "rape",
            "Romance" to "romance",
            "School uniform" to "school-uniform",
            "SchoolGirl" to "schoolgirl",
            "Series" to "series",
            "Sex Toys" to "sex-toys",
            "Shota" to "shota",
            "Sister" to "sister",
            "Sixty-Nine" to "sixtynine",
            "Slave" to "slave",
            "Sleeping" to "sleeping",
            "Slice of Life" to "slice-of-life",
            "Slut" to "slut",
            "Small Chest" to "small-chest",
            "Squirting" to "squirting",
            "Stocking" to "stocking",
            "Swimsuit" to "swimsuit",
            "Teacher" to "teacher",
            "Tomboy" to "tomboy",
            "Tsundere" to "tsundere",
            "Twintails" to "twintails",
            "Uncensored" to "uncensored",
            "Vanilla" to "vanilla",
            "Virgin" to "virgin",
            "X-ray" to "xray",
        )
        private val MINO_BASE_URL_REGEX = Regex("""https://minotruyenv\d+\.xyz""")
        private val SCRIPT_SRC_REGEX = Regex("""src="([^"]+\.js)"""")
        private const val BOOK_KEY = """"book":"""
        private val TAG_REGEX = Regex(""""name":"((?:\\.|[^"\\])*)","slug":"((?:\\.|[^"\\])*)","type":"TAG"""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val NEXT_DATA_REGEX = Regex("""self\.__next_f\.push\(\[1,"((?:\\.|[^"\\])*)"""")
        private val COUNT_PAGE_REGEX = Regex(""""countPage":(\d+)""")

        private val dateFormats = arrayOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
        ).map { pattern ->
            SimpleDateFormat(pattern, Locale.ROOT).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }
}

data class StripInfo(
    val destY: Int,
    val height: Int,
)
