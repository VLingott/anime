package dev.anime.source.play

import dev.anime.model.DetailResult
import dev.anime.model.PlaySource
import dev.anime.source.SourceContext
import dev.anime.store.obj
import dev.anime.store.str
import dev.anime.util.AppLog
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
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
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AniKoto playback provider (anikototv.bz).
 *
 * Search, episode and server lists are JSON-wrapped HTML fragments. Server
 * embeds either point at MegaPlay (`/stream/getSources`, AES-encrypted master
 * playlist) or at a page with a direct playlist, which VoeDecoder covers.
 */
class AniKotoProvider : PlaybackProvider {
    override val id = "anikoto"
    override val name = "AniKoto"
    override val priority = 20

    private val base = System.getenv("ANIKOTO_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE

    private val showCache = ConcurrentHashMap<Long, Show>()
    private val episodeCache = ConcurrentHashMap<String, List<Episode>>()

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
        val episodes = episodes(show, ctx) ?: return emptyList()

        val wanted = pickEpisode(episodes, season, episode, absoluteEpisode) ?: return emptyList()
        if (wanted.ids.isBlank()) return emptyList()

        val servers = servers(wanted, ctx)
        if (servers.isEmpty()) return emptyList()

        for (type in listOf("sub", "dub")) {
            val targets = servers
                .filter { it.type == type }
                .sortedBy { serverRank(it.name) }
                .take(6)
            if (targets.isEmpty()) continue

            val sources = coroutineScope {
                targets.map { server ->
                    async(Dispatchers.IO) { resolveServer(server, type, ctx) }
                }.awaitAll().filterNotNull()
            }
            if (sources.isNotEmpty()) return sources.distinctBy { it.url }.take(3)
        }
        return emptyList()
    }

    private data class Show(val title: String, val titleJp: String?, val url: String)

    private data class Episode(
        val id: String,
        val number: Int,
        val ids: String,
        val title: String?,
    )

    private data class Server(val linkId: String, val name: String, val type: String)

    private suspend fun showFor(detail: DetailResult, ctx: SourceContext): Show? {
        showCache[detail.id]?.let { return it }
        val titles = (listOfNotNull(detail.title?.english, detail.title?.romaji, detail.title?.native) + detail.synonyms)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
            .take(5)
        val wantedSeason = titles.map { AniWorldParser.titleSeason(it) }.maxOrNull() ?: 1

        var best: Pair<Show, Int>? = null
        for (title in titles) {
            val results = search(title, ctx)
            for (show in results) {
                val score = titleScore(show, titles, wantedSeason)
                if (score > 0 && (best == null || best.second < score)) best = show to score
            }
            if (best != null && best.second >= 100) break
        }
        return best?.first?.also { showCache[detail.id] = it }
    }

    private suspend fun search(query: String, ctx: SourceContext): List<Show> {
        val text = fetch("$base/ajax/anime/search?keyword=" + URLEncoder.encode(query, Charsets.UTF_8), ctx, referer = "$base/")
            ?: return emptyList()
        val html = runCatching {
            Json.parseToJsonElement(text).obj()?.get("result")?.obj()?.get("html")?.str()
        }.onFailure { AppLog.w("anikoto", "Invalid search response for \"$query\"", it) }
            .getOrNull() ?: return emptyList()

        return runCatching {
            Jsoup.parseBodyFragment(html, base).select("a.item").mapNotNull { item ->
                val href = item.absUrl("href").ifBlank { item.attr("href") }
                val watchPath = href.substringAfter("/watch/", "").trim('/')
                if (watchPath.isEmpty()) return@mapNotNull null
                val titleElement = item.selectFirst(".name") ?: return@mapNotNull null
                Show(
                    title = titleElement.text().trim(),
                    titleJp = titleElement.attr("data-jp").trim().takeIf { it.isNotEmpty() },
                    url = "$base/watch/$watchPath",
                )
            }
        }.onFailure { AppLog.w("anikoto", "Search results unreadable for \"$query\"", it) }
            .getOrDefault(emptyList())
    }

    private fun titleScore(show: Show, wanted: List<String>, wantedSeason: Int): Int {
        val names = listOfNotNull(show.title, show.titleJp)
        var best = 0
        for (name in names) {
            val candidate = normalize(name)
            if (candidate.isEmpty()) continue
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
        }
        if (best == 0) return 0
        val showSeason = names.maxOf { AniWorldParser.titleSeason(it) }
        if (showSeason != wantedSeason) best -= 50
        return best
    }

