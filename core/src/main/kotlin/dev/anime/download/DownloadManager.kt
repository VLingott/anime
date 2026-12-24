package dev.anime.download

import dev.anime.model.PlaySource
import dev.anime.model.SubtitleTrack
import dev.anime.search.Details
import dev.anime.search.PlaybackService
import dev.anime.source.SourceContext
import dev.anime.source.SubtitleService
import dev.anime.util.AppLog
import dev.anime.web.HlsProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class DownloadState { QUEUED, RUNNING, DONE, FAILED }

data class DownloadRequest(
    val id: Long,
    val season: Int,
    val episode: Int,
    val title: String,
    val language: String,
    val cover: String? = null,
    val score: Double? = null,
    val episodeTitle: String? = null,
    val absoluteEpisode: Int? = null,
    /** Null skips the online subtitle fallback. */
    val subtitleLanguage: String? = null,
)

@Serializable
data class DownloadItem(
    val id: Long,
    val season: Int,
    val episode: Int,
    val title: String,
    val language: String,
    val cover: String? = null,
    val score: Double? = null,
    val episodeTitle: String? = null,
    val absoluteEpisode: Int? = null,
    val subtitleLanguage: String? = null,
    val queuedAt: Long = 0L,
    val state: DownloadState = DownloadState.QUEUED,
    val done: Int = 0,
    val total: Int = 0,
    val bytes: Long = 0L,
    val error: String? = null,
    val quality: String? = null,
    val sourceName: String? = null,
    val languages: List<String> = emptyList(),
    /** Relative to the item directory. */
    val playlist: String? = null,
    /** [SubtitleTrack.url] is relative to the item directory. */
    val subtitles: List<SubtitleTrack> = emptyList(),
) {
    val key: String get() = downloadKey(id, season, episode)
    val progress: Float get() = if (total > 0) done.toFloat() / total else 0f
}

fun downloadKey(id: Long, season: Int, episode: Int): String = "$id-$season-$episode"

@Serializable
data class DownloadSettings(
    /** Highest video height to save. */
    val maxHeight: Int = 1080,
    val parallel: Int = 4,
    /** Episodes to fetch ahead of the one being watched; 0 is off. */
    val autoNext: Int = 0,
    val deleteWatched: Boolean = false,
    val unmeteredOnly: Boolean = true,
    val paused: Boolean = false,
)

