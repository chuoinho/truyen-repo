package eu.kanade.tachiyomi.extension.all.mangadex

import android.content.SharedPreferences
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import keiyoushi.utils.getPreferences
import keiyoushi.utils.parseAs
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class MangaDex :
    HttpSource(),
    ConfigurableSource {

    override val name = "MangaDex"

    override val lang = "all"

    override val baseUrl = MD_BASE_URL

    override val supportsLatest = true

    private val preferences: SharedPreferences = getPreferences()

    override val client: OkHttpClient = network.client.newBuilder()
        .rateLimit(3)
        .build()

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Accept", "application/json")
        .add("Referer", "$baseUrl/")
        .add("Origin", baseUrl)

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ListPreference(screen.context).apply {
            key = LANGUAGE_PREF
            title = "Ngon ngu chapter"
            entries = LANGUAGE_ENTRIES
            entryValues = LANGUAGE_VALUES
            summary = "%s"
            setDefaultValue(DEFAULT_LANGUAGE)
        }.also(screen::addPreference)
    }

    override fun popularMangaRequest(page: Int): Request = mangaListRequest(page, SortOption("followedCount", "desc"))

    override fun popularMangaParse(response: Response): MangasPage = mangaListParse(response)

    override fun latestUpdatesRequest(page: Int): Request = mangaListRequest(page, SortOption("latestUploadedChapter", "desc"))

    override fun latestUpdatesParse(response: Response): MangasPage = mangaListParse(response)

    private fun mangaListRequest(
        page: Int,
        sort: SortOption,
        query: String = "",
        status: String = "",
    ): Request {
        val url = "$MD_API_URL/manga".toHttpUrl().newBuilder().apply {
            addQueryParameter("limit", MANGA_LIMIT.toString())
            addQueryParameter("offset", ((page - 1) * MANGA_LIMIT).toString())
            selectedLanguage().takeIf { it.isNotBlank() }?.let {
                addQueryParameter("availableTranslatedLanguage[]", it)
            }
            addQueryParameter("includes[]", MD_COVER_ART)
            DEFAULT_CONTENT_RATINGS.forEach { addQueryParameter("contentRating[]", it) }
            if (query.isNotBlank()) {
                addQueryParameter("title", query)
            }
            if (status.isNotBlank()) {
                addQueryParameter("status[]", status)
            }
            addQueryParameter("order[${sort.field}]", sort.direction)
        }.build()

        return GET(url, headers)
    }

    private fun mangaListParse(response: Response): MangasPage {
        val data = response.parseAs<MdMangaListResponse>()
        val displayLanguage = displayLanguage()
        return MangasPage(
            data.data.map { it.toSManga(displayLanguage) },
            data.hasNextPage,
        )
    }

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val sort = filters.filterIsInstance<SortFilter>().firstOrNull()?.selected
            ?: SortFilter.DEFAULT
        val status = filters.filterIsInstance<StatusFilter>().firstOrNull()?.selected?.value.orEmpty()

        val requestSort = if (query.isNotBlank()) {
            SortOption("relevance", "desc")
        } else {
            SortOption(sort.value, sort.direction)
        }

        return mangaListRequest(page, requestSort, query, status)
    }

    override fun searchMangaParse(response: Response): MangasPage = mangaListParse(response)

    override fun getFilterList(): FilterList = FilterList(
        Filter.Header("Ngon ngu chapter doi trong cai dat source"),
        SortFilter(),
        StatusFilter(),
    )

    override fun mangaDetailsRequest(manga: SManga): Request {
        val url = "$MD_API_URL/manga/${manga.url}".toHttpUrl().newBuilder()
            .addQueryParameter("includes[]", MD_COVER_ART)
            .addQueryParameter("includes[]", MD_AUTHOR)
            .addQueryParameter("includes[]", MD_ARTIST)
            .build()
        return GET(url, headers)
    }

    override fun mangaDetailsParse(response: Response): SManga = response.parseAs<MdMangaResponse>().data.toSMangaDetails(displayLanguage())

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/title/${manga.url}"

    override fun chapterListRequest(manga: SManga): Request {
        val url = "$MD_API_URL/manga/${manga.url}/feed".toHttpUrl().newBuilder().apply {
            addQueryParameter("limit", CHAPTER_LIMIT.toString())
            addQueryParameter("offset", "0")
            selectedLanguage().takeIf { it.isNotBlank() }?.let {
                addQueryParameter("translatedLanguage[]", it)
            }
            addQueryParameter("includes[]", MD_SCANLATION_GROUP)
            addQueryParameter("includeFuturePublishAt", "0")
            addQueryParameter("includeEmptyPages", "0")
            addQueryParameter("order[volume]", "desc")
            addQueryParameter("order[chapter]", "desc")
        }.build()
        return GET(url, headers)
    }

    override fun chapterListParse(response: Response): List<SChapter> {
        var dto = response.parseAs<MdChapterListResponse>()
        val chapters = dto.data.toMutableList()

        while (dto.hasNextPage) {
            val nextUrl = response.request.url.newBuilder()
                .setQueryParameter("offset", (dto.offset + dto.limit).toString())
                .build()
            dto = client.newCall(GET(nextUrl, headers)).execute().parseAs()
            chapters += dto.data
        }

        return chapters.map { it.toSChapter() }
    }

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/chapter/${chapter.url}"

    override fun pageListRequest(chapter: SChapter): Request = GET("$MD_API_URL/at-home/server/${chapter.url}", headers)

    override fun pageListParse(response: Response): List<Page> = response.parseAs<MdAtHomeResponse>().toPages(dataSaver = false)

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    private fun selectedLanguage(): String = preferences.getString(LANGUAGE_PREF, DEFAULT_LANGUAGE).orEmpty()

    private fun displayLanguage(): String = selectedLanguage()

    private class SortFilter : Filter.Select<SelectOption>("Sap xep", OPTIONS) {
        val selected: SelectOption get() = values[state]

        companion object {
            val DEFAULT = SelectOption("Moi cap nhat", "latestUploadedChapter", "desc")
            private val OPTIONS = arrayOf(
                DEFAULT,
                SelectOption("Pho bien", "followedCount", "desc"),
                SelectOption("Ten A-Z", "title", "asc"),
                SelectOption("Nam moi", "year", "desc"),
            )
        }
    }

    private class StatusFilter : Filter.Select<SelectOption>("Trang thai", OPTIONS) {
        val selected: SelectOption get() = values[state]

        companion object {
            private val OPTIONS = arrayOf(
                SelectOption("Tat ca", ""),
                SelectOption("Dang tien hanh", "ongoing"),
                SelectOption("Hoan thanh", "completed"),
                SelectOption("Tam dung", "hiatus"),
                SelectOption("Da huy", "cancelled"),
            )
        }
    }

    private class SelectOption(
        val name: String,
        val value: String,
        val direction: String = "desc",
    ) {
        override fun toString(): String = name
    }

    private data class SortOption(val field: String, val direction: String)

    companion object {
        private const val MANGA_LIMIT = 20
        private const val CHAPTER_LIMIT = 500
        private const val LANGUAGE_PREF = "preferred_language"
        private const val DEFAULT_LANGUAGE = ""

        private val DEFAULT_CONTENT_RATINGS = listOf("safe", "suggestive")

        private val LANGUAGE_ENTRIES = arrayOf(
            "Tat ca",
            "Tieng Viet",
            "English",
            "Japanese",
            "Korean",
            "Chinese",
            "Chinese Traditional",
            "Thai",
            "Indonesian",
            "French",
            "Spanish",
            "Russian",
            "Portuguese BR",
        )

        private val LANGUAGE_VALUES = arrayOf(
            "",
            "vi",
            "en",
            "ja",
            "ko",
            "zh",
            "zh-hk",
            "th",
            "id",
            "fr",
            "es",
            "ru",
            "pt-br",
        )
    }
}