    private suspend fun episodes(show: Show, ctx: SourceContext): List<Episode>? {
        episodeCache[show.url]?.let { return it }
        val page = fetch(show.url, ctx, referer = "$base/") ?: return null
        val animeId = Jsoup.parse(page).selectFirst("#watch-main")?.attr("data-id")?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null

        val text = fetch("$base/ajax/episode/list/$animeId", ctx, referer = show.url) ?: return null
        val html = runCatching {
            Json.parseToJsonElement(text).obj()?.get("result")?.str()
        }.onFailure { AppLog.w("anikoto", "Invalid episode list for ${show.url}", it) }
            .getOrNull() ?: return null

        val list = runCatching {
            Jsoup.parseBodyFragment(html, base).select("a[data-num]").mapNotNull { anchor ->
                val number = anchor.attr("data-num").toIntOrNull() ?: return@mapNotNull null
                Episode(
                    id = anchor.attr("data-id"),
                    number = number,
                    ids = anchor.attr("data-ids"),
                    title = anchor.selectFirst(".d-title")?.text()?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
        }.onFailure { AppLog.w("anikoto", "Episode list unreadable for ${show.url}", it) }
            .getOrDefault(emptyList())

        if (list.isEmpty()) return null
        episodeCache[show.url] = list
        return list
    }

    private fun pickEpisode(
        episodes: List<Episode>,
        season: Int,
        episode: Int,
        absoluteEpisode: Int?,
    ): Episode? {
        val preferred = if (season > 1) absoluteEpisode ?: episode else episode
        return episodes.firstOrNull { it.number == preferred }
            ?: episodes.firstOrNull { it.number == episode }
            ?: episodes.getOrNull(preferred - 1)
    }

    private suspend fun servers(episode: Episode, ctx: SourceContext): List<Server> {
        val text = fetch(
            "$base/ajax/server/list?servers=" + URLEncoder.encode(episode.ids, Charsets.UTF_8),
            ctx,
            referer = "$base/",
        ) ?: return emptyList()
        val html = runCatching {
            Json.parseToJsonElement(text).obj()?.get("result")?.str()
        }.onFailure { AppLog.w("anikoto", "Invalid server list response", it) }
            .getOrNull() ?: return emptyList()

        return runCatching {
            val doc = Jsoup.parseBodyFragment(html, base)
            doc.select("div.servers > div.type").flatMap { group ->
                val type = group.attr("data-type").ifBlank {
                    if (group.selectFirst("label")?.text()?.contains("DUB", true) == true) "dub" else "sub"
                }
                group.select("li[data-link-id]").mapNotNull { item ->
                    val linkId = item.attr("data-link-id").trim()
                    if (linkId.isEmpty()) return@mapNotNull null
                    Server(linkId = linkId, name = item.text().trim(), type = type)
                }
            }
        }.onFailure { AppLog.w("anikoto", "Server list unreadable", it) }
            .getOrDefault(emptyList())
    }

    private suspend fun resolveServer(server: Server, type: String, ctx: SourceContext): PlaySource? {
        val text = fetch(
            "$base/ajax/server?get=" + URLEncoder.encode(server.linkId, Charsets.UTF_8),
            ctx,
            referer = "$base/",
        ) ?: return null
        val embed = runCatching {
            Json.parseToJsonElement(text).obj()?.get("result")?.obj()?.get("url")?.str()
        }.onFailure { AppLog.w("anikoto", "Invalid server response for ${server.name}", it) }
            .getOrNull()?.takeIf { it.startsWith("http") } ?: return null

        val direct = resolveEmbed(embed, ctx) ?: return null
        return PlaySource(
            id = id,
            name = "$name ${server.name.ifBlank { "Server" }} ${if (type == "dub") "Dub" else "Sub"}",
            kind = "hls",
            url = "/api/hls/stream.m3u8?u=" + URLEncoder.encode(direct, Charsets.UTF_8),
            languages = if (type == "dub") listOf("English") else listOf("Japanese"),
        )
    }

    private suspend fun resolveEmbed(url: String, ctx: SourceContext): String? {
        if (url.contains(".m3u8", true)) return url
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (url.contains("/stream/", true) || host.contains("megaplay") || host.contains("vidtube")) {
            return megaPlay(url, ctx)
        }
        val html = fetch(url, ctx, referer = "$base/") ?: return null
        VoeDecoder.decodePage(html)?.let { return it }
        return VoeDecoder.findM3u8(html)
    }

    private suspend fun megaPlay(embedUrl: String, ctx: SourceContext): String? {
        val page = fetch(embedUrl, ctx, referer = "$base/") ?: return null
        val mediaId = Regex("""data-id=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(page)
            ?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: Regex("""File\s+(\d+)""", RegexOption.IGNORE_CASE).find(page)?.groupValues?.get(1)
            ?: return null

        val uri = runCatching { URI(embedUrl) }.getOrNull() ?: return null
        val sourceUrl = "${uri.scheme}://${uri.host}/stream/getSources?id=" +
            URLEncoder.encode(mediaId, Charsets.UTF_8) + "&st=other" +
            (Regex("""[?&]s=([^&]+)""").find(embedUrl)?.let { "&s=" + it.groupValues[1] }.orEmpty())

        val text = fetch(sourceUrl, ctx, referer = embedUrl) ?: return null
        val obj = runCatching { Json.parseToJsonElement(text).obj() }.getOrNull() ?: return null
        val decrypted = obj["enc"]?.str()?.let(::decryptMegaPlay)
        val direct = obj["sources"]?.str()?.takeIf { it.startsWith("http") }
        val playlist = decrypted ?: direct ?: return null
        return signToken(playlist)
    }

    private fun decryptMegaPlay(enc: String): String? = runCatching {
        val key = ByteArray(32).also { target ->
            MEGAPLAY_KEY.toByteArray(Charsets.UTF_8).copyInto(target, endIndex = 16)
        }
        val blob = Base64.getDecoder().decode(
            enc.trim().replace('-', '+').replace('_', '/') +
                "=".repeat((4 - enc.trim().replace('-', '+').replace('_', '/').length % 4) % 4),
        )
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(MEGAPLAY_IV.toByteArray(Charsets.UTF_8)),
        )
        val json = String(cipher.doFinal(blob), Charsets.UTF_8)
        Regex(""""file"\s*:\s*"([^"]+)"""").find(json)?.groupValues?.get(1)
            ?.replace("\\/", "/")
            ?.takeIf { it.startsWith("http") }
    }.onFailure { AppLog.w("anikoto", "MegaPlay payload decrypt failed", it) }
        .getOrNull()

    /** Newer MegaPlay CDNs require a short-lived HMAC token on the playlist. */
    private fun signToken(m3u8: String): String {
        if (m3u8.contains("token=", true)) return m3u8
        val match = Regex("""/([a-f0-9]{32})/([a-f0-9]{32})/""", RegexOption.IGNORE_CASE).find(m3u8)
            ?: return m3u8
        return runCatching {
            val pathKey = match.groupValues[1].lowercase() + "/" + match.groupValues[2].lowercase()
            val expiry = System.currentTimeMillis() / 1000 + 86_400
            val payload = "$expiry|$pathKey"
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(MEGAPLAY_TOKEN_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val encoder = Base64.getUrlEncoder().withoutPadding()
            val signature = encoder.encodeToString(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
            val payloadB64 = encoder.encodeToString(payload.toByteArray(Charsets.UTF_8))
            val token = "$payloadB64.$signature"
            m3u8 + (if (m3u8.contains('?')) "&" else "?") + "token=" + URLEncoder.encode(token, Charsets.UTF_8)
        }.getOrDefault(m3u8)
    }

    private suspend fun fetch(url: String, ctx: SourceContext, referer: String): String? = runCatching {
        ctx.http.get(url) {
            header(HttpHeaders.UserAgent, UA)
            header(HttpHeaders.Accept, "*/*")
            header(HttpHeaders.Referrer, referer)
            header("X-Requested-With", "XMLHttpRequest")
        }.bodyAsText()
    }.onFailure { AppLog.w("anikoto", "Request failed: ${url.substringAfter("/ajax/", url.take(80))}", it) }
        .getOrNull()

    private fun serverRank(name: String): Int {
        val value = name.lowercase().replace(" ", "")
        return when {
            value.contains("hd-1") -> 0
            value.contains("hd-2") -> 1
            value.contains("vidstream") -> 2
            value.contains("vidplay") -> 3
            else -> 4
        }
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private companion object {
        const val BASE = "https://anikototv.bz"
        const val UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        const val MEGAPLAY_KEY = "i?LMTAx0Q6,:}50U"
        const val MEGAPLAY_IV = "W0;27ToaUpl_P%'c"
        const val MEGAPLAY_TOKEN_SECRET = "MpCdnT0k3n!9f2K#xQ7vL5mR8wN1pY4s"
    }
}
