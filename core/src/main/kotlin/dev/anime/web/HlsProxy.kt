package dev.anime.web

import dev.anime.source.SourceContext
import dev.anime.util.AppLog
import dev.anime.source.play.AllAnimeProvider
import dev.anime.source.play.FlixCloud
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

private val HEX = "0123456789abcdef".toCharArray()
private val SHA1 = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-1") }
private val URI_ATTR = Regex("""URI="([^"]*)"""")
private val ENC_DEC_URL = Regex("""[?&]url=([^&]+)""")

private const val PREFETCH_SEGMENTS = 2
private const val PLAYABLE_TIMEOUT_MS = 5_000L
private const val PLAYLIST_TIMEOUT_MS = 20_000L
private const val SEGMENT_TIMEOUT_MS = 25_000L
private const val FIXED_PLAYLIST_TTL_MS = 60_000L
private const val LIVE_PLAYLIST_TTL_MS = 1_500L

class HlsProxy(
    private val ctx: SourceContext,
    dir: String = "data/hls-cache",
    private val capBytes: Long = 512L * 1024 * 1024,
    private val maxSegmentBytes: Long = 40L * 1024 * 1024,
    private val urlFor: (String) -> String = { "/api/hls?u=" + URLEncoder.encode(it, Charsets.UTF_8) },
) {
    sealed interface Result {
        data class Playlist(val text: String) : Result
        data class FileData(val file: File, val contentType: String) : Result
    }

    private data class PlaylistEntry(val text: String, val at: Long, val ttlMs: Long)

    private val root = File(dir).apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val successors = ConcurrentHashMap<String, String>()
    private val gate = Semaphore(8)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<File?>>()
    private val targets = ConcurrentHashMap<String, String>()
    /** Subtitle rendition playlists, which may lack an .m3u8 suffix. */
    private val forcedPlaylists: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val playlistCache = object : LinkedHashMap<String, PlaylistEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PlaylistEntry>?) = size > 64
    }
    private val playlistInFlight = ConcurrentHashMap<String, CompletableDeferred<Result?>>()

    @Volatile private var total = 0L
    @Volatile private var entries = 0
    @Volatile private var scanned = false

    /** Deferred from construction so app startup does not stat or delete the whole segment cache. */
    private fun ensureScanned() {
        if (scanned) return
        synchronized(this) {
            if (scanned) return
            val files = root.listFiles() ?: emptyArray()
            files.filter { !it.name.endsWith(".bin") }.forEach { it.delete() }
            val cached = files.filter { it.name.endsWith(".bin") }
            entries = cached.size
            total = cached.sumOf { it.length() }
            scanned = true
        }
    }

    private suspend fun decryptedUrl(dataLink: String): String? {
        val (streamUrl, streamCtx) = FlixCloud.extract(dataLink, ctx) ?: return null
        FlixCloud.register(streamUrl, streamCtx.wPayload, streamCtx.mask)
        return FlixCloud.DEC + "/parse-flixcloud?url=" +
            URLEncoder.encode(streamUrl, Charsets.UTF_8) +
            "&w_payload=" + URLEncoder.encode(streamCtx.wPayload, Charsets.UTF_8)
    }

    suspend fun openLink(dataLink: String): Result? = decryptedUrl(dataLink)?.let { handle(it) }

    private fun resolveTarget(rawUrl: String): String? {
        val requested = rawUrl.trim()
        return if (requested.startsWith("http://") || requested.startsWith("https://")) {
            requested
        } else {
            targets[requested]
        }
    }

    suspend fun openLinkFile(dataLink: String): Result? = decryptedUrl(dataLink)?.let { handleFile(it) }

    /** Upstream URL behind a play source URL (`...?u=` or `...?link=`). */
    suspend fun upstream(sourceUrl: String): String? {
        val params = sourceUrl.substringAfter('?', "").split('&').associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8)
        }
        return params["u"]?.let { resolveTarget(it) } ?: params["link"]?.let { decryptedUrl(it) }
    }

    /** False when the playlist or the first segment is refused; slow or unverifiable sources count as playable. */
    suspend fun playable(sourceUrl: String): Boolean {
        if (!sourceUrl.contains("?u=")) return true
        return withTimeoutOrNull(PLAYABLE_TIMEOUT_MS) {
            try {
                var url = upstream(sourceUrl) ?: return@withTimeoutOrNull false
                repeat(2) {
                    if (!isPlaylistPath(url)) return@repeat
                    val text = playlist(url)?.text ?: return@withTimeoutOrNull false
                    val entry = singleVariant(text, null).lineSequence().map { it.trim() }
                        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@withTimeoutOrNull false
                    url = upstream(entry) ?: return@withTimeoutOrNull false
                }
                request(url, PLAYABLE_TIMEOUT_MS) { it.status.value in 200..299 }
            } catch (error: IOException) {
                AppLog.w("hls", "Source check failed", error)
                false
            }
        } ?: true
    }

    private suspend fun <T> request(url: String, timeoutMs: Long, block: suspend (HttpResponse) -> T): T =
        ctx.http.prepareGet(url) {
            timeout { requestTimeoutMillis = timeoutMs + 2_000 }
            header(HttpHeaders.UserAgent, UA)
            header(HttpHeaders.Accept, "*/*")
            val (origin, referer) = headersFor(url)
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.Referrer, referer)
        }.execute(block)

    /** Unrewritten upstream text plus the URL its relative references resolve against. */
    suspend fun upstreamText(url: String): Pair<String, String>? {
        val text = withTimeoutOrNull(PLAYLIST_TIMEOUT_MS) {
            request(url, PLAYLIST_TIMEOUT_MS) { if (it.status.value in 200..299) it.bodyAsText() else null }
        } ?: return null
        return text to effectiveBase(url)
    }

    /** Decoded segment or key, shared with playback through the segment cache. */
    suspend fun fetch(url: String): File? {
        ensureScanned()
        return cachedFile(url)
    }

    suspend fun handleFile(rawUrl: String): Result? {
        ensureScanned()
        val url = resolveTarget(rawUrl) ?: return null
        if (isPlaylistPath(url) || url in forcedPlaylists) {
            return handle(url)
        }
        prefetchAfter(url)
        val file = cachedFile(url) ?: return null
        val contentType = if (isKeyPath(url)) "application/octet-stream" else "video/mp2t"
        return Result.FileData(file, contentType)
    }

    /** Players request segments one by one; fetching the following ones early hides host latency. */
    private fun prefetchAfter(url: String) {
        var next = successors[url]
        repeat(PREFETCH_SEGMENTS) {
            val target = next ?: return
            if (File(root, sha1(target) + ".bin").length() == 0L) scope.launch { cachedFile(target) }
            next = successors[target]
        }
    }

    suspend fun handle(rawUrl: String): Result? {
        ensureScanned()
        val url = resolveTarget(rawUrl) ?: return null

        if (isPlaylistPath(url) || url in forcedPlaylists) return playlist(url)

        val file = cachedFile(url) ?: return null
        val contentType = if (isKeyPath(url)) "application/octet-stream" else "video/mp2t"
        return Result.FileData(file, contentType)
    }

    private suspend fun playlist(url: String): Result.Playlist? {
        val now = System.currentTimeMillis()
        synchronized(playlistCache) { playlistCache[url] }?.let { entry ->
            if (now - entry.at < entry.ttlMs) return Result.Playlist(entry.text)
        }

        val mine = CompletableDeferred<Result?>()
        playlistInFlight.putIfAbsent(url, mine)?.let { return it.await() as? Result.Playlist }

        var result: Result.Playlist? = null
        try {
            result = fetchPlaylist(url)
            if (result != null) {
                val ttl = if (result.text.contains("#EXT-X-STREAM-INF") || result.text.contains("#EXT-X-ENDLIST")) {
                    FIXED_PLAYLIST_TTL_MS
                } else {
                    LIVE_PLAYLIST_TTL_MS
                }
                synchronized(playlistCache) {
                    playlistCache[url] = PlaylistEntry(result.text, System.currentTimeMillis(), ttl)
                }
            }
            return result
        } finally {
            playlistInFlight.remove(url)
            mine.complete(result)
        }
    }

    private suspend fun fetchPlaylist(url: String): Result.Playlist? {
        val (text, base) = upstreamText(url) ?: return null
        if (!text.trimStart().startsWith("#EXTM3U")) return null
        return Result.Playlist(rewritePlaylist(text, base))
    }

    /** Origin/referer per upstream host; some CDNs time out or stub out others. */
    internal fun headersFor(url: String): Pair<String, String> = when {
        isAllAnimeHost(url) -> AllAnimeProvider.Cfg.REFERER to AllAnimeProvider.Cfg.REFERER + "/"
        isOkRuHost(url) -> "https://ok.ru" to "https://ok.ru/"
        isHanimeHost(url) -> "https://hanime.tv" to "https://hanime.tv/"
        isMegaPlayHost(url) -> "https://megaplay.buzz" to "https://megaplay.buzz/"
        else -> FlixCloud.BASE to FlixCloud.BASE + "/"
    }

    private fun isMegaPlayHost(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "megaplay.buzz" || host.endsWith(".megaplay.buzz") ||
            host == "megaplay-1.buzz" || host.endsWith(".megaplay-1.buzz") ||
            host == "vidtube.site" || host.endsWith(".vidtube.site") ||
            host == "nexabloom.top" || host.endsWith(".nexabloom.top") ||
            host == "shiora.top" || host.endsWith(".shiora.top") ||
            host == "imgnex.top" || host.endsWith(".imgnex.top") ||
            host == "mysubsplay.com" || host.endsWith(".mysubsplay.com") ||
            host == "veloxcdn.team" || host.endsWith(".veloxcdn.team") ||
            host == "nekotube.cc" || host.endsWith(".nekotube.cc") ||
            host == "emeralddrift.world" || host.endsWith(".emeralddrift.world")
    }

    private fun isOkRuHost(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "ok.ru" || host.endsWith(".ok.ru") ||
            host == "okcdn.ru" || host.endsWith(".okcdn.ru")
    }

    private fun isAllAnimeHost(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "allanime.day" || host.endsWith(".allanime.day") ||
            host == "mkissa.net" || host.endsWith(".mkissa.net") ||
            host == "mkissa.to" || host.endsWith(".mkissa.to")
    }

    private fun isHanimeHost(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "hanime.tv" || host.endsWith(".hanime.tv") ||
            host == "htv-tsukuyomi.com" || host.endsWith(".htv-tsukuyomi.com") ||
            host == "htv-services.com" || host.endsWith(".htv-services.com") ||
            host.endsWith("freeanimehentai.net")
    }

    private fun isPlaylistPath(url: String): Boolean {
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault(url)
        return path.endsWith(".m3u8") || path.endsWith("master.txt") || url.contains("parse-flixcloud") ||
            (path.startsWith("/hls/") && isHanimeHost(url))
    }

    private fun isKeyPath(url: String): Boolean {
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault(url)
        return path.substringAfterLast('/').startsWith("key")
    }

    private fun effectiveBase(url: String): String {
        if (!url.contains("enc-dec.app")) return url
        val decoded = runCatching { URLDecoder.decode(url, Charsets.UTF_8) }.getOrNull() ?: return url
        val m = ENC_DEC_URL.find(decoded) ?: return url
        return runCatching { URLDecoder.decode(m.groupValues[1], Charsets.UTF_8) }.getOrDefault(url)
    }

    private fun rewritePlaylist(text: String, base: String): String {
        val master = text.contains("#EXT-X-STREAM-INF")
        var previous: String? = null
        return text.lineSequence().joinToString("\n") { line ->
            val t = line.trim()
            when {
                t.startsWith("#EXT-X-KEY") || t.startsWith("#EXT-X-MEDIA") || t.startsWith("#EXT-X-MAP") -> {
                    val subtitleRendition = t.startsWith("#EXT-X-MEDIA") &&
                        t.contains("TYPE=SUBTITLES", ignoreCase = true)
                    URI_ATTR.replace(line) { m ->
                        val abs = resolve(base, m.groupValues[1])
                        if (subtitleRendition) forcedPlaylists.add(abs)
                        "URI=\"" + proxyPath(abs) + "\""
                    }
                }
                t.isEmpty() || t.startsWith("#") -> line
                else -> {
                    val absolute = resolve(base, t)
                    if (!master) {
                        previous?.takeIf { it != absolute }?.let { successors[it] = absolute }
                        previous = absolute
                    }
                    proxyPath(absolute)
                }
            }
        }
    }

    private fun resolve(base: String, ref: String): String =
        runCatching { URI(base).resolve(ref.trim()).toString() }.getOrDefault(ref.trim())

    private fun proxyPath(abs: String): String {
        val id = sha1(abs)
        targets[id] = abs
        val target = urlFor(id)
        if (!target.startsWith("http://") && !target.startsWith("https://") && !target.startsWith("/")) return target
        val suffix = when {
            isPlaylistPath(abs) -> "stream.m3u8"
            isKeyPath(abs) -> "key.ts"
            else -> "segment.ts"
        }
        val query = target.indexOf('?')
        return if (query < 0) "$target/$suffix" else target.substring(0, query) + "/" + suffix + target.substring(query)
    }

    private suspend fun cachedFile(url: String): File? {
        val file = File(root, sha1(url) + ".bin")
        if (file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }

        val mine = CompletableDeferred<File?>()
        val running = inFlight.putIfAbsent(file.name, mine)
        if (running != null) return running.await()

        val result = try {
            fetchToFile(url, file)
        } catch (error: Exception) {
            val host = runCatching { URI(url).host }.getOrNull() ?: "upstream"
            AppLog.w("hls", "Segment fetch failed from $host", error)
            null
        } finally {
            inFlight.remove(file.name)
        }
        mine.complete(result)
        return result
    }

    private suspend fun fetchToFile(url: String, file: File): File? {
        val temp = File(file.parentFile, file.name + ".part")
        val decoded = File(file.parentFile, file.name + ".decoded")
        val downloaded = withTimeoutOrNull(SEGMENT_TIMEOUT_MS) {
            gate.withPermit {
                request(url, SEGMENT_TIMEOUT_MS) { response ->
                    if (response.status.value !in 200..299) return@request false
                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    temp.outputStream().use { output ->
                        while (true) {
                            val read = channel.readAvailable(buffer, 0, buffer.size)
                            if (read <= 0) break
                            written += read
                            if (written > maxSegmentBytes) return@request false
                            output.write(buffer, 0, read)
                        }
                    }
                    true
                }
            }
        } ?: false
        if (!downloaded || temp.length() == 0L) {
            temp.delete()
            return null
        }

        return try {
            decodeToFile(temp, decoded, url)
            if (!decoded.renameTo(file)) {
                decoded.copyTo(file, overwrite = true)
                decoded.delete()
            }
            synchronized(this) {
                total += file.length()
                entries += 1
                if (total > capBytes) prune()
            }
            file
        } catch (error: Exception) {
            AppLog.w("hls", "Segment decode failed", error)
            file.delete()
            null
        } finally {
            temp.delete()
            decoded.delete()
        }
    }

    private fun decodeToFile(raw: File, target: File, url: String) {
        val header = ByteArray(12)
        val input = raw.inputStream()
        try {
            val read = input.read(header)
            val headerSize = when {
                read >= 12 && header[0] == 0x52.toByte() && header[1] == 0x49.toByte() &&
                    header[2] == 0x46.toByte() && header[3] == 0x46.toByte() &&
                    header[8] == 0x57.toByte() && header[9] == 0x45.toByte() &&
                    header[10] == 0x42.toByte() && header[11] == 0x50.toByte() -> 12
                read >= 8 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
                    header[2] == 0x4E.toByte() && header[3] == 0x47.toByte() -> 8
                else -> 0
            }
            val mask = if (headerSize > 0) FlixCloud.contextFor(url)?.mask ?: MASK else null
            target.outputStream().use { output ->
                if (headerSize == 0 && read > 0) output.write(header, 0, read)
                val buffer = ByteArray(64 * 1024)
                var offset = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    if (mask != null) {
                        for (i in 0 until count) {
                            buffer[i] = (buffer[i].toInt() xor mask[(offset + i) and 15].toInt()).toByte()
                        }
                    }
                    output.write(buffer, 0, count)
                    offset += count
                }
            }
        } finally {
            input.close()
        }
    }

    private fun prune() {
        val target = (capBytes * 0.85).toLong()
        val files = root.listFiles()?.filter { it.name.endsWith(".bin") }?.sortedBy { it.lastModified() } ?: return
        var live = total
        for (f in files) {
            if (live <= target) break
            val size = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) {
                live -= size
                entries -= 1
            }
        }
        total = live
    }

    private fun sha1(s: String): String {
        val digest = SHA1.get().apply { reset() }.digest(s.toByteArray())
        val chars = CharArray(digest.size * 2)
        digest.forEachIndexed { index, byte ->
            val b = byte.toInt() and 0xFF
            chars[index * 2] = HEX[b ushr 4]
            chars[index * 2 + 1] = HEX[b and 0x0F]
        }
        return String(chars, 0, 32)
    }

    private companion object {
        const val UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        val MASK = byteArrayOf(
            157.toByte(), 42.toByte(), 241.toByte(), 71.toByte(), 179.toByte(), 142.toByte(), 92.toByte(), 112.toByte(),
            166.toByte(), 25.toByte(), 228.toByte(), 59.toByte(), 216.toByte(), 98.toByte(), 15.toByte(), 197.toByte(),
        )
    }
}
