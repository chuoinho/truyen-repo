package eu.kanade.tachiyomi.extension.vi.cuutruyen

import android.content.SharedPreferences
import android.util.Base64
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonRequestBody
import keiyoushi.utils.tryParse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.jsoup.parser.Parser
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class CuuTruyen :
    HttpSource(),
    ConfigurableSource {

    override val name = "CuuTruyen"

    override val baseUrl: String
        get() = resolvedBaseUrl

    private val resolvedBaseUrl by lazy { getOverrideBaseUrlOrNull() ?: resolveBaseUrl() }

    override val lang = "vi"

    override val supportsLatest = true

    private val preferences: SharedPreferences by getPreferencesLazy()

    override val client = network.client.newBuilder()
        .addInterceptor(CuuTruyenImageInterceptor())
        .addInterceptor(CuuTruyenCronetInterceptor { baseUrl })
        .addInterceptor(CuuTruyenWebViewInterceptor { baseUrl })
        .addInterceptor { chain ->
            val request = chain.request()
            val response = chain.proceed(request)

            if (!request.url.toString().startsWith(baseUrl)) return@addInterceptor response
            if (request.url.encodedPath.startsWith("/api/")) return@addInterceptor response

            val body = response.peekBody(Long.MAX_VALUE).string()
            if (!body.contains("wire:initial-data") || !body.contains("enter-secret")) {
                return@addInterceptor response
            }

            response.close()
            submitConfiguredPassword(chain, body)
            chain.proceed(request)
        }
        .rateLimit(5)
        .build()

    override fun headersBuilder() = super.headersBuilder()
        .add("Referer", "$baseUrl/")

    private val apiHeaders by lazy {
        headersBuilder()
            .add("Accept", "application/json")
            .build()
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = "website_password"
            title = "Máº­t kháº©u truy cáº­p website"
            summary = "Máº·c Ä‘á»‹nh: $DEFAULT_PASSWORD"
            setDefaultValue(DEFAULT_PASSWORD)
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = BASE_URL_PREF
            title = "Ghi de URL co so"
            summary = "Nhap domain CuuTruyen dang vao duoc, vi du: https://cuutruyen.net"
            setDefaultValue("")
        }.also(screen::addPreference)
    }

    // ============================== Popular ===============================

    override fun popularMangaRequest(page: Int): Request {
        val url = "$baseUrl/api/v2/mangas/top".toHttpUrl().newBuilder()
            .addQueryParameter("duration", "month")
            .addQueryParameter("page", page.toString())
            .build()
        return GET(url, apiHeaders)
    }

    override fun popularMangaParse(response: Response): MangasPage = parsePagedMangaList(response)

    // =============================== Latest ===============================

    override fun latestUpdatesRequest(page: Int): Request {
        val url = "$baseUrl/api/v2/mangas/recently_updated".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .build()
        return GET(url, apiHeaders)
    }

    override fun latestUpdatesParse(response: Response): MangasPage = parsePagedMangaList(response)

    // =============================== Search ===============================

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val tagExpression = filters.toTagExpression()
        if (query.isBlank() && tagExpression.isBlank()) return latestUpdatesRequest(page)

        val url = "$baseUrl/api/v2/mangas/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("tags", tagExpression)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("per_page", SEARCH_PAGE_SIZE.toString())
            .build()
        return GET(url, apiHeaders)
    }

    override fun searchMangaParse(response: Response): MangasPage = parsePagedMangaList(response)

    override fun getFilterList(): FilterList = getFilters()

    // =============================== Details ==============================

    override fun mangaDetailsRequest(manga: SManga): Request {
        val mangaId = manga.url.substringAfterLast("/")
        return GET("$baseUrl/api/v2/mangas/$mangaId", apiHeaders)
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/truyen/${manga.url.substringAfterLast("/")}"

    override fun mangaDetailsParse(response: Response): SManga {
        val manga = response.parseAs<CuuTruyenMangaResponse>().data

        return SManga.create().apply {
            url = "/mangas/${manga.id}"
            title = manga.name
            author = manga.author?.name
            genre = manga.tags.joinToString { it.name }
            thumbnail_url = manga.coverUrl ?: manga.coverMobileUrl
            description = manga.description?.takeIf { it.isNotBlank() }
            status = SManga.UNKNOWN
        }
    }

    // ============================== Chapters ==============================

    override fun chapterListRequest(manga: SManga): Request {
        val mangaId = manga.url.substringAfterLast("/")
        return GET("$baseUrl/api/v2/mangas/$mangaId/chapters", apiHeaders)
    }

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/chapters/${chapter.url.substringAfterLast("/")}"

    override fun chapterListParse(response: Response): List<SChapter> = response.parseAs<CuuTruyenChapterListResponse>().data.map { chapter ->
        SChapter.create().apply {
            url = "/chapters/${chapter.id}"
            name = listOfNotNull("Chuong ${chapter.number}", chapter.name)
                .joinToString(": ")
            chapter_number = chapter.order?.toFloat() ?: chapter.number.toFloatOrNull() ?: -1f
            date_upload = parseDate(chapter.createdAt)
        }
    }

    // ============================== Password ===============================

    private fun submitConfiguredPassword(chain: okhttp3.Interceptor.Chain, html: String) {
        val wireDataStr = WIRE_INITIAL_DATA_REGEX.find(html)?.groupValues?.get(1)
            ?.let { Parser.unescapeEntities(it, true) }
            ?: throw IOException("Gate: wire:initial-data not found")

        val csrfToken = LIVEWIRE_TOKEN_REGEX.find(html)?.groupValues?.get(1)
            ?: throw IOException("Gate: CSRF token not found")

        val password = preferences.getString("website_password", DEFAULT_PASSWORD)!!
            .ifBlank { DEFAULT_PASSWORD }

        val wireData = wireDataStr.parseAs<JsonObject>()
        val fingerprint = wireData["fingerprint"]!!.jsonObject
        val serverMemo = wireData["serverMemo"]!!.jsonObject

        val livewireHeaders = Headers.Builder()
            .add("Content-Type", "application/json")
            .add("X-CSRF-TOKEN", csrfToken)
            .add("X-Livewire", "true")
            .add("Accept", "text/html, application/xhtml+xml")
            .add("Referer", "$baseUrl/")
            .build()

        val submitPayload = buildJsonObject {
            put("fingerprint", fingerprint)
            put("serverMemo", serverMemo)
            putJsonArray("updates") {
                addJsonObject {
                    put("type", "syncInput")
                    putJsonObject("payload") {
                        put("id", "s1")
                        put("name", "password")
                        put("value", password)
                    }
                }
                addJsonObject {
                    put("type", "callMethod")
                    putJsonObject("payload") {
                        put("id", "c1")
                        put("method", "submit")
                        putJsonArray("params") {}
                    }
                }
            }
        }

        val submitRequest = POST(
            "$baseUrl/livewire/message/enter-secret",
            livewireHeaders,
            submitPayload.toJsonRequestBody(),
        )
        chain.proceed(submitRequest).close()
    }

    // =============================== Pages ================================

    override fun pageListRequest(chapter: SChapter): Request = GET("$baseUrl/api/v2${chapter.url}", apiHeaders)

    override fun pageListParse(response: Response): List<Page> {
        val chapter = response.parseAs<CuuTruyenChapterResponse>().data
        val pages = chapter.pages.takeIf { it.isNotEmpty() }
            ?: throw Exception("Could not find page data")

        return pages.sortedBy { it.order }.mapIndexed { index, page ->
            val imageUrl = page.drmData
                ?.let { runCatching { decodeDrmMap(it) }.getOrNull() }
                ?.takeIf { it.isNotEmpty() }
                ?.let { strips ->
                    page.imageUrl.toHttpUrl().newBuilder()
                        .fragment(
                            "${CuuTruyenImageInterceptor.FRAGMENT_PREFIX}${
                                strips.joinToString(",") { strip -> "${strip.destY}-${strip.height}" }
                            }",
                        )
                        .build()
                        .toString()
                } ?: page.imageUrl

            Page(index, imageUrl = imageUrl)
        }
    }

    override fun imageRequest(page: Page): Request {
        val imageHeaders = headers.newBuilder()
            .set("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
            .build()
        return GET(page.imageUrl!!, imageHeaders)
    }

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    // ============================= Utilities ==============================

    private fun parsePagedMangaList(response: Response): MangasPage {
        val result = response.parseAs<CuuTruyenMangaListResponse>()
        val hasNextPage = result.metadata
            ?.let { it.currentPage < it.totalPages }
            ?: result.data.isNotEmpty()

        return MangasPage(result.data.map { it.toSManga() }, hasNextPage)
    }

    private fun CuuTruyenManga.toSManga(): SManga = SManga.create().apply {
        url = "/mangas/$id"
        title = name
        author = authorName
        thumbnail_url = coverUrl ?: coverMobileUrl
    }

    private fun parseDate(dateStr: String?): Long = dateStr
        ?.takeIf { it.isNotBlank() }
        ?.let { date ->
            dateFormats.firstNotNullOfOrNull { format -> format.tryParse(date) }
        }
        ?: 0L

    private fun decodeDrmMap(drmData: String): List<CuuTruyenStripInfo> {
        val encrypted = Base64.decode(drmData, Base64.DEFAULT)
        val key = DRM_XOR_KEY.toByteArray(StandardCharsets.US_ASCII)

        val plainBytes = ByteArray(encrypted.size)
        for (i in encrypted.indices) {
            plainBytes[i] = (encrypted[i].toInt() xor key[i % key.size].toInt()).toByte()
        }

        val plain = plainBytes.toString(StandardCharsets.UTF_8)
        if (!plain.startsWith(DRM_MAP_PREFIX)) return emptyList()

        return plain.removePrefix(DRM_MAP_PREFIX)
            .split('|')
            .mapNotNull { token ->
                val destY = token.substringBefore('-').toIntOrNull()
                val height = token.substringAfter('-', "").toIntOrNull()
                if (destY == null || height == null || destY < 0 || height <= 0) {
                    null
                } else {
                    CuuTruyenStripInfo(destY, height)
                }
            }
    }

    private fun resolveBaseUrl(): String = runCatching {
        resolveBaseUrlFromAccessPage()
    }.getOrNull() ?: FALLBACK_BASE_URL

    private fun getOverrideBaseUrlOrNull(): String? = preferences.getString(BASE_URL_PREF, null)
        ?.trim()
        ?.trimEnd('/')
        ?.takeIf { it.isNotBlank() }
        ?.toHttpUrlOrNull()
        ?.newBuilder()
        ?.encodedPath("")
        ?.query(null)
        ?.fragment(null)
        ?.build()
        ?.toString()
        ?.trimEnd('/')

    private fun resolveBaseUrlFromAccessPage(): String? {
        network.client.newCall(GET(ACCESS_PAGE_URL)).execute().use { response ->
            val redirectedUrl = response.request.url
            if (redirectedUrl.host != ACCESS_PAGE_HOST) {
                return redirectedUrl.newBuilder()
                    .encodedPath("")
                    .query(null)
                    .fragment(null)
                    .build()
                    .toString()
                    .trimEnd('/')
            }

            val html = response.body.string()
            val domains = parseCuuTruyenBaseUrls(html).ifEmpty {
                parseScriptBaseUrls(html, redirectedUrl)
            }

            return domains.firstOrNull()
        }
    }

    private fun parseScriptBaseUrls(html: String, pageUrl: okhttp3.HttpUrl): List<String> {
        val domains = mutableListOf<String>()

        SCRIPT_SRC_REGEX.findAll(html)
            .map { it.groupValues[1].replace("&amp;", "&") }
            .forEach { src ->
                val scriptUrl = pageUrl.resolve(src) ?: return@forEach
                runCatching {
                    network.client.newCall(GET(scriptUrl)).execute().use { response ->
                        domains += parseCuuTruyenBaseUrls(response.body.string())
                    }
                }
            }

        return domains.distinct()
    }

    private fun parseCuuTruyenBaseUrls(content: String): List<String> = HTTPS_ORIGIN_REGEX.findAll(content)
        .mapNotNull { normalizeCuuTruyenBaseUrl(it.value) }
        .distinct()
        .toList()

    private fun normalizeCuuTruyenBaseUrl(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val host = parsed.host.removePrefix("www.")

        if (host.endsWith("pages.dev") || host.endsWith("workers.dev")) return null
        if (!host.startsWith("cuutruyen") && !host.startsWith("hetcuutruyen") && !host.startsWith("nettrom")) {
            return null
        }

        return parsed.newBuilder()
            .encodedPath("")
            .query(null)
            .fragment(null)
            .build()
            .toString()
            .trimEnd('/')
    }

    companion object {
        private val HTTPS_ORIGIN_REGEX = Regex("""https://[a-z0-9.-]+""", RegexOption.IGNORE_CASE)
        private val SCRIPT_SRC_REGEX = Regex("""src="([^"]+\.js)"""")
        private val WIRE_INITIAL_DATA_REGEX = Regex("""wire:initial-data="([^"]+)"""")
        private val LIVEWIRE_TOKEN_REGEX = Regex("""livewire_token\s*=\s*'([^']+)'""")
        private const val DRM_XOR_KEY = "3141592653589793"
        private const val DRM_MAP_PREFIX = "#v4|"
        private const val ACCESS_PAGE_URL = "https://truycapcuutruyen.pages.dev/"
        private const val ACCESS_PAGE_HOST = "truycapcuutruyen.pages.dev"
        private const val FALLBACK_BASE_URL = "https://cuutruyen.net"
        private const val DEFAULT_PASSWORD = "5"
        private const val BASE_URL_PREF = "overrideBaseUrl"
        private const val SEARCH_PAGE_SIZE = 24
        private val dateFormats = arrayOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
        ).map { pattern ->
            SimpleDateFormat(pattern, Locale.ROOT).apply {
                timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
            }
        }
    }
}

data class CuuTruyenStripInfo(
    val destY: Int,
    val height: Int,
)
