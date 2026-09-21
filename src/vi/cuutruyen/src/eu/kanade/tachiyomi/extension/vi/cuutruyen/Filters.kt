package eu.kanade.tachiyomi.extension.vi.cuutruyen

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

internal class TagCheckBox(name: String, val value: String) : Filter.CheckBox(name)

internal open class TagGroup(name: String, tags: List<Pair<String, String>>) : Filter.Group<TagCheckBox>(name, tags.map { (label, value) -> TagCheckBox(label, value) })

internal class StatusFilter :
    TagGroup(
        "Trạng thái",
        listOf(
            "Đang tiến hành" to "đang tiến hành",
            "Đã hoàn thành" to "đã hoàn thành",
            "Tạm ngưng" to "tạm ngưng",
        ),
    )

internal class FormatFilter :
    TagGroup(
        "Định dạng",
        listOf(
            "Manga" to "manga",
            "Manhwa" to "manhwa",
            "Manhua" to "manhua",
            "Webtoon" to "webtoon",
            "Oneshot" to "oneshot",
            "Có màu" to "có màu",
        ),
    )

internal class GenreFilter :
    TagGroup(
        "Thể loại",
        listOf(
            "Action" to "action",
            "Hành động" to "hành động",
            "Adventure" to "adventure",
            "Phiêu lưu" to "phiêu lưu",
            "Comedy" to "comedy",
            "Hài hước" to "hài hước",
            "Romance" to "romance",
            "Lãng mạn" to "lãng mạn",
            "Drama" to "drama",
            "Fantasy" to "fantasy",
            "Đời thường" to "đời thường",
            "Học đường" to "học đường",
            "Shounen" to "shounen",
            "Seinen" to "seinen",
            "Supernatural" to "supernatural",
            "Siêu nhiên" to "siêu nhiên",
            "Tâm lý" to "tâm lý",
            "Bí ẩn" to "bí ẩn",
            "Kinh dị" to "kinh dị",
            "Isekai" to "isekai",
            "Ecchi" to "ecchi",
            "Yuri" to "yuri",
        ),
    )

internal fun getFilters(): FilterList = FilterList(
    StatusFilter(),
    FormatFilter(),
    GenreFilter(),
)

internal fun FilterList.toTagExpression(): String = filterIsInstance<TagGroup>()
    .map { group ->
        group.state
            .filter { it.state }
            .joinToString(" OR ") { tag -> "\"${tag.value.escapeTag()}\"" }
    }
    .filter { it.isNotBlank() }
    .joinToString(" AND ") { groupExpression -> "($groupExpression)" }

private fun String.escapeTag(): String = replace("\\", "\\\\").replace("\"", "\\\"")
