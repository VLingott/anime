package dev.anime.source.play

import dev.anime.source.SourceContext
import dev.anime.store.obj
import dev.anime.store.str
import dev.anime.util.AppLog
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MegaPlay is the embed family behind AniKoto and AnimeSuge. The player page
 * carries a media id; `/stream/getSources` returns an AES-CBC encrypted master
 * playlist. Newer CDNs also require an HMAC token derived from the playlist's
 * two path hashes.
 */
internal object MegaPlay {
    private const val KEY = "i?LMTAx0Q6,:}50U"
    private const val IV = "W0;27ToaUpl_P%'c"
    private const val TOKEN_SECRET = "MpCdnT0k3n!9f2K#xQ7vL5mR8wN1pY4s"
    private const val UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    suspend fun resolve(embedUrl: String, ctx: SourceContext, referer: String): String? {
        val page = fetch(embedUrl, ctx, referer) ?: return null
        val mediaId = Regex("""data-id=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(page)
            ?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: Regex("""File\s+(\d+)""", RegexOption.IGNORE_CASE).find(page)?.groupValues?.get(1)
            ?: return null

        val uri = runCatching { URI(embedUrl) }.getOrNull() ?: return null
        val sourceUrl = "${uri.scheme}://${uri.host}/stream/getSources?id=" +
            URLEncoder.encode(mediaId, Charsets.UTF_8) + "&st=other" +
            (Regex("""[?&]s=([^&]+)""").find(embedUrl)?.let { "&s=" + it.groupValues[1] }.orEmpty())

        val text = fetch(sourceUrl, ctx, embedUrl) ?: return null
        val obj = runCatching { Json.parseToJsonElement(text).obj() }.getOrNull() ?: return null
        val decrypted = obj["enc"]?.str()?.let(::decrypt)
        val direct = obj["sources"]?.str()?.takeIf { it.startsWith("http") }
        val playlist = decrypted ?: direct ?: return null
        return signToken(playlist)
    }

    private fun decrypt(enc: String): String? = runCatching {
        val key = ByteArray(32).also { target ->
            KEY.toByteArray(Charsets.UTF_8).copyInto(target, endIndex = 16)
        }
        val blob = Base64.getDecoder().decode(
            enc.trim().replace('-', '+').replace('_', '/') +
                "=".repeat((4 - enc.trim().replace('-', '+').replace('_', '/').length % 4) % 4),
        )
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(IV.toByteArray(Charsets.UTF_8)),
        )
        val json = String(cipher.doFinal(blob), Charsets.UTF_8)
        Regex(""""file"\s*:\s*"([^"]+)"""").find(json)?.groupValues?.get(1)
            ?.replace("\\/", "/")
            ?.takeIf { it.startsWith("http") }
    }.onFailure { AppLog.w("megaplay", "Payload decrypt failed", it) }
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
            mac.init(SecretKeySpec(TOKEN_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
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
    }.onFailure { AppLog.w("megaplay", "Request failed: ${url.take(90)}", it) }
        .getOrNull()
}
