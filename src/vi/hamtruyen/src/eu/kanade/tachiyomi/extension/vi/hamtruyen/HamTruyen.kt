package eu.kanade.tachiyomi.extension.vi.hamtruyen

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.asJsoup
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response

class HamTruyen : HttpSource() {
    override val name = "HamTruyen"
    override val lang = "vi"
    override val baseUrl = "https://hamtruyen.top"
    override val supportsLatest = true
    override val client = network.cloudflareClient.newBuilder().rateLimit(3).build()
    override fun headersBuilder() = super.headersBuilder().add("Referer", "$baseUrl/")

    private fun listingRequest(page: Int, sort: String, query: String = ""): Request {
        val url = "$baseUrl/vi".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("sort", sort)
            .apply { if (query.isNotBlank()) addQueryParameter("q", query) }
            .build()
        return GET(url, headers)
    }
    override fun popularMangaRequest(page: Int) = listingRequest(page, "views")
    override fun latestUpdatesRequest(page: Int) = listingRequest(page, "updated")
    override fun searchMangaRequest(page: Int, query: String, filters: FilterList) = listingRequest(page, "updated", query)
    override fun popularMangaParse(response: Response): MangasPage {
        val doc = response.asJsoup()
        val mangas = doc.select("a[href^=/vi/comic/]:has(img[src*=/api/proxy-image])")
            .filter { it.attr("href").trimEnd('/').count { c -> c == '/' } == 3 }
            .map { link ->
                SManga.create().apply {
                    setUrlWithoutDomain(link.absUrl("href"))
                    title = link.selectFirst("img")!!.attr("alt")
                    thumbnail_url = link.selectFirst("img")!!.absUrl("src")
                }
            }.distinctBy { it.url }
        val currentPage = response.request.url.queryParameter("page")?.toIntOrNull() ?: 1
        val hasNext = doc.select("a[href]").any {
            it.absUrl("href").toHttpUrl().queryParameter("page")?.toIntOrNull() == currentPage + 1
        }
        return MangasPage(mangas, hasNext)
    }
    override fun latestUpdatesParse(response: Response) = popularMangaParse(response)
    override fun searchMangaParse(response: Response) = popularMangaParse(response)

    override fun mangaDetailsParse(response: Response): SManga {
        val doc = response.asJsoup()
        return SManga.create().apply {
            title = doc.selectFirst("h1")?.text().orEmpty()
            thumbnail_url = doc.selectFirst("img[src*=/api/proxy-image]")?.absUrl("src")
            description = doc.selectFirst("meta[name=description]")?.attr("content")
            genre = doc.select("a[href*='genre=']").map { it.text() }.distinct().joinToString()
        }
    }
    override fun chapterListParse(response: Response): List<SChapter> = response.asJsoup()
        .select("a[href^=/vi/comic/][href*=/chapter-]")
        .distinctBy { it.attr("href") }
        .map { link ->
            SChapter.create().apply {
                setUrlWithoutDomain(link.absUrl("href"))
                chapter_number = link.attr("href").substringAfterLast("chapter-").toFloatOrNull() ?: -1f
                name = "Chương ${link.attr("href").substringAfterLast("chapter-")}: ${link.text()}"
            }
        }.sortedByDescending { it.chapter_number }
    override fun pageListParse(response: Response): List<Page> = response.asJsoup()
        .select("img[src*=/api/proxy-image]")
        .mapIndexed { index, img -> Page(index, imageUrl = img.absUrl("src")) }
        .ifEmpty { throw Exception("HamTruyen không trả về ảnh cho chương này") }
    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()
}
