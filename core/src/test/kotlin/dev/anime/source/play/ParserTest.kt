package dev.anime.source.play

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun fixture(name: String): String =
    checkNotNull(AniWorldParserTest::class.java.getResourceAsStream("/$name")) { "missing $name" }
        .readBytes()
        .decodeToString()

class AniWorldParserTest {
    @Test
    fun parsesHosterButtonsInPageOrder() {
        val hosters = AniWorldParser.parseHosters(fixture("aniworld-episode.html"))

        assertEquals(3, hosters.size)
        assertEquals("VOE", hosters[0].provider)
        assertEquals(1, hosters[0].languageId)
        assertEquals("/r?t=de-voe", hosters[0].playUrl)
        assertEquals("Vidmoly", hosters[1].provider)
        assertEquals("Englisch · Untertitel", hosters[2].languageLabel)
        assertEquals(2, hosters[2].languageId)
    }

    @Test
    fun parsesGermanAndEnglishEpisodeTitles() {
        val titles = AniWorldParser.episodeTitles(fixture("aniworld-episode.html"))

        assertEquals("Das Ende der Reise", titles.german)
        assertEquals("The Journey's End", titles.english)
    }

    @Test
    fun parsesSeasonsAndEpisodeNumbers() {
        val html = fixture("aniworld-series.html")

        assertEquals(listOf(1, 2), AniWorldParser.seasonNumbers(html))
        assertEquals(listOf(1, 2, 28), AniWorldParser.episodeNumbers(html, 1))
        assertEquals(listOf(1, 12), AniWorldParser.episodeNumbers(html, 2))
        assertEquals(emptyList(), AniWorldParser.episodeNumbers(html, 3))
    }

    @Test
    fun readsSeasonFromTitle() {
        assertEquals(3, AniWorldParser.titleSeason("Gintama Season 3"))
        assertEquals(2, AniWorldParser.titleSeason("Jujutsu Kaisen 2nd Season"))
        assertEquals(2, AniWorldParser.titleSeason("Attack on Titan Part 2"))
        assertEquals(1, AniWorldParser.titleSeason("Frieren: Beyond Journey's End"))
    }

    @Test
    fun dropsEpisodeSuffix() {
        assertEquals("Pilot", AniWorldParser.cleanEpisodeTitle("Pilot [Episode 12]"))
        assertNull(AniWorldParser.cleanEpisodeTitle("   "))
    }
}

class VoeDecoderTest {
    @Test
    fun decodesCapturedApplicationJsonPayload() {
        val url = VoeDecoder.decodePage(fixture("voe.html"))

        checkNotNull(url)
        assertTrue(url.startsWith("https://"), url)
        assertTrue(url.contains("/master.m3u8"), url)
    }

    @Test
    fun ignoresMalformedPayload() {
        assertNull(VoeDecoder.decodePage("""<script type="application/json">["not a payload"]</script>"""))
        assertNull(VoeDecoder.decode("not a payload"))
    }

    @Test
    fun findsDirectPlaylistLink() {
        val html = """<script>var src = "https://cdn.example.test/hls/master.m3u8?token=abc";</script>"""

        assertEquals(
            "https://cdn.example.test/hls/master.m3u8?token=abc",
            VoeDecoder.findM3u8(html),
        )
        assertNull(VoeDecoder.findM3u8("no playlist here"))
    }
}
