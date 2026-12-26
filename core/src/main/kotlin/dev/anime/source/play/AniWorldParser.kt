package dev.anime.source.play

import org.jsoup.Jsoup

internal object AniWorldParser {
    data class EpisodeTitles(val german: String?, val english: String?)
    data class Hoster(
        val provider: String,
        val languageId: Int,
        val languageLabel: String,
        val playUrl: String,
    )

    private val seasonPattern = Regex("""staffel-(\d+)""")
    private val episodePattern = Regex("""staffel-(\d+)/episode-(\d+)""")

    fun parseHosters(html: String): List<Hoster> = Jsoup.parse(html)
        .select("button[data-play-url]")
        .mapNotNull { element ->
            val playUrl = element.attr("data-play-url").trim()
            if (playUrl.isEmpty()) return@mapNotNull null
            Hoster(
                provider = element.attr("data-provider-name").trim(),
                languageId = element.attr("data-language-id").toIntOrNull() ?: 0,
                languageLabel = element.attr("data-language-label").trim(),
                playUrl = playUrl,
            )
        }
        .distinctBy { it.playUrl }

    fun episodeTitles(html: String): EpisodeTitles {
        val doc = Jsoup.parse(html)
        val numberedTitle = doc.select("h2").firstNotNullOfOrNull {
            Regex("""^S\d+E\d+:\s*(.+)$""").matchEntire(it.text())?.groupValues?.get(1)
        }
        return EpisodeTitles(
            german = doc.selectFirst(".episode-title__main")?.text()
                ?.let(::cleanEpisodeTitle) ?: numberedTitle?.substringBeforeLast(" (")?.trim()?.takeIf { it.isNotEmpty() },
            english = doc.selectFirst(".episode-title__alt")?.text()
                ?.let(::cleanEpisodeTitle),
        )
    }

    fun seasonNumbers(html: String): List<Int> = seasonPattern.findAll(html)
        .mapNotNull { it.groupValues[1].toIntOrNull() }
        .distinct()
        .sorted()
        .toList()

    fun episodeNumbers(html: String, season: Int): List<Int> = episodePattern.findAll(html)
        .filter { it.groupValues[1].toIntOrNull() == season }
        .mapNotNull { it.groupValues[2].toIntOrNull() }
        .distinct()
        .sorted()
        .toList()

    fun titleSeason(title: String): Int {
        Regex("(?i)(\\d+)(st|nd|rd|th)\\s+season").find(title)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("(?i)season\\s+(\\d+)").find(title)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("(?i)part\\s+(\\d+)").find(title)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return 1
    }

    fun cleanEpisodeTitle(value: String): String? = value
        .replace(Regex("""\s*\[Episode\s+\d+]\s*$"""), "")
        .trim()
        .takeIf { it.isNotEmpty() }
}