class DownloadManager(
    private val root: File,
    private val hls: HlsProxy,
    private val playback: PlaybackService,
    private val details: Details,
    private val ctx: SourceContext,
    cacheDir: File? = null,
    /** Null on platforms without a metered-network concept. */
    private val isMetered: (() -> Boolean)? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val subtitleService = SubtitleService(cacheDir)
    private val settingsFile = File(root, "settings.json")
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val settingsFlow = MutableStateFlow(load<DownloadSettings>(settingsFile) ?: DownloadSettings())
    val settings: StateFlow<DownloadSettings> = settingsFlow

    private val itemsFlow = MutableStateFlow(loadItems())
    val items: StateFlow<List<DownloadItem>> = itemsFlow

    private val waitingFlow = MutableStateFlow(false)
    /** True while queued work is held back by a metered network. */
    val waitingForNetwork: StateFlow<Boolean> = waitingFlow

    val supportsMetered: Boolean get() = isMetered != null

    /** Called when there is new work, so the platform can keep the process alive. */
    @Volatile var onWork: () -> Unit = {}

    private var runningKey: String? = null
    @Volatile private var lastProgressAt = 0L
    private var running: Job? = null
    private val doomed = mutableSetOf<String>()

    val hasWork: Boolean
        get() = !settingsFlow.value.paused &&
            itemsFlow.value.any { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }

    init {
        root.mkdirs()
        playback.offline = { id, season, episode -> localSource(downloadKey(id, season, episode)) }
        scope.launch { work() }
    }

    fun enqueue(requests: List<DownloadRequest>) {
        synchronized(this) {
            val now = System.currentTimeMillis()
            val current = itemsFlow.value.associateBy { it.key }.toMutableMap()
            requests.forEachIndexed { index, r ->
                val key = downloadKey(r.id, r.season, r.episode)
                val existing = current[key]
                if (existing != null && existing.state != DownloadState.FAILED) return@forEachIndexed
                val item = DownloadItem(
                    r.id, r.season, r.episode, r.title, r.language, r.cover, r.score, r.episodeTitle,
                    r.absoluteEpisode, r.subtitleLanguage, queuedAt = now + index,
                )
                current[key] = item
                save(item)
            }
            itemsFlow.value = current.values.sortedBy { it.queuedAt }
        }
        signal()
    }

    fun retry(key: String) {
        update(key) { it.copy(state = DownloadState.QUEUED, error = null) }
        signal()
    }

    fun remove(key: String) {
        synchronized(this) {
            itemsFlow.value = itemsFlow.value.filterNot { it.key == key }
            if (key == runningKey) {
                doomed += key
                running?.cancel()
            } else {
                File(root, key).deleteRecursively()
            }
        }
        signal()
    }

    fun removeAll() = itemsFlow.value.forEach { remove(it.key) }

    fun setSettings(value: DownloadSettings) {
        synchronized(this) {
            settingsFlow.value = value
            runCatching { settingsFile.writeText(json.encodeToString(value)) }
                .onFailure { AppLog.w("download", "Could not save download settings", it) }
            if (value.paused) running?.cancel()
        }
        signal()
    }

    /** Call when an episode was played to the end. */
    fun onWatched(id: Long, season: Int, episode: Int) {
        val key = downloadKey(id, season, episode)
        if (settingsFlow.value.deleteWatched &&
            itemsFlow.value.any { it.key == key && it.state == DownloadState.DONE }
        ) {
            remove(key)
        }
    }

    private fun localSource(key: String): PlaySource? {
        val item = itemsFlow.value.firstOrNull { it.key == key && it.state == DownloadState.DONE } ?: return null
        val directory = File(root, key)
        val playlist = File(directory, item.playlist ?: return null)
        if (!playlist.isFile) return null
        return PlaySource(
            id = "offline",
            name = "Downloaded",
            url = fileUrl(playlist),
            languages = item.languages,
            subtitles = item.subtitles.map { it.copy(url = fileUrl(File(directory, it.url))) },
        )
    }

    private fun fileUrl(file: File): String = "file://" + file.absoluteFile.toURI().rawPath

    private fun signal() {
        if (hasWork) onWork()
        wake.trySend(Unit)
    }

    private fun blockedByNetwork(): Boolean =
        settingsFlow.value.unmeteredOnly && isMetered?.invoke() == true

    private suspend fun work() {
        while (true) {
            val next = if (settingsFlow.value.paused) {
                null
            } else {
                itemsFlow.value.firstOrNull { it.state == DownloadState.QUEUED }
            }
            val blocked = next != null && blockedByNetwork()
            waitingFlow.value = blocked
            if (next == null || blocked) {
                withTimeoutOrNull(if (blocked) 10_000L else Long.MAX_VALUE) { wake.receive() }
                continue
            }
            val job = synchronized(this) {
                runningKey = next.key
                scope.launch { download(next) }.also { running = it }
            }
            val monitor = scope.launch {
                while (true) {
                    delay(5_000)
                    if (blockedByNetwork()) job.cancel()
                }
            }
            job.join()
            monitor.cancel()
            synchronized(this) {
                runningKey = null
                running = null
                if (doomed.remove(next.key)) {
                    File(root, next.key).deleteRecursively()
                    itemsFlow.value.firstOrNull { it.key == next.key }?.let(::save)
                } else {
                    update(next.key) {
                        if (it.state == DownloadState.RUNNING) it.copy(state = DownloadState.QUEUED) else it
                    }
                }
            }
        }
    }

    private suspend fun download(queued: DownloadItem) {
        val key = queued.key
        update(key) { it.copy(state = DownloadState.RUNNING, error = null) }
        try {
            val response = playback.play(
                id = queued.id.toString(),
                season = queued.season,
                episode = queued.episode,
                absoluteEpisode = queued.absoluteEpisode,
                episodeTitle = queued.episodeTitle,
            )
            val candidates = response.sources.sortedBy { source ->
                if (source.languages.any { it.equals(queued.language, ignoreCase = true) }) 0 else 1
            }
            var failure = response.error ?: "No playable source"
            for (source in candidates) {
                try {
                    save(key, queued, source)
                    return
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    failure = error.message ?: "Download failed"
                    AppLog.w("download", "Source ${source.name} failed for $key", error)
                }
            }
            update(key) { it.copy(state = DownloadState.FAILED, error = failure) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLog.w("download", "Download failed for $key", error)
            update(key) { it.copy(state = DownloadState.FAILED, error = error.message ?: "Download failed") }
        }
    }

    private suspend fun save(key: String, queued: DownloadItem, source: PlaySource) {
        val directory = File(root, key).apply { mkdirs() }
        val url = hls.upstream(source.url) ?: error("Source cannot be downloaded")
        val options = settingsFlow.value
        val mirror = HlsMirror(hls, directory).run(
            url = url,
            sourceId = source.id,
            language = queued.language,
            maxHeight = options.maxHeight,
            parallel = options.parallel.coerceIn(1, 6),
        ) { done, total, bytes ->
            val now = System.currentTimeMillis()
            if (done != 0 && done != total && now - lastProgressAt < 250) return@run
            lastProgressAt = now
            update(key, persist = false) { it.copy(done = done, total = total, bytes = bytes) }
        }
        val subtitles = saveSubtitles(directory, queued, source)
        update(key) {
            it.copy(
                state = DownloadState.DONE,
                playlist = mirror.playlist,
                quality = mirror.quality,
                sourceName = source.name,
                languages = source.languages,
                subtitles = subtitles,
            )
        }
    }

    /** Subtitles are optional: a failure here never fails the episode. */
    private suspend fun saveSubtitles(
        directory: File,
        item: DownloadItem,
        source: PlaySource,
    ): List<SubtitleTrack> {
        val tracks = source.subtitles.ifEmpty {
            val language = item.subtitleLanguage ?: return emptyList()
            runCatching {
                details.byId(item.id.toString())?.let {
                    subtitleService.forEpisode(it, item.season, item.episode, language, ctx).take(2)
                }
            }.onFailure { AppLog.w("download", "Subtitle lookup failed", it) }.getOrNull().orEmpty()
        }
        return tracks.mapIndexedNotNull { index, track ->
            runCatching {
                val (text, _) = hls.upstreamText(track.url) ?: return@runCatching null
                val name = "sub$index.srt"
                File(directory, name).writeText(text)
                track.copy(url = name)
            }.onFailure { AppLog.w("download", "Subtitle download failed", it) }.getOrNull()
        }
    }

    private fun update(key: String, persist: Boolean = true, change: (DownloadItem) -> DownloadItem) {
        synchronized(this) {
            if (key in doomed) return
            itemsFlow.value = itemsFlow.value.map { item ->
                if (item.key != key) item else change(item).also { if (persist) save(it) }
            }
        }
    }

    private fun save(item: DownloadItem) {
        runCatching {
            val directory = File(root, item.key).apply { mkdirs() }
            val temp = File(directory, "item.json.part")
            temp.writeText(json.encodeToString(item))
            check(temp.renameTo(File(directory, "item.json")))
        }.onFailure { AppLog.w("download", "Could not save ${item.key}", it) }
    }

    private inline fun <reified T> load(file: File): T? {
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<T>(file.readText()) }
            .onFailure { AppLog.w("download", "Ignoring unreadable ${file.name}", it) }
            .getOrNull()
    }

    private fun loadItems(): List<DownloadItem> =
        root.listFiles().orEmpty()
            .mapNotNull { load<DownloadItem>(File(it, "item.json")) }
            .map { if (it.state == DownloadState.RUNNING) it.copy(state = DownloadState.QUEUED) else it }
            .sortedBy { it.queuedAt }
}
