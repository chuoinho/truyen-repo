package eu.kanade.tachiyomi.extension.vi.cuutruyen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class CuuTruyenMangaListResponse(
    val data: List<CuuTruyenManga>,
    @SerialName("_metadata")
    val metadata: CuuTruyenMetadata? = null,
)

@Serializable
class CuuTruyenMangaResponse(
    val data: CuuTruyenMangaDetail,
)

@Serializable
class CuuTruyenChapterListResponse(
    val data: List<CuuTruyenChapter>,
)

@Serializable
class CuuTruyenChapterResponse(
    val data: CuuTruyenChapterDetail,
)

@Serializable
class CuuTruyenMetadata(
    @SerialName("total_pages")
    val totalPages: Int,
    @SerialName("current_page")
    val currentPage: Int,
)

@Serializable
class CuuTruyenManga(
    val id: Int,
    val name: String,
    @SerialName("author_name")
    val authorName: String? = null,
    @SerialName("cover_url")
    val coverUrl: String? = null,
    @SerialName("cover_mobile_url")
    val coverMobileUrl: String? = null,
)

@Serializable
class CuuTruyenMangaDetail(
    val id: Int,
    val name: String,
    val author: CuuTruyenAuthor? = null,
    val description: String? = null,
    @SerialName("cover_url")
    val coverUrl: String? = null,
    @SerialName("cover_mobile_url")
    val coverMobileUrl: String? = null,
    val tags: List<CuuTruyenTag> = emptyList(),
)

@Serializable
class CuuTruyenAuthor(
    val name: String,
)

@Serializable
class CuuTruyenTag(
    val name: String,
)

@Serializable
class CuuTruyenChapter(
    val id: Int,
    val order: Double? = null,
    val number: String,
    val name: String? = null,
    @SerialName("created_at")
    val createdAt: String? = null,
)

@Serializable
class CuuTruyenChapterDetail(
    val pages: List<CuuTruyenPage> = emptyList(),
)

@Serializable
class CuuTruyenPage(
    val order: Int,
    @SerialName("image_url")
    val imageUrl: String,
    @SerialName("drm_data")
    val drmData: String? = null,
)
