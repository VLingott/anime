package dev.anime.source.play

import dev.anime.source.SourceContext
import dev.anime.util.AppLog
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * AniKoto-theme sites. Search and watch pages are HTML; episode/server lists
 * and MegaPlay sources use the same ajax endpoints as [AniKotoProvider].
 * Sites differ only by base URL and whether the show path is `/anime/` or
 * `/watch/`.
 */
open class AnimeSugeProvider : AniKotoProvider() {
    override val id = "animesuge"
    override val name = "AnimeSuge"
    override val priority = 25

    override val base = System.getenv("ANIMESUGE_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE

    protected open val section = "anime"

    override suspend fun search(query: String, ctx: SourceContext): List<Show> {
        val html = fetch(
            "$base/filter?keyword=" + URLEncoder.encode(query, Charsets.UTF_8),
            ctx,
            referer = "$base/",
        ) ?: return emptyList()

        return runCatching {
            Jsoup.parse(html, base).select("div.item").mapNotNull { item ->
                val anchor = item.selectFirst(".name a")
                    ?: item.selectFirst("a.name")
                    ?: item.selectFirst(".name")?.selectFirst("a")
                    ?: item.selectFirst("a.poster[href*=\"/$section/\"]")
                    ?: return@mapNotNull null
                val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                val slug = href.substringAfter("/$section/", "").substringBefore("/ep-").trim('/')
                if (slug.isEmpty()) return@mapNotNull null
                val title = anchor.text().trim()
                    .ifBlank { anchor.attr("data-jp").trim() }
                    .ifBlank { item.selectFirst("img")?.attr("alt")?.trim().orEmpty() }
                if (title.isEmpty()) return@mapNotNull null
                Show(
                    title = title,
                    titleJp = anchor.attr("data-jp").trim().takeIf { it.isNotEmpty() },
                    url = "$base/$section/$slug",
                )
            }.distinctBy { it.url }
        }.onFailure { AppLog.w("animesuge", "Search results unreadable for \"$query\"", it) }
            .getOrDefault(emptyList())
    }

    override suspend fun animeId(show: Show, ctx: SourceContext): String? {
        val page = fetch(show.url, ctx, referer = "$base/") ?: return null
        return Jsoup.parse(page).selectFirst("[data-id]")?.attr("data-id")?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val BASE = "https://animesuge.cz"
    }
}
