package eu.kanade.tachiyomi.extension.all.mangadex

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@Serializable
class MdMangaListResponse(
    val data: List<MdMangaData> = emptyList(),
    val limit: Int = 0,
    val offset: Int = 0,
    val total: Int = 0,
) {
    val hasNextPage: Boolean get() = offset + limit < total
}

@Serializable
class MdMangaResponse(
    val data: MdMangaData,
)

@Serializable
class MdMangaData(
    val id: String,
    val attributes: MdMangaAttributes = MdMangaAttributes(),
    val relationships: List<MdRelationship> = emptyList(),
) {
    fun toSManga(lang: String = ""): SManga = SManga.create().apply {
        url = id
        title = attributes.title.localized(lang).ifBlank { id }
        thumbnail_url = coverUrl()
        genre = attributes.tags
            .mapNotNull { it.attributes.name.localized(lang).takeIf(String::isNotBlank) }
            .distinct()
            .joinToString()
        status = attributes.status.toMangaStatus()
    }

    fun toSMangaDetails(lang: String = ""): SManga = toSManga(lang).apply {
        val authorNames = relationships.namesForType(MD_AUTHOR)
        val artistNames = relationships.namesForType(MD_ARTIST)
        author = authorNames.joinToString()
        artist = artistNames.joinToString()

        description = buildString {
            val desc = attributes.description.localized(lang)
            if (desc.isNotBlank()) append(desc)

            val altTitles = attributes.altTitles
                .mapNotNull { it.localized(lang).takeIf(String::isNotBlank) }
                .distinct()
            if (altTitles.isNotEmpty()) {
                if (isNotBlank()) append("\n\n")
                append("Ten khac: ", altTitles.joinToString())
            }

            attributes.year?.let {
                if (isNotBlank()) append("\n")
                append("Nam: ", it)
            }
        }.trim()
    }

    private fun coverUrl(): String? {
        val fileName = relationships
            .firstOrNull { it.type == MD_COVER_ART }
            ?.attributes
            ?.get("fileName")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null

        return "$MD_CDN_URL/covers/$id/$fileName.512.jpg"
    }
}

@Serializable
class MdMangaAttributes(
    val title: Map<String, String> = emptyMap(),
    val altTitles: List<Map<String, String>> = emptyList(),
    val description: Map<String, String> = emptyMap(),
    val status: String = "",
    val year: Int? = null,
    val tags: List<MdTag> = emptyList(),
)

@Serializable
class MdTag(
    val attributes: MdTagAttributes = MdTagAttributes(),
)

@Serializable
class MdTagAttributes(
    val name: Map<String, String> = emptyMap(),
)

@Serializable
class MdRelationship(
    val id: String,
    val type: String,
    val attributes: JsonObject? = null,
)

@Serializable
class MdChapterListResponse(
    val data: List<MdChapterData> = emptyList(),
    val limit: Int = 0,
    val offset: Int = 0,
    val total: Int = 0,
) {
    val hasNextPage: Boolean get() = offset + limit < total
}

@Serializable
class MdChapterData(
    val id: String,
    val attributes: MdChapterAttributes = MdChapterAttributes(),
    val relationships: List<MdRelationship> = emptyList(),
) {
    fun toSChapter(): SChapter = SChapter.create().apply {
        url = id
        name = buildString {
            val volume = attributes.volume?.takeIf { it.isNotBlank() }
            val chapter = attributes.chapter?.takeIf { it.isNotBlank() }
            if (volume != null) append("Vol. ", volume, " ")
            if (chapter != null) append("Ch. ", chapter) else append("Oneshot")
            attributes.title?.takeIf { it.isNotBlank() }?.let { append(": ", it) }
        }
        chapter_number = attributes.chapter?.toFloatOrNull() ?: -1f
        date_upload = mdDateFormat.tryParse(attributes.publishAt)
            .takeIf { it > 0L }
            ?: mdDateFormat.tryParse(attributes.createdAt)
        scanlator = relationships.namesForType(MD_SCANLATION_GROUP).joinToString()
    }
}

@Serializable
class MdChapterAttributes(
    val title: String? = null,
    val volume: String? = null,
    val chapter: String? = null,
    val publishAt: String? = null,
    val createdAt: String? = null,
)

@Serializable
class MdAtHomeResponse(
    val baseUrl: String,
    val chapter: MdAtHomeChapter = MdAtHomeChapter(),
) {
    fun toPages(dataSaver: Boolean): List<Page> {
        val files = if (dataSaver && chapter.dataSaver.isNotEmpty()) chapter.dataSaver else chapter.data
        val mode = if (dataSaver && chapter.dataSaver.isNotEmpty()) "data-saver" else "data"
        val imageBaseUrl = baseUrl.normalizedAtHomeBaseUrl()
        return files.mapIndexed { index, file ->
            Page(index, imageUrl = "${imageBaseUrl.trimEnd('/')}/$mode/${chapter.hash}/$file")
        }
    }
}

private fun String.normalizedAtHomeBaseUrl(): String {
    val schemeEnd = indexOf("://").takeIf { it >= 0 }?.plus(3) ?: return this
    val hostEnd = indexOf('/', startIndex = schemeEnd).takeIf { it >= 0 } ?: length
    val host = substring(schemeEnd, hostEnd)
    val devSuffix = "dev.mangadex.network"

    if (!host.endsWith(devSuffix)) return this

    val normalizedHost = host.removeSuffix(devSuffix) + "prd.mangadex.network"
    return replaceRange(schemeEnd, hostEnd, normalizedHost)
}

@Serializable
class MdAtHomeChapter(
    val hash: String = "",
    val data: List<String> = emptyList(),
    val dataSaver: List<String> = emptyList(),
)

internal fun Map<String, String>.localized(lang: String): String {
    if (isEmpty()) return ""
    val preferred = lang.takeIf(String::isNotBlank)?.let { this[it] }
    return preferred
        ?: this["en"]
        ?: this["vi"]
        ?: this["ja-ro"]
        ?: values.firstOrNull().orEmpty()
}

private fun List<MdRelationship>.namesForType(type: String): List<String> = filter { it.type == type }
    .mapNotNull {
        it.attributes
            ?.get("name")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.takeIf(String::isNotBlank)
    }
    .distinct()

private fun String.toMangaStatus(): Int = when (this) {
    "ongoing" -> SManga.ONGOING
    "completed" -> SManga.COMPLETED
    "hiatus" -> SManga.ON_HIATUS
    "cancelled" -> SManga.CANCELLED
    else -> SManga.UNKNOWN
}

internal const val MD_API_URL = "https://api.mangadex.dev"
internal const val MD_BASE_URL = "https://mangadex.org"
internal const val MD_CDN_URL = "https://uploads.mangadex.dev"
internal const val MD_COVER_ART = "cover_art"
internal const val MD_AUTHOR = "author"
internal const val MD_ARTIST = "artist"
internal const val MD_SCANLATION_GROUP = "scanlation_group"

private val mdDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).apply {
    timeZone = TimeZone.getTimeZone("UTC")
}
