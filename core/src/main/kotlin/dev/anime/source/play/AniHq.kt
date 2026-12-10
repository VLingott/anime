package dev.anime.source.play

import dev.anime.model.DetailResult
import dev.anime.model.PlaySource
import dev.anime.source.SourceContext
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
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * AniHQ playback provider (anihq.cc).
 *
 * Search and episode pages are WordPress/Kiranime HTML. Each player link is
 * stored base64 as `name:url`; the VOE ones decode with VoeDecoder, the rest
 * are tried for a direct playlist.
 */
class AniHqProvider : PlaybackProvider {
    override val id = "anihq"
    override val name = "AniHQ"
    override val priority = 30

    private val base = System.getenv("ANIHQ_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE

    private val showCache = ConcurrentHashMap<Long, Show>()
    @Volatile private var searchNonce: String? = null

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

        var embeds = fetchEmbeds("$base/watch/${show.slug}-episode-$target/", ctx)
        if (embeds.isEmpty()) {
            embeds = embedsFromShowPage(show, target, ctx)
        }
        if (embeds.isEmpty()) return emptyList()

        val ordered = embeds.sortedWith(
            compareByDescending<Embed> { it.sub }
                .thenBy { if (it.url.contains("voe", true)) 0 else 1 },
        )
        val sources = coroutineScope {
            ordered.take(4).map { embed ->
                async(Dispatchers.IO) { resolveEmbed(embed, ctx) }
            }.awaitAll().filterNotNull()
        }
        return sources.distinctBy { it.url }.take(3)
    }

    private data class Show(val title: String, val slug: String, val latestUrl: String)

    private data class Embed(val name: String, val url: String, val sub: Boolean)

    private suspend fun showFor(detail: DetailResult, ctx: SourceContext): Show? {
        showCache[detail.id]?.let { return it }
        val titles = (listOfNotNull(detail.title?.english, detail.title?.romaji, detail.title?.native) + detail.synonyms)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
            .take(5)
        val wantedSeason = titles.map { AniWorldParser.titleSeason(it) }.maxOrNull() ?: 1

        var best: Pair<Show, Int>? = null
        for (query in titles.take(3)) {
            val results = search(query, ctx)
            for (show in results) {
                val score = score(show, titles, wantedSeason)
                if (score > 0 && (best == null || best.second < score)) best = show to score
            }
            if (best != null && best.second >= 90) break
        }
        return best?.first?.also { showCache[detail.id] = it }
    }

    private suspend fun search(query: String, ctx: SourceContext): List<Show> {
        val text = searchRequest(query, ctx, refresh = false) ?: return emptyList()
        val html = runCatching {
            Json.parseToJsonElement(text).obj()?.get("data")?.obj()?.get("html")?.str()
        }.onFailure { AppLog.w("anihq", "Invalid search response for \"$query\"", it) }
            .getOrNull() ?: return emptyList()

        return runCatching {
            Jsoup.parseBodyFragment(html, base).select("a[href*=/watch/][title]").mapNotNull { anchor ->
                val latestUrl = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                val path = runCatching { URI(latestUrl).path.orEmpty() }.getOrDefault("")
                val file = path.substringAfter("/watch/", "").trim('/')
                val slug = EPISODE_SUFFIX.find(file)?.groupValues?.get(1) ?: return@mapNotNull null
                Show(
                    title = anchor.attr("title").trim(),
                    slug = slug,
                    latestUrl = "$base/watch/$file/",
                )
            }.distinctBy { it.latestUrl }
        }.onFailure { AppLog.w("anihq", "Search results unreadable for \"$query\"", it) }
            .getOrDefault(emptyList())
    }

    private suspend fun searchRequest(query: String, ctx: SourceContext, refresh: Boolean): String? {
        val nonce = if (refresh) null else searchNonce
        val token = nonce ?: nonce(ctx) ?: return null
        val form = listOf(
            "action" to "advanced_search",
            "nonce" to token,
            "page" to "1",
            "s_keyword" to query,
        ).joinToString("&") { (key, value) ->
            URLEncoder.encode(key, Charsets.UTF_8) + "=" + URLEncoder.encode(value, Charsets.UTF_8)
        }
        val text = runCatching {
            ctx.http.post("$base/wp-admin/admin-ajax.php") {
                contentType(ContentType.Application.FormUrlEncoded)
                header(HttpHeaders.UserAgent, UA)
                header(HttpHeaders.Accept, "application/json, text/javascript, */*; q=0.01")
                header(HttpHeaders.Referrer, "$base/")
                header("X-Requested-With", "XMLHttpRequest")
                setBody(form)
            }.bodyAsText()
        }.onFailure { AppLog.w("anihq", "Search request failed for \"$query\"", it) }
            .getOrNull() ?: return null

        if (!refresh && !text.contains("\"success\":true")) {
            searchNonce = null
            return searchRequest(query, ctx, refresh = true)
        }
        return text
    }

