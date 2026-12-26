package dev.anime.source.play

import dev.anime.model.DetailResult
import dev.anime.model.PlaySource
import dev.anime.model.SubtitleTrack
import dev.anime.source.SourceContext
import dev.anime.store.arr
import dev.anime.store.obj
import dev.anime.store.str
import dev.anime.util.AppLog
import dev.anime.util.stripMovieMarkers
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * AniZone (anizone.to) is a Livewire site. Search and episode lists are
 * inlined as `items: JSON.parse('…')`; the player config is in
 * `vidstackPlayer(JSON.parse('…'))`. Episode slugs are numeric for normal
 * episodes, so a missing page can be constructed directly.
 */
class AniZoneProvider : PlaybackProvider {
    override val id = "anizone"
    override val name = "AniZone"
    override val priority = 50

    private val base = System.getenv("ANIZONE_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE

    private val showCache = ConcurrentHashMap<Long, Show>()

    override suspend fun resolve(
        detail: DetailResult,
        season: Int,
        episode: Int,
        ctx: SourceContext,
        absoluteEpisode: Int?,
        episodeTitle: String?,
    ): List<PlaySource> {
        if (episode < 1) return emptyList()
        val show = showFor(detail, ctx) ?: return emptyList()
        val target = if (season > 1) absoluteEpisode ?: episode else episode
        val episodeSlug = episodeSlug(show, target, ctx) ?: target.toString()
        val pageUrl = "$base/anime/${show.slug}/$episodeSlug"
        val page = fetch(pageUrl, ctx) ?: return emptyList()
        val config = inlineJson(page, "vidstackPlayer(JSON.parse('") ?: return emptyList()
        val player = runCatching { Json.parseToJsonElement(config).obj() }.getOrNull() ?: return emptyList()
        val src = player["src"]?.str()?.takeIf { it.startsWith("http") } ?: return emptyList()
        val subtitles = player["subtitles"].arr().orEmpty().mapNotNull { entry ->
            val track = entry.obj() ?: return@mapNotNull null
            val file = track["file"]?.str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val trackUrl = runCatching { URI(pageUrl).resolve(file) }.getOrNull()
                ?.takeIf { it.scheme in setOf("http", "https") && it.host != null } ?: return@mapNotNull null
            SubtitleTrack(
                url = trackUrl.toString(),
                label = track["title"]?.str(),
                language = track["language"]?.str(),
                default = track["default"]?.str() == "true",
            )
        }

        return listOf(
            PlaySource(
                id = id,
                name = "$name ${show.title}",
                kind = "hls",
                url = "/api/hls/stream.m3u8?u=" + URLEncoder.encode(src, Charsets.UTF_8),
                languages = listOf("Japanese"),
                subtitles = subtitles,
            ),
        )
    }

    private data class Show(val slug: String, val title: String, val names: List<String>, val type: String?)

    private suspend fun showFor(detail: DetailResult, ctx: SourceContext): Show? {
        showCache[detail.id]?.let { return it }
        val titles = (listOfNotNull(detail.title?.english, detail.title?.romaji, detail.title?.native) + detail.synonyms)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
            .take(4)
        val wantedSeason = titles.map { AniWorldParser.titleSeason(it) }.maxOrNull() ?: 1
        val movie = detail.format.equals("MOVIE", ignoreCase = true)
        val movieYear = detail.seasonYear ?: detail.startDate?.take(4)?.toIntOrNull()
        val matchingTitles = if (movie) titles.map(::movieTitle) else titles

        var best: Pair<Show, Int>? = null
        for (query in titles) {
            for (show in search(query, ctx)) {
                if (detail.format != null && show.type != null && movie != show.type.equals("Movie", true)) continue
                val listedYear = MOVIE_YEAR.find(show.title)?.groupValues?.get(1)?.toIntOrNull()
                if (movie && movieYear != null && listedYear != null && movieYear != listedYear) continue
                val score = score(show, matchingTitles, wantedSeason, movie)
                if (score > 0 && (best == null || best.second < score)) best = show to score
            }
            if (best != null && best.second >= 100) break
        }
        return best?.first?.also { showCache[detail.id] = it }
    }

    private suspend fun search(query: String, ctx: SourceContext): List<Show> {
        val html = fetch("$base/anime?search=" + URLEncoder.encode(query, Charsets.UTF_8), ctx) ?: return emptyList()
        val json = inlineJson(html, "items: JSON.parse('") ?: return emptyList()
        return runCatching {
            Json.parseToJsonElement(json).arr().orEmpty().mapNotNull { element ->
                val item = element.obj() ?: return@mapNotNull null
                if (item["is_unsafe"]?.str() == "true") return@mapNotNull null
                val slug = item["slug"]?.str()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = item["main_title"]?.str()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val names = (listOf(title) + item["title_list"].obj().orEmpty().values.mapNotNull { it.str() }).distinct()
                Show(slug, title, names, item["type"]?.str())
            }
        }.onFailure { AppLog.w("anizone", "Search results unreadable for \"$query\"", it) }
            .getOrDefault(emptyList())
    }

    private suspend fun episodeSlug(show: Show, episode: Int, ctx: SourceContext): String? {
        val page = fetch("$base/anime/${show.slug}", ctx) ?: return null
        val json = inlineJson(page, "items: JSON.parse('") ?: return null
        val slugs = runCatching {
            Json.parseToJsonElement(json).arr().orEmpty().mapNotNull { it.obj()?.get("slug")?.str() }
        }.getOrDefault(emptyList())
        return slugs.firstOrNull { it == episode.toString() }
            ?: slugs.firstOrNull { it.removeSuffix(".0").toDoubleOrNull() == episode.toDouble() }
            ?: slugs.getOrNull(episode - 1)
    }

    private fun score(show: Show, wanted: List<String>, wantedSeason: Int, movie: Boolean): Int {
        var best = 0
        for (name in show.names) {
            val candidate = normalize(if (movie) movieTitle(name) else name)
            for (title in wanted) {
                val target = normalize(title)
                if (candidate.isEmpty() || target.isEmpty()) continue
                val score = when {
                    candidate == target -> 100
                    candidate.startsWith(target) -> 60
                    target.startsWith(candidate) -> 55
                    candidate.contains(target) -> 40
                    target.contains(candidate) -> 30
                    else -> 0
                }
                if (score > best) best = score
            }
        }
        if (best == 0) return 0
        if (AniWorldParser.titleSeason(show.title) != wantedSeason) best -= 50
        return best
    }

    /** `items: JSON.parse('…')` and `vidstackPlayer(JSON.parse('…'))`. */
    private fun inlineJson(html: String, marker: String): String? {
        val start = html.indexOf(marker)
        if (start < 0) return null
        val text = html.substring(start + marker.length)
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\\' && index + 1 < text.length) {
                val next = text[index + 1]
                if (next == 'u' && index + 5 < text.length) {
                    val code = text.substring(index + 2, index + 6).toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        index += 6
                        continue
                    }
                }
                out.append(next)
                index += 2
                continue
            }
            if (ch == '\'') break
            out.append(ch)
            index++
        }
        return out.toString().takeIf { it.startsWith("[") || it.startsWith("{") }
    }

    private suspend fun fetch(url: String, ctx: SourceContext): String? = runCatching {
        ctx.http.get(url) {
            header(HttpHeaders.UserAgent, UA)
            header(HttpHeaders.Accept, "text/html,application/json")
            header(HttpHeaders.Referrer, "$base/")
        }.bodyAsText()
    }.onFailure { AppLog.w("anizone", "Page fetch failed: ${url.removePrefix(base).take(80)}", it) }
        .getOrNull()

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun movieTitle(title: String): String =
        stripMovieMarkers(title.replace(MOVIE_YEAR, ""))

    private companion object {
        const val BASE = "https://anizone.to"
        val MOVIE_YEAR = Regex("""\s*\((\d{4})\)\s*$""")
        const val UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }
}
