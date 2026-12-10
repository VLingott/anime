package dev.anime.source.play

import dev.anime.model.DetailResult
import dev.anime.model.PlaySource
import dev.anime.source.SourceContext
import dev.anime.store.arr
import dev.anime.store.obj
import dev.anime.store.str
import dev.anime.util.AppLog
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * AnimeToast German provider. Search and detail pages are WordPress HTML.
 * Episodes and embed URLs come from a `get_episode_data` admin-ajax action;
 * the resulting player URL is resolved with VoeDecoder.
 */
class AnimeToastProvider : PlaybackProvider {
    override val id = "animetoast"
    override val name = "AnimeToast"
    override val priority = 40

    private val base = System.getenv("ANIMETOAST_BASE")?.trim()?.trimEnd('/')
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
        val page = fetch(show.url, ctx) ?: return emptyList()
        val doc = Jsoup.parse(page, show.url)
        val title = doc.selectFirst(".simple-iframe-player")?.attr("data-title")?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val nonce = Regex("""iframe_loader\s*=\s*\{[^}]*"nonce"\s*:\s*"([^"]+)"""")
            .find(page)?.groupValues?.get(1) ?: return emptyList()
        val ajaxUrl = Regex("""iframe_loader\s*=\s*\{[^}]*"ajax_url"\s*:\s*"([^"]+)"""")
            .find(page)?.groupValues?.get(1)?.replace("\\/", "/") ?: "$base/wp-admin/admin-ajax.php"

        val target = if (season > 1) absoluteEpisode ?: episode else episode
        val sources = coroutineScope {
            (1..4).map { server ->
                async(Dispatchers.IO) {
                    val url = episodeUrl(ajaxUrl, title, server, target, nonce, ctx, show.url)
                        ?: return@async null
                    val direct = resolveEmbed(url, ctx, show.url) ?: return@async null
                    PlaySource(
                        id = id,
                        name = "$name ${if (show.dub) "German Dub" else "German Sub"} $server",
                        kind = "hls",
                        url = "/api/hls/stream.m3u8?u=" + URLEncoder.encode(direct, Charsets.UTF_8),
                        languages = if (show.dub) listOf("German") else listOf("Japanese"),
                    )
                }
            }.awaitAll().filterNotNull()
        }
        return sources.distinctBy { it.url }.take(3)
    }

    private data class Show(val title: String, val url: String, val dub: Boolean)

    private suspend fun showFor(detail: DetailResult, ctx: SourceContext): Show? {
        showCache[detail.id]?.let { return it }
        val titles = (listOfNotNull(detail.title?.english, detail.title?.romaji, detail.title?.native) + detail.synonyms)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
            .take(4)
        val wantedSeason = titles.map { AniWorldParser.titleSeason(it) }.maxOrNull() ?: 1

        var best: Pair<Show, Int>? = null
        for (query in titles) {
            for (show in search(query, ctx)) {
                val score = score(show, titles, wantedSeason)
                if (score > 0 && (best == null || best.second < score)) best = show to score
            }
            if (best != null && best.second >= 100) break
        }
        return best?.first?.also { showCache[detail.id] = it }
    }

    private suspend fun search(query: String, ctx: SourceContext): List<Show> {
        val html = fetch("$base/?s=" + URLEncoder.encode(query, Charsets.UTF_8), ctx) ?: return emptyList()
        return runCatching {
            Jsoup.parse(html, base).select("div.video-item").mapNotNull { item ->
                val anchor = item.selectFirst(".item-thumbnail a") ?: return@mapNotNull null
                val title = anchor.attr("title").trim().ifEmpty { anchor.text().trim() }
                val url = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                if (title.isEmpty() || url.isEmpty()) return@mapNotNull null
                Show(
                    title = title,
                    url = url,
                    dub = title.contains("ger dub", true) || title.contains("german dub", true),
                )
            }.distinctBy { it.url }
        }.onFailure { AppLog.w("animetoast", "Search results unreadable for \"$query\"", it) }
            .getOrDefault(emptyList())
    }

    private fun score(show: Show, wanted: List<String>, wantedSeason: Int): Int {
        val candidate = normalize(clean(show.title))
        if (candidate.isEmpty()) return 0
        var best = 0
        for (title in wanted) {
            val target = normalize(clean(title))
            if (target.isEmpty()) continue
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
        if (best == 0) return 0
        val showSeason = AniWorldParser.titleSeason(show.title)
        if (showSeason != wantedSeason) best -= 50
        return best + if (show.dub) 10 else 5
    }

    private suspend fun episodeUrl(
        ajaxUrl: String,
        title: String,
        server: Int,
        episode: Int,
        nonce: String,
        ctx: SourceContext,
        referer: String,
    ): String? {
        val form = buildString {
            append("action=get_episode_data&title=").append(encode(title))
            append("&server=").append(server)
            append("&episode=").append(episode)
            append("&nonce=").append(encode(nonce))
        }
        val text = runCatching {
            ctx.http.post(ajaxUrl) {
                contentType(ContentType.Application.FormUrlEncoded)
                header(HttpHeaders.UserAgent, UA)
                header(HttpHeaders.Accept, "application/json, text/javascript, */*; q=0.01")
                header(HttpHeaders.Referrer, referer)
                header("X-Requested-With", "XMLHttpRequest")
                setBody(form)
            }.bodyAsText()
        }.onFailure { AppLog.w("animetoast", "Episode request failed for $title/$episode", it) }
            .getOrNull() ?: return null

        return runCatching {
            val root = Json.parseToJsonElement(text).obj() ?: return@runCatching null
            if ((root["success"]?.str() ?: "false") != "true") return@runCatching null
            root["data"]?.obj()?.get("url")?.str()?.takeIf { it.startsWith("http") }
        }.getOrNull()
    }

    private suspend fun resolveEmbed(url: String, ctx: SourceContext, referer: String): String? {
        if (url.contains(".m3u8", true)) return url
        var current = url
        var html = fetch(current, ctx, referer) ?: return null
        var hops = 0
        while (hops < 4) {
            val next = JS_REDIRECT.find(html)?.groupValues?.get(1)
            if (next == null || next == current) break
            current = next
            html = fetch(current, ctx, referer) ?: return null
            hops++
        }
        VoeDecoder.decodePage(html)?.let { return it }
        return VoeDecoder.findM3u8(html)
    }

    private suspend fun fetch(url: String, ctx: SourceContext, referer: String = "$base/"): String? = runCatching {
        val response = ctx.http.get(url) {
            header(HttpHeaders.UserAgent, UA)
            header(HttpHeaders.Accept, "text/html,application/xhtml+xml,application/json")
            header(HttpHeaders.Referrer, referer)
        }
        if (response.status.value !in 200..299) return@runCatching null
        response.bodyAsText()
    }.onFailure { AppLog.w("animetoast", "Page fetch failed: $url", it) }
        .getOrNull()

    private fun clean(value: String): String = value
        .replace(Regex("""\s*[-–]?\s*(?:Ger(?:man)?|German)\s+(?:Dub|Sub)\s*$""", RegexOption.IGNORE_CASE), "")
        .trim()

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
    private fun normalize(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private companion object {
        const val BASE = "https://www.animetoast.cc"
        const val UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        val JS_REDIRECT = Regex("""window\.location\.href\s*=\s*['"]([^'"]+)['"]""")
    }
}