    private suspend fun nonce(ctx: SourceContext): String? {
        searchNonce?.let { return it }
        val html = fetchPage("$base/", ctx) ?: return null
        val script = Jsoup.parse(html).selectFirst("script#kira-js-holder-js-before") ?: return null
        val source = script.data().ifBlank {
            script.attr("src").substringAfter("base64,", "").takeIf { it.isNotEmpty() }
                ?.let { raw -> runCatching { String(Base64.getDecoder().decode(raw), Charsets.UTF_8) }.getOrNull() }
                .orEmpty()
        }
        return Regex("""search_actions"\s*:\s*"(\w+)""").find(source)?.groupValues?.get(1)
            ?.also { searchNonce = it }
    }

    private fun score(show: Show, wanted: List<String>, wantedSeason: Int): Int {
        val candidate = normalize(show.title)
        if (candidate.isEmpty()) return 0
        var best = 0
        for (title in wanted) {
            val target = normalize(title)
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
        return best
    }

    private suspend fun embedsFromShowPage(show: Show, episode: Int, ctx: SourceContext): List<Embed> {
        val html = fetchPage(show.latestUrl, ctx) ?: return emptyList()
        val doc = Jsoup.parse(html, base)
        val href = doc.select("a[href*=/watch/][title]").mapNotNull { it.absUrl("href").ifBlank { it.attr("href") } }
            .firstOrNull { target ->
                EPISODE_NUMBER.find(target)?.groupValues?.get(1)?.toIntOrNull() == episode
            } ?: return emptyList()
        return embedsFromPage(fetchPage(href, ctx) ?: return emptyList())
    }

    private suspend fun fetchEmbeds(url: String, ctx: SourceContext): List<Embed> {
        val html = fetchPage(url, ctx) ?: return emptyList()
        return embedsFromPage(html)
    }

    private fun embedsFromPage(html: String): List<Embed> = runCatching {
        val doc = Jsoup.parse(html, base)
        doc.select("span[data-embed-id]").mapNotNull { span ->
            val raw = span.attr("data-embed-id").trim()
            val separator = raw.indexOf(':')
            if (separator < 0) return@mapNotNull null
            val name = decode(raw.substring(0, separator)) ?: return@mapNotNull null
            val url = decode(raw.substring(separator + 1))?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            Embed(
                name = name,
                url = url,
                sub = span.closest(".player-sub") != null || name.contains("sub", true),
            )
        }.distinctBy { it.url }
    }.onFailure { AppLog.w("anihq", "Player links unreadable", it) }
        .getOrDefault(emptyList())

    private suspend fun resolveEmbed(embed: Embed, ctx: SourceContext): PlaySource? {
        if (embed.url.contains(".m3u8", true)) return source(embed, embed.url)
        var current = embed.url
        var html = fetchPage(current, ctx) ?: return null
        var hops = 0
        while (hops < 4) {
            val next = JS_REDIRECT.find(html)?.groupValues?.get(1)
            if (next == null || next == current) break
            current = next
            html = fetchPage(current, ctx) ?: return null
            hops++
        }
        VoeDecoder.decodePage(html)?.let { return source(embed, it) }
        VoeDecoder.findM3u8(html)?.let { return source(embed, it) }
        return null
    }

    private fun source(embed: Embed, url: String): PlaySource = PlaySource(
        id = id,
        name = "$name ${embed.name.ifBlank { if (embed.sub) "Sub" else "Dub" }}",
        kind = "hls",
        url = "/api/hls/stream.m3u8?u=" + URLEncoder.encode(url, Charsets.UTF_8),
        languages = if (embed.sub) listOf("Japanese") else listOf("English"),
    )

    private suspend fun fetchPage(url: String, ctx: SourceContext): String? = runCatching {
        val response = ctx.http.get(url) {
            header(HttpHeaders.UserAgent, UA)
            header(HttpHeaders.Accept, "text/html,application/xhtml+xml")
            header(HttpHeaders.Referrer, "$base/")
        }
        if (response.status.value !in 200..299) return@runCatching null
        response.bodyAsText()
    }.onFailure { AppLog.w("anihq", "Page fetch failed: ${url.removePrefix(base)}", it) }
        .getOrNull()

    private fun decode(value: String): String? = runCatching {
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
    }.getOrNull()

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private companion object {
        const val BASE = "https://anihq.cc"
        const val UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        val EPISODE_SUFFIX = Regex("""^(.+?)-episode-\d+(?:-[a-z-]+)?$""", RegexOption.IGNORE_CASE)
        val EPISODE_NUMBER = Regex("""-episode-(\d+)(?:-[a-z-]+)?/?$""", RegexOption.IGNORE_CASE)
        val JS_REDIRECT = Regex("""window\.location\.href\s*=\s*['"]([^'"]+)['"]""")
    }
}
