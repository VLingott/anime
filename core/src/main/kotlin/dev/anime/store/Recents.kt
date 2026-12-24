package dev.anime.store

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import dev.anime.util.AppLog
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors

@Serializable
data class RecentSeries(
    val id: Long,
    val title: String,
    val cover: String? = null,
    val score: Double? = null,
    val episodeTitle: String? = null,
    val season: Int = 1,
    val episode: Int = 1,
    val absoluteEpisode: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L,
    val titleRomaji: String? = null,
    val titleEnglish: String? = null,
    val titleNative: String? = null,
)

interface RecentsStore {
    fun list(): List<RecentSeries>
    fun record(entry: RecentSeries)
    fun remove(id: Long)
}

class FileRecentsStore(private val file: File, private val limit: Int = 20) : RecentsStore {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun list(): List<RecentSeries> =
        load().sortedByDescending { it.updatedAt }

    @Synchronized
    override fun record(entry: RecentSeries) {
        val list = load().filterNot { it.id == entry.id }.toMutableList()
        list.add(0, entry.copy(updatedAt = entry.updatedAt.takeIf { it > 0 } ?: System.currentTimeMillis()))
        while (list.size > limit) list.removeAt(list.lastIndex)
        save(list)
    }

    @Synchronized
    override fun remove(id: Long) {
        val list = load()
        if (list.none { it.id == id }) return
        save(list.filterNot { it.id == id })
    }

    private var entries: List<RecentSeries>? = null

    private fun load(): MutableList<RecentSeries> {
        val current = entries ?: read().also { entries = it }
        return current.toMutableList()
    }

    private fun read(): List<RecentSeries> {
        if (!file.isFile) return emptyList()
        return runCatching { json.decodeFromString<List<RecentSeries>>(file.readText()) }
            .onFailure { AppLog.w("recents", "Could not read watch history from ${file.name}", it) }
            .getOrDefault(emptyList())
    }

    private fun save(list: List<RecentSeries>) {
        entries = list
        writer.execute {
            runCatching {
                file.parentFile?.mkdirs()
                val temp = File(file.path + ".part")
                temp.writeText(json.encodeToString(list))
                check(temp.renameTo(file)) { "rename failed" }
            }.onFailure { AppLog.e("recents", "Could not save watch history to ${file.name}", it) }
        }
    }

    private companion object {
        val writer = Executors.newSingleThreadExecutor { task ->
            Thread(task, "recents-save").apply { isDaemon = true }
        }
    }
}
