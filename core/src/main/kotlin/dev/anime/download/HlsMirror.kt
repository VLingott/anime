package dev.anime.download

import dev.anime.web.HlsProxy
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private val URI_ATTR = Regex("""URI="([^"]*)"""")
private val HEIGHT = Regex("""RESOLUTION=\d+x(\d+)""")
private val BANDWIDTH = Regex("""BANDWIDTH=(\d+)""")
private val KNOWN_EXTENSIONS = setOf("ts", "m4s", "mp4", "m4a", "aac", "vtt")

internal data class Mirror(val playlist: String, val quality: String?)

private class Job(val url: String, val file: File)

private class MediaPlan(val directory: File, val playlist: String, val jobs: List<Job>)

private fun attribute(line: String, name: String): String? =
    Regex("""[:,]$name=("[^"]*"|[^,]*)""").find(line)?.groupValues?.get(1)?.trim('"')

private fun resolve(base: String, ref: String): String = URI(base).resolve(ref.trim()).toString()

/** Copies one HLS stream (one video variant, one audio rendition, all subtitles) into [dir]. */
internal class HlsMirror(private val hls: HlsProxy, private val dir: File) {

    suspend fun run(
        url: String,
        sourceId: String,
        language: String,
        maxHeight: Int,
        parallel: Int,
        onProgress: (done: Int, total: Int, bytes: Long) -> Unit,
    ): Mirror {
        val (text, base) = playlistText(url)
        val plans = mutableListOf<MediaPlan>()
        var quality: String? = null
        var master: String? = null

        if (text.contains("#EXT-X-STREAM-INF")) {
            val lines = text.lines().map { it.trim() }
            val variants = lines.indices
                .filter { lines[it].startsWith("#EXT-X-STREAM-INF") }
                .mapNotNull { index ->
                    val ref = lines.drop(index + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ref?.let { lines[index] to resolve(base, it) }
                }
            fun height(info: String) = HEIGHT.find(info)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            fun bandwidth(info: String) = BANDWIDTH.find(info)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val order = compareBy<Pair<String, String>>({ height(it.first) }, { bandwidth(it.first) })
            val (info, variantUrl) = variants.filter { height(it.first) <= maxHeight }.maxWithOrNull(order)
                ?: variants.minWithOrNull(order)
                ?: throw IOException("Playlist has no variants")
            quality = height(info).takeIf { it > 0 }?.let { "${it}p" }

            val media = lines.filter { it.startsWith("#EXT-X-MEDIA:") }
            val audioGroup = attribute(info, "AUDIO")
            val audio = media.filter {
                attribute(it, "TYPE") == "AUDIO" && attribute(it, "GROUP-ID") == audioGroup
            }.let { group ->
                group.firstOrNull { attribute(it, "NAME").orEmpty().contains(language, ignoreCase = true) }
                    ?: group.firstOrNull { attribute(it, "LANGUAGE").orEmpty().startsWith(languageTag(language), true) }
                    ?: group.firstOrNull { attribute(it, "DEFAULT") == "YES" }
                    ?: group.firstOrNull()
            }
            val subtitleGroup = attribute(info, "SUBTITLES")
            val subtitles = media.filter {
                attribute(it, "TYPE") == "SUBTITLES" && attribute(it, "GROUP-ID") == subtitleGroup
            }

            val out = mutableListOf("#EXTM3U", "#EXT-X-VERSION:4")
            (listOfNotNull(audio) + subtitles).forEachIndexed { index, line ->
                val ref = URI_ATTR.find(line)?.groupValues?.get(1)
                if (ref == null) {
                    out += line
                } else {
                    val name = "r$index"
                    plans += plan(resolve(base, ref), name, "$sourceId|$quality|${attribute(line, "NAME")}")
                    out += URI_ATTR.replace(line) { "URI=\"$name/index.m3u8\"" }
                }
            }
            plans += plan(variantUrl, "v", "$sourceId|$quality")
            out += info
            out += "v/index.m3u8"
            master = out.joinToString("\n", postfix = "\n")
        } else {
            plans += plan(url, "v", sourceId)
        }

        download(plans.flatMap { it.jobs }, parallel, onProgress)
        plans.forEach { File(it.directory, "index.m3u8").writeText(it.playlist) }
        return if (master == null) {
            Mirror("v/index.m3u8", quality)
        } else {
            File(dir, "index.m3u8").writeText(master)
            Mirror("index.m3u8", quality)
        }
    }

    private suspend fun playlistText(url: String): Pair<String, String> {
        val result = hls.upstreamText(url) ?: throw IOException("Playlist unavailable")
        if (!result.first.trimStart().startsWith("#EXTM3U")) throw IOException("Not an HLS playlist")
        return result
    }

    /**
     * Local names are positional, so files from an earlier attempt are only reused when the
     * stream identity, segment count and decryption keys still match.
     */
    private suspend fun plan(url: String, name: String, identity: String): MediaPlan {
        val (text, base) = playlistText(url)
        val directory = File(dir, name)
        val jobs = LinkedHashMap<String, Job>()
        val keys = mutableListOf<Pair<String, String>>()

        fun local(ref: String, prefix: String, extension: String? = null): String {
            val absolute = resolve(base, ref)
            return jobs.getOrPut(absolute) {
                val suffix = extension ?: URI(absolute).path.orEmpty().substringAfterLast('.', "")
                    .lowercase().takeIf { it in KNOWN_EXTENSIONS } ?: "ts"
                Job(absolute, File(directory, "$prefix${jobs.size}.$suffix"))
            }.file.name
        }

        val out = text.lines().map { raw ->
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-KEY") -> URI_ATTR.replace(line) { match ->
                    val absolute = resolve(base, match.groupValues[1])
                    val fileName = keys.firstOrNull { it.first == absolute }?.second
                        ?: "k${keys.size}.ts".also { keys += absolute to it }
                    "URI=\"$fileName\""
                }
                line.startsWith("#EXT-X-MAP") -> URI_ATTR.replace(line) {
                    "URI=\"" + local(it.groupValues[1], "m", "mp4") + "\""
                }
                line.isEmpty() || line.startsWith("#") -> line
                else -> local(line, "s")
            }
        }.toMutableList()
        if (jobs.isEmpty()) throw IOException("Playlist has no segments")
        if ("#EXT-X-ENDLIST" !in out) out += "#EXT-X-ENDLIST"

        val fetchedKeys = keys.map { (keyUrl, fileName) -> fileName to fetch(keyUrl).readBytes() }
        val marker = File(directory, "identity")
        val stamp = "$identity|${jobs.size}"
        val stale = (marker.isFile && marker.readText() != stamp) || fetchedKeys.any { (fileName, bytes) ->
            val old = File(directory, fileName)
            old.isFile && !old.readBytes().contentEquals(bytes)
        }
        if (stale) directory.deleteRecursively()
        directory.mkdirs()
        marker.writeText(stamp)
        fetchedKeys.forEach { (fileName, bytes) -> File(directory, fileName).writeBytes(bytes) }

        return MediaPlan(directory, out.joinToString("\n", postfix = "\n"), jobs.values.toList())
    }

    /** NonCancellable: the player may be awaiting the same in-flight segment. */
    private suspend fun fetch(url: String): File {
        repeat(3) { attempt ->
            withContext(NonCancellable) { hls.fetch(url) }?.let { return it }
            delay(1_000L * (attempt + 1))
        }
        throw IOException("Segment download failed")
    }

    private suspend fun download(
        jobs: List<Job>,
        parallel: Int,
        onProgress: (Int, Int, Long) -> Unit,
    ) {
        val done = AtomicInteger()
        val bytes = AtomicLong()
        val gate = Semaphore(parallel)
        onProgress(0, jobs.size, 0L)
        coroutineScope {
            jobs.forEach { job ->
                launch {
                    gate.withPermit {
                        if (job.file.length() == 0L) {
                            if (dir.usableSpace < MIN_FREE_BYTES) throw IOException("Not enough storage space")
                            val cached = fetch(job.url)
                            val part = File(job.file.path + ".part")
                            cached.copyTo(part, overwrite = true)
                            if (!part.renameTo(job.file)) throw IOException("Could not save segment")
                        }
                        onProgress(done.incrementAndGet(), jobs.size, bytes.addAndGet(job.file.length()))
                    }
                }
            }
        }
    }

    private fun languageTag(language: String): String = when (language.lowercase()) {
        "japanese" -> "ja"
        "german" -> "de"
        else -> "en"
    }

    private companion object {
        const val MIN_FREE_BYTES = 300L * 1024 * 1024
    }
}
