package eu.kanade.tachiyomi.extension.vi.minotruyen

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory

class MinoTruyenFactory : SourceFactory {
    override fun createSources(): List<Source> = listOf(
        MinoTruyen("MinoTruyen Manga", "manga", 1911829101129863006),
        MinoTruyen("MinoTruyen Comics", "comics", 3751671803647824606),
        MinoTruyen("MinoTruyen Hentai", "hentai", 5865133728324986123),
    )
}
