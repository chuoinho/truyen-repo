package eu.kanade.tachiyomi.extension.vi.truyendex

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8

private const val TRUYENDEX_PROXY_BASE_URL = "https://services.f-ck.me/v1"

@Serializable
class TruyenDexMangaList(
    val data: List<TruyenDexManga> = emptyList(),
    val limit: Int = 0,
    val offset: Int = 0,
    val total: Int = 0,
) {
    val hasNextPage: Boolean get() = offset + limit < total
}

@Serializable
class TruyenDexMangaResponse(
    val data: TruyenDexManga,
)

@Serializable
class TruyenDexManga(
    val id: String,
    val attributes: TruyenDexMangaAttributes = TruyenDexMangaAttributes(),
    val relationships: List<TruyenDexRelationship> = emptyList(),
) {
    fun toSManga(): SManga = SManga.create().apply {
        url = id
        title = attributes.title.localized().ifBlank { id }
        thumbnail_url = coverUrl()
        genre = attributes.tags
            .mapNotNull { it.attributes.name.localized().takeIf(String::isNotBlank) }
            .distinct()
            .joinToString()
        status = attributes.status.toMangaStatus()
    }

    fun toSMangaDetails(): SManga = toSManga().apply {
        author = relationships.namesFor("author").joinToString()
        artist = relationships.namesFor("artist").joinToString()
        description = buildString {
            attributes.description.localized().takeIf(String::isNotBlank)?.let(::append)
            attributes.altTitles
                .mapNotNull { it.localized().takeIf(String::isNotBlank) }
                .distinct()
                .takeIf { it.isNotEmpty() }
                ?.let {
                    if (isNotBlank()) append("\n\n")
                    append("Ten khac: ", it.joinToString())
                }
            attributes.year?.let {
                if (isNotBlank()) append("\n")
                append("Nam: ", it)
            }
        }
    }

    private fun coverUrl(): String? {
        val filename = relationships.firstOrNull { it.type == "cover_art" }
            ?.attributes
            ?.get("fileName")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: return null
        val coverUrl = "https://mangadex.org/covers/$id/$filename.512.jpg"
        return "$TRUYENDEX_PROXY_BASE_URL/image/${coverUrl.encodeUtf8().base64Url()}"
    }
}

@Serializable
class TruyenDexMangaAttributes(
    val title: Map<String, String> = emptyMap(),
    val altTitles: List<Map<String, String>> = emptyList(),
    val description: Map<String, String> = emptyMap(),
    val status: String = "",
    val year: Int? = null,
    val tags: List<TruyenDexTag> = emptyList(),
)

@Serializable
class TruyenDexTag(
    val attributes: TruyenDexTagAttributes = TruyenDexTagAttributes(),
)

@Serializable
class TruyenDexTagAttributes(
    val name: Map<String, String> = emptyMap(),
)

@Serializable
class TruyenDexRelationship(
    val type: String,
    val attributes: JsonObject? = null,
)

@Serializable
class TruyenDexAggregateResponse(
    @Serializable(EmptyArrayAsVolumesMapSerializer::class)
    val volumes: Map<String, TruyenDexAggregateVolume> = emptyMap(),
)

private object EmptyArrayAsVolumesMapSerializer :
    JsonTransformingSerializer<Map<String, TruyenDexAggregateVolume>>(
        MapSerializer(String.serializer(), TruyenDexAggregateVolume.serializer()),
    ) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when {
        element is JsonArray && element.isEmpty() -> JsonObject(emptyMap())
        else -> element
    }
}

@Serializable
class TruyenDexAggregateVolume(
    val chapters: Map<String, TruyenDexAggregateChapter> = emptyMap(),
)

@Serializable
class TruyenDexAggregateChapter(
    val id: String = "",
    val chapter: String? = null,
    val volume: String? = null,
) {
    fun toSChapter(): SChapter = SChapter.create().apply {
        url = id
        name = buildString {
            volume?.takeIf(String::isNotBlank)?.let { append("Tap ", it, " ") }
            chapter?.takeIf(String::isNotBlank)?.let { append("Chuong ", it) }
            if (isBlank()) append("Oneshot")
        }
        chapter_number = chapter?.toFloatOrNull() ?: -1f
    }
}

@Serializable
class TruyenDexAtHomeResponse(
    val baseUrl: String = "",
    val chapter: TruyenDexAtHomeChapter = TruyenDexAtHomeChapter(),
) {
    fun toPages(): List<Page> = chapter.data.mapIndexed { index, file ->
        Page(index, imageUrl = truyenDexImageUrl("${baseUrl.trimEnd('/')}/data/${chapter.hash}/$file"))
    }
}

@Serializable
class TruyenDexAtHomeChapter(
    val hash: String = "",
    val data: List<String> = emptyList(),
)

private fun Map<String, String>.localized(): String = this["vi"]
    ?: this["en"]
    ?: this["ja-ro"]
    ?: values.firstOrNull().orEmpty()

private fun List<TruyenDexRelationship>.namesFor(type: String): List<String> = filter { it.type == type }
    .mapNotNull { it.attributes?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) }
    .distinct()

private fun String.toMangaStatus(): Int = when (this) {
    "ongoing" -> SManga.ONGOING
    "completed" -> SManga.COMPLETED
    "hiatus" -> SManga.ON_HIATUS
    "cancelled" -> SManga.CANCELLED
    else -> SManga.UNKNOWN
}

internal fun truyenDexCorsUrl(url: String): String = "$TRUYENDEX_PROXY_BASE_URL/cors/${url.encodeUtf8().base64Url()}"

internal fun truyenDexImageUrl(url: String): String = "$TRUYENDEX_PROXY_BASE_URL/image/${url.encodeUtf8().base64Url()}"
