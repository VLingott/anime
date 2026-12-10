package dev.anime.source.play

import dev.anime.source.SourceContext
import dev.anime.util.AppLog
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * AnimeSuge is another AniKoto-theme site: filter pages and watch pages are
 * HTML, while episode/server lists and MegaPlay sources use the same ajax
 * endpoints as [AniKotoProvider].
 */
class AnimeSugeProvider : AniKotoProvider() {
    override val id = "animesuge"
    override val name = "AnimeSuge"
    override val priority = 25

    override val base = System.getenv("ANIMESUGE_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE

    override suspend fun search(query: String, ctx: SourceContext): List<Show> {
        val html = fetch(
            "$base/filter?keyword=" + URLEncoder.encode(query, Charsets.UTF_8),
            ctx,
            referer = "$base/",
        ) ?: return emptyList()

        return runCatching {
            Jsoup.parse(html, base).select("div.item").mapNotNull { item ->
                val anchor = item.selectFirst(".name a")
                    ?: item.selectFirst("a.poster[href*=/anime/]")
                    ?: return@mapNotNull null
                val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                val slug = href.substringAfter("/anime/", "").substringBefore("/ep-").trim('/')
                if (slug.isEmpty()) return@mapNotNull null
                Show(
                    title = anchor.text().trim(),
                    titleJp = anchor.attr("data-jp").trim().takeIf { it.isNotEmpty() },
                    url = "$base/anime/$slug",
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

    override fun parseServers(html: String): List<Server> = runCatching {
        val doc = Jsoup.parseBodyFragment(html, base)
        doc.select("div.server-type[data-type]").flatMap { group ->
            val type = group.attr("data-type").ifBlank { "sub" }
            group.select("div.server[data-link-id]").mapNotNull { server ->
                val linkId = server.attr("data-link-id").trim()
                if (linkId.isEmpty() || linkId.contains("://")) return@mapNotNull null
                Server(linkId = linkId, name = server.text().trim(), type = type)
            }
        }
    }.onFailure { AppLog.w("animesuge", "Server list unreadable", it) }
        .getOrDefault(emptyList())

    private companion object {
        const val BASE = "https://animesuge.cz"
    }
}
