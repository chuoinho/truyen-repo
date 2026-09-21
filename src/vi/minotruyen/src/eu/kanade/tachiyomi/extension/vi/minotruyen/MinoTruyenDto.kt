package eu.kanade.tachiyomi.extension.vi.minotruyen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class BooksResponse(
    val books: List<Book>,
    val countBook: Int? = null,
)

@Serializable
class ApiBooksResponse(
    val data: ApiBooksData,
    val meta: ApiMeta? = null,
)

@Serializable
class ApiBookDetailResponse(
    val data: ApiBookDetailData,
)

@Serializable
class ApiBookDetailData(
    val book: ApiBook,
)

@Serializable
class ApiBooksData(
    val books: List<ApiBook> = emptyList(),
)

@Serializable
class ApiMeta(
    val page: Int? = null,
    val take: Int? = null,
    val itemCount: Int? = null,
    val pageCount: Int? = null,
)

@Serializable
class ApiBook(
    val bookId: Int,
    val status: String? = null,
    val category: String? = null,
    val description: String? = null,
    val info: ApiBookInfo? = null,
    val cover: ApiCover? = null,
    val tags: List<ApiTag> = emptyList(),
)

@Serializable
class ApiBookInfo(
    val title: String,
)

@Serializable
class ApiCover(
    val imageUrl: String,
)

@Serializable
class ApiTag(
    val name: String,
)

@Serializable
class ApiChaptersResponse(
    val data: ApiChaptersData,
)

@Serializable
class ApiChaptersData(
    val chapters: List<ApiChapter> = emptyList(),
)

@Serializable
class ApiChapter(
    val chapterId: Int,
    val chapterNumber: String,
    val title: String? = null,
    val createdAt: String? = null,
)

@Serializable
class ApiChapterResponse(
    val data: ApiChapterData,
)

@Serializable
class ApiChapterData(
    val chapter: ApiChapterDetail? = null,
)

@Serializable
class ApiChapterDetail(
    val images: List<ApiChapterImage> = emptyList(),
)

@Serializable
class ApiChapterImage(
    val order: Int,
    val servers: List<ApiImageServer> = emptyList(),
)

@Serializable
class ApiImageServer(
    val imageUrl: String,
    val drmData: String? = null,
)

@Serializable
class SideHomeResponse(
    val topBooksView: List<TopBook>,
)

@Serializable
class BookDetailResponse(
    val book: BookDetail,
)

@Serializable
class ChaptersResponse(
    val chapters: List<Chapter>,
)

@Serializable
class Book(
    val bookId: Int,
    val title: String,
    val slug: String,
    val category: String? = null,
    val status: Int? = null,
    val covers: List<Cover> = emptyList(),
    val chapters: List<ChapterPreview> = emptyList(),
)

@Serializable
class TopBook(
    val bookId: Int,
    val title: String,
    val slug: String,
    val category: String? = null,
    val status: Int? = null,
    val covers: List<Cover> = emptyList(),
)

@Serializable
class BookDetail(
    val bookId: Int,
    val title: String,
    val slug: String,
    val status: Int? = null,
    val category: String? = null,
    val description: String? = null,
    val author: String? = null,
    val covers: List<Cover> = emptyList(),
    val tags: List<TagWrapper> = emptyList(),
    val chapterFirst: ChapterSummary? = null,
    val chapterLatest: ChapterSummary? = null,
)

@Serializable
class Chapter(
    val bookId: Int,
    val num: String,
    val chapterNumber: Double,
    val title: String? = null,
    val createdAt: String? = null,
)

@Serializable
class ChapterPreview(
    val num: String,
    val chapterNumber: Double,
    val createdAt: String? = null,
)

@Serializable
class ChapterSummary(
    val num: String,
    val chapterNumber: Double,
)

@Serializable
class Cover(
    val url: String,
)

@Serializable
class TagWrapper(
    val tag: Tag,
)

@Serializable
class Tag(
    val tagId: String,
    val name: String,
)

@Serializable
class ChapterServer(
    val cloud: String,
    val content: List<ChapterPage>,
)

@Serializable
class ChapterPage(
    val imageUrl: String,
    @SerialName("drm_data")
    val drmData: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)
