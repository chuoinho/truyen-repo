package eu.kanade.tachiyomi.extension.vi.truyendex

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TruyenDexAggregateResponseTest {

    @Test
    fun emptyVolumesArrayFromMangaDexProducesNoChapters() {
        val response = Json { ignoreUnknownKeys = true }
            .decodeFromString<TruyenDexAggregateResponse>("""{"result":"ok","volumes":[]}""")

        assertTrue(response.volumes.isEmpty())
    }

    @Test
    fun coverUsesTheNativeCoverCdn() {
        val manga = TruyenDexManga(
            id = "manga-id",
            relationships = listOf(
                TruyenDexRelationship(
                    type = "cover_art",
                    attributes = buildJsonObject { put("fileName", JsonPrimitive("cover.jpg")) },
                ),
            ),
        )

        assertEquals(
            "https://uploads.mangadex.org/covers/manga-id/cover.jpg.512.jpg",
            TruyenDexManga::class.java.getDeclaredMethod("coverUrl").apply { isAccessible = true }.invoke(manga),
        )
    }

    @Test
    fun readerPagesUseTheAtHomeServerWithoutAProxy() {
        val response = Json { ignoreUnknownKeys = true }.decodeFromString<TruyenDexAtHomeResponse>(
            """{"baseUrl":"https://images.mangadex.network","chapter":{"hash":"chapter-hash","data":["one.jpg","two.jpg"]}}""",
        )
        assertEquals(2, response.toPages().size)
        assertEquals(
            "https://images.mangadex.network/data/chapter-hash/two.jpg",
            response.toPages()[1].imageUrl,
        )
    }
}
