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
    fun coverUsesTheTruyenDexImageProxy() {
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
            "https://services.f-ck.me/v1/image/" +
                "aHR0cHM6Ly9tYW5nYWRleC5vcmcvY292ZXJzL21hbmdhLWlkL2NvdmVyLmpwZy41MTIuanBn",
            TruyenDexManga::class.java.getDeclaredMethod("coverUrl").apply { isAccessible = true }.invoke(manga),
        )
    }

    @Test
    fun mangaDexApiRequestsUseTheTruyenDexCorsProxy() {
        assertEquals(
            "https://services.f-ck.me/v1/cors/" +
                "aHR0cHM6Ly9hcGkubWFuZ2FkZXgub3JnL21hbmdhP2xpbWl0PTIw",
            truyenDexCorsUrl("https://api.mangadex.org/manga?limit=20"),
        )
    }
}
