package eu.kanade.tachiyomi.extension.vi.truyendex

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import keiyoushi.utils.parseAs
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class TruyenDex : HttpSource() {

    override val name = "TruyenDex"

    override val lang = "vi"

    override val supportsLatest = true

    override val baseUrl = "https://truyendex.cc/nettrom"

    override val client: OkHttpClient = network.client.newBuilder()
        .rateLimit(3)
        .build()

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Accept", "application/json")
        .add("Referer", "$baseUrl/")
        .add("X-Requested-With", "cubari")

    override fun popularMangaRequest(page: Int): Request = mangaListRequest(page, "followedCount")

    override fun popularMangaParse(response: Response): MangasPage = mangaListParse(response)

    override fun latestUpdatesRequest(page: Int): Request = mangaListRequest(page, "latestUploadedChapter")

    override fun latestUpdatesParse(response: Response): MangasPage = mangaListParse(response)

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request = mangaListRequest(
        page = page,
        order = if (query.isBlank()) "latestUploadedChapter" else "relevance",
        query = query,
    )

    override fun searchMangaParse(response: Response): MangasPage = mangaListParse(response)

    private fun mangaListRequest(page: Int, order: String, query: String = ""): Request {
        val url = "$API_URL/manga".toHttpUrl().newBuilder().apply {
            addQueryParameter("limit", MANGA_LIMIT.toString())
            addQueryParameter("offset", ((page - 1) * MANGA_LIMIT).toString())
            addQueryParameter("availableTranslatedLanguage[]", CHAPTER_LANGUAGE)
            addQueryParameter("includes[]", COVER_ART)
            CONTENT_RATINGS.forEach { addQueryParameter("contentRating[]", it) }
            if (query.isNotBlank()) addQueryParameter("title", query)
            addQueryParameter("order[$order]", "desc")
        }.build()
        return mangaDexRequest(url.toString())
    }

    private fun mangaListParse(response: Response): MangasPage = response.parseAs<TruyenDexMangaList>().let {
        MangasPage(it.data.map(TruyenDexManga::toSManga), it.hasNextPage)
    }

    override fun mangaDetailsRequest(manga: SManga): Request {
        val url = "$API_URL/manga/${manga.url}".toHttpUrl().newBuilder().apply {
            addQueryParameter("includes[]", COVER_ART)
            addQueryParameter("includes[]", AUTHOR)
            addQueryParameter("includes[]", ARTIST)
        }.build()
        return mangaDexRequest(url.toString())
    }

    override fun mangaDetailsParse(response: Response): SManga = response.parseAs<TruyenDexMangaResponse>().data.toSMangaDetails()

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/truyen-tranh/${manga.url}"

    override fun chapterListRequest(manga: SManga): Request {
        val url = "$API_URL/manga/${manga.url}/aggregate".toHttpUrl().newBuilder()
            .addQueryParameter("translatedLanguage[]", CHAPTER_LANGUAGE)
            .build()
        return mangaDexRequest(url.toString())
    }

    override fun chapterListParse(response: Response): List<SChapter> = response.parseAs<TruyenDexAggregateResponse>()
        .volumes
        .values
        .flatMap { it.chapters.values }
        .map(TruyenDexAggregateChapter::toSChapter)
        .sortedByDescending { it.chapter_number }

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/chuong/${chapter.url}"

    override fun pageListRequest(chapter: SChapter): Request = mangaDexRequest(
        "$API_URL/at-home/server/${chapter.url}?forcePort443=true",
    )

    override fun pageListParse(response: Response): List<Page> = response.parseAs<TruyenDexAtHomeResponse>()
        .toPages()
        .takeIf { it.isNotEmpty() }
        ?: throw Exception("TruyenDex: MangaDex@Home khong tra ve anh cho chuong nay")

    override fun imageRequest(page: Page): Request = GET(
        page.imageUrl!!,
        headers.newBuilder()
            .set("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .set("Referer", "$baseUrl/")
            .build(),
    )

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    private fun mangaDexRequest(url: String): Request = GET(truyenDexCorsUrl(url), headers)

    private companion object {
        const val API_URL = "https://api.mangadex.org"
        const val CHAPTER_LANGUAGE = "vi"
        const val MANGA_LIMIT = 20
        const val COVER_ART = "cover_art"
        const val AUTHOR = "author"
        const val ARTIST = "artist"
        val CONTENT_RATINGS = listOf("safe", "suggestive")
    }
}
