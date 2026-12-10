package dev.anime.cache

import dev.anime.util.AppLog
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

private val HEX = "0123456789abcdef".toCharArray()
private val SHA1 = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-1") }
private const val TOUCH_INTERVAL_MS = 60_000L

class DiskCache(private val dir: File, private val maxBytes: Long) {
    /** Approximate on-disk total, scanned lazily; avoids a directory walk on every write. */
    private var totalBytes: Long? = null
    private val touchAt = ConcurrentHashMap<String, Long>()

    init {
        runCatching { dir.mkdirs() }
            .onFailure { AppLog.w("cache", "Could not create cache directory ${dir.name}", it) }
    }

    fun read(key: String): String? {
        val file = fileFor(key)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }
            .onFailure { AppLog.w("cache", "Could not read cache entry ${file.name}", it) }
            .getOrNull() ?: return null
        touch(file)
        return text
    }

    /** Keep access-order recency for trimming, but avoid one utimes syscall per hot read. */
    private fun touch(file: File) {
        val now = System.currentTimeMillis()
        val key = file.name
        val previous = touchAt[key]
        if (previous != null && now - previous < TOUCH_INTERVAL_MS) return
        if (touchAt.size > 512) touchAt.clear()
        touchAt[key] = now
        runCatching { file.setLastModified(now) }
    }

    @Synchronized
    fun write(key: String, value: String) {
        runCatching {
            val file = fileFor(key)
            val previous = if (file.isFile) file.length() else 0L
            file.writeText(value)
            file.setLastModified(System.currentTimeMillis())
            val total = (totalBytes ?: scanBytes()) - previous + file.length()
            totalBytes = total
            if (total > maxBytes) trim()
        }.onFailure { AppLog.w("cache", "Could not write cache in ${dir.name}", it) }
    }

    private fun scanBytes(): Long =
        dir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    private fun trim() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) {
            totalBytes = total
            return
        }
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total > maxBytes) {
                total -= file.length()
                runCatching { file.delete() }
            }
        }
        totalBytes = total
    }

    private fun fileFor(key: String): File = File(dir, sha1(key) + ".json")

    private fun sha1(value: String): String {
        val digest = SHA1.get().apply { reset() }.digest(value.toByteArray(Charsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        digest.forEachIndexed { index, byte ->
            val b = byte.toInt() and 0xFF
            chars[index * 2] = HEX[b ushr 4]
            chars[index * 2 + 1] = HEX[b and 0x0F]
        }
        return String(chars)
    }
}
