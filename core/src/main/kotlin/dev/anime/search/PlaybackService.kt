package dev.anime.search

import dev.anime.cache.DiskCache
import dev.anime.model.PlayResponse
import dev.anime.model.PlaySource
import dev.anime.model.StreamResolution
import dev.anime.source.SourceContext
import dev.anime.source.play.AllAnimeProvider
import dev.anime.source.play.AniHqProvider
import dev.anime.source.play.AniKotoProvider
import dev.anime.source.play.AnichiProvider
import dev.anime.source.play.AniWaveProvider
import dev.anime.source.play.AnimeKaiProvider
import dev.anime.source.play.AnimeSogoProvider
import dev.anime.source.play.AnimeSugeProvider
import dev.anime.source.play.AnimeToastProvider
import dev.anime.source.play.AniWorldProvider
import dev.anime.source.play.AniZoneProvider
import dev.anime.source.play.SerienstreamProvider
import dev.anime.source.play.HanimeProvider
import dev.anime.source.play.PlaybackProvider
import dev.anime.source.play.ReAnimeProvider
import dev.anime.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val PLAY_CACHE_BYTES = 32L * 1024 * 1024
private const val PLAY_URL_TTL = 90 * 60_000L
private const val PLAY_REFRESH_AFTER = 10 * 60_000L
private const val RESOLVE_DEDUPE_MS = 5_000L
private const val PROVIDER_TIMEOUT_MS = 20_000L

@Serializable
private data class CachedPlay(
    val savedAt: Long,
    val response: PlayResponse,
)

@Serializable
data class SourceCapability(
    val id: String,
    val name: String,
    val languages: List<String> = emptyList(),
    val episodeTitleGerman: String? = null,
    val episodeTitleEnglish: String? = null,
)

@Serializable
private data class CachedCapabilities(
    val savedAt: Long,
    val sources: List<SourceCapability>,
)

class PlaybackService(
    private val ctx: SourceContext,
    private val details: Details,
    private val urlTransform: (String) -> String = { it },
    cacheDir: File? = null,
    private val providers: List<PlaybackProvider> =
        listOf(
            AniWorldProvider(cacheDir),
            SerienstreamProvider(),
            ReAnimeProvider(),
            HanimeProvider(),
            AllAnimeProvider(cacheDir),
            AniKotoProvider(),
            AniHqProvider(),
            AnimeSugeProvider(),
            AnimeSogoProvider(),
            AnichiProvider(),
            AnimeKaiProvider(),
            AniWaveProvider(),
            AnimeToastProvider(),
            AniZoneProvider(),
        ),
    val health: ProviderHealth = ProviderHealth(),
) {
    private val hot = ConcurrentHashMap<String, CachedPlay>()
    private val disk = cacheDir?.let { DiskCache(File(it, "play-v6"), PLAY_CACHE_BYTES) }
    private val resolutionDisk = cacheDir?.let { DiskCache(File(it, "resolutions"), 8L * 1024 * 1024) }
    private val capabilityDisk = cacheDir?.let { DiskCache(File(it, "capabilities-v1"), 8L * 1024 * 1024) }
    private val cacheJson = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, StateFlow<Resolution>>()

    /** Provider ids turned off in Settings; skipped during resolve and probes. */
    @Volatile private var disabledProviders: Set<String> = emptySet()

    /** When false, adult-only providers are neither exposed nor used. */
    @Volatile private var adultContentAllowed = false

    /** Downloaded copy of an episode; wins over streaming. */
    @Volatile var offline: (suspend (Long, Int, Int) -> PlaySource?)? = null

    /** False only for a source that is known to be dead; dead sources are never offered. */
    @Volatile var playable: suspend (PlaySource) -> Boolean = { true }

    fun setDisabledProviders(ids: Set<String>) {
        disabledProviders = ids
    }

    fun setAdultContentAllowed(allowed: Boolean) {
        adultContentAllowed = allowed
    }

    data class ProviderOption(val id: String, val name: String, val adultOnly: Boolean)

    fun availableProviders(): List<ProviderOption> =
        providers.map { ProviderOption(it.id, it.name, it.adultOnly) }

    internal fun activeProviders(): List<PlaybackProvider> =
        providers.filter { it.id !in disabledProviders && (adultContentAllowed || !it.adultOnly) }

    /** All sources for an episode, once every provider has answered. */
    suspend fun play(
        id: String,
        season: Int,
        episode: Int,
        absoluteEpisode: Int? = null,
        episodeTitle: String? = null,
    ): PlayResponse = stream(id, season, episode, absoluteEpisode = absoluteEpisode, episodeTitle = episodeTitle).last()

    /** Emits a growing source list as providers answer and completes when all of them have. */
    fun stream(
        id: String,
        season: Int,
        episode: Int,
        forceRefresh: Boolean = false,
        absoluteEpisode: Int? = null,
        episodeTitle: String? = null,
    ): Flow<PlayResponse> = flow {
        val animeId = id.trim().toLongOrNull()
        if (animeId == null || episode !in 1..9999) {
            val error = if (animeId == null) "invalid id" else "invalid episode"
            emit(PlayResponse(animeId ?: 0, null, season, episode, error = error))
            return@flow
        }
        offline?.invoke(animeId, season, episode)?.let {
            emit(PlayResponse(animeId, null, season, episode, sources = listOf(it)))
            return@flow
        }

        val key = "$animeId|${season.coerceAtLeast(1)}|$episode"
        val cached = hot[key] ?: readDisk(key)?.also { hot[key] = it }
        val age = System.currentTimeMillis() - (cached?.savedAt ?: 0L)
        if (cached != null && age <= if (forceRefresh) RESOLVE_DEDUPE_MS else PLAY_URL_TTL) {
            emit(present(cached.response))
            if (age <= PLAY_REFRESH_AFTER) return@flow
            val fresh = resolution(key, animeId, season, episode, absoluteEpisode, episodeTitle).first { it.complete }
            if (fresh.response.sources.isNotEmpty()) emit(present(cached.response.extendedBy(fresh.response)))
            return@flow
        }

        resolution(key, animeId, season, episode, absoluteEpisode, episodeTitle).transformWhile { progress ->
            val failed = progress.complete && progress.response.sources.isEmpty()
            emit(if (failed && cached != null && !forceRefresh) cached.response else progress.response)
            !progress.complete
        }.collect { emit(present(it)) }
    }

    /** Keeps the URLs already handed out and adds only sources that were not known yet. */
    private fun PlayResponse.extendedBy(fresh: PlayResponse): PlayResponse = copy(
        sources = sources + fresh.sources.filter { candidate ->
            sources.none { it.id == candidate.id && it.name == candidate.name && it.languages == candidate.languages }
        },
    )

    private class Resolution(val response: PlayResponse, val complete: Boolean)

    /** One shared run per episode, independent of the caller, so a prewarm carries over into the player. */
    private fun resolution(
        key: String,
        animeId: Long,
        season: Int,
        episode: Int,
        absoluteEpisode: Int?,
        episodeTitle: String?,
    ): StateFlow<Resolution> = inFlight.computeIfAbsent(key) {
        val progress = MutableStateFlow(Resolution(PlayResponse(animeId, null, season, episode), complete = false))
        scope.launch {
            val response = try {
                resolveAndStore(key, animeId, season, episode, absoluteEpisode, episodeTitle) {
                    progress.value = Resolution(it, complete = false)
                }
            } catch (error: Exception) {
                AppLog.w("playback", "Resolution failed for $key", error)
                PlayResponse(animeId, null, season, episode, error = error.message ?: "no playable source")
            }
            inFlight.remove(key)
            progress.value = Resolution(response, complete = true)
        }
        progress
    }

    private suspend fun resolveAndStore(
        key: String,
        animeId: Long,
        season: Int,
        episode: Int,
        absoluteEpisode: Int?,
        episodeTitle: String?,
        onPartial: (PlayResponse) -> Unit,
    ): PlayResponse {
        val detail = details.byId(animeId.toString())
            ?: return PlayResponse(animeId, null, season, episode, error = "title not found")

        val ordered = health.ordered(activeProviders())
        var lastError: String? = null
        val answers = arrayOfNulls<List<PlaySource>>(ordered.size)
        fun merged() = PlayResponse(
            id = animeId,
            title = detail.title?.english ?: detail.title?.romaji,
            season = season,
            episode = episode,
            sources = answers.flatMap { it.orEmpty() }.distinctBy { it.url },
        )
        coroutineScope {
            ordered.forEachIndexed { index, provider ->
                launch {
                    val t0 = System.nanoTime()
                    val result = runCatching {
                        withTimeout(PROVIDER_TIMEOUT_MS) {
                            provider.resolve(detail, season, episode, ctx, absoluteEpisode, episodeTitle)
                        }
                    }
                    val elapsedMs = (System.nanoTime() - t0) / 1_000_000
                    val offered = result.getOrDefault(emptyList())
                    val sources = offered.map { source -> async { source.takeIf { playable(it) } } }.awaitAll().filterNotNull()
                    val error = result.exceptionOrNull()?.let { it.message?.take(120) ?: it::class.simpleName }
                        ?: "stream unavailable".takeIf { sources.isEmpty() && offered.isNotEmpty() }
                    health.record(provider.id, sources.isNotEmpty(), elapsedMs, error)
                    if (error != null) AppLog.w("provider", provider.id + ": " + error)
                    synchronized(answers) {
                        if (error != null) lastError = lastError ?: error
                        answers[index] = sources
                        if (sources.isNotEmpty()) onPartial(merged())
                    }
                }
            }
        }

        val response = merged()
        if (response.sources.isEmpty()) return response.copy(error = lastError ?: "no playable source")
        val cached = CachedPlay(System.currentTimeMillis(), response)
        hot[key] = cached
        runCatching {
            disk?.write(key, cacheJson.encodeToString(cached))
            capabilityDisk?.write(
                key,
                cacheJson.encodeToString(
                    CachedCapabilities(
                        System.currentTimeMillis(),
                        response.sources.map { source ->
                            SourceCapability(
                                id = source.id,
                                name = source.name,
                                languages = source.languages,
                                episodeTitleGerman = source.episodeTitleGerman,
                                episodeTitleEnglish = source.episodeTitleEnglish,
                            )
                        },
                    ),
                ),
            )
        }.onFailure { AppLog.w("playback", "Could not persist play cache for $key", it) }
        return response
    }

    fun cachedCapabilities(id: String, season: Int, episode: Int): List<SourceCapability> {
        val key = "$id|${season.coerceAtLeast(1)}|$episode"
        val text = capabilityDisk?.read(key) ?: return emptyList()
        return runCatching { cacheJson.decodeFromString<CachedCapabilities>(text).sources }
            .onFailure { AppLog.w("playback", "Ignoring unreadable capabilities cache for $key", it) }
            .getOrDefault(emptyList())
    }

    fun cachedResolutions(url: String): List<StreamResolution> {
        val text = resolutionDisk?.read(url) ?: return emptyList()
        return runCatching { cacheJson.decodeFromString<List<StreamResolution>>(text) }
            .onFailure { AppLog.w("playback", "Ignoring unreadable resolution cache", it) }
            .getOrDefault(emptyList())
    }

    fun storeResolutions(url: String, resolutions: List<StreamResolution>) {
        if (resolutions.isEmpty()) return
        runCatching { resolutionDisk?.write(url, cacheJson.encodeToString(resolutions)) }
            .onFailure { AppLog.w("playback", "Could not persist resolutions", it) }
    }

    private fun present(response: PlayResponse): PlayResponse {
        if (response.sources.isEmpty()) return response
        return response.copy(
            sources = response.sources.map { source ->
                if (source.url.startsWith("/api/hls")) source.copy(url = urlTransform(source.url)) else source
            },
        )
    }

    private fun readDisk(key: String): CachedPlay? {
        val text = disk?.read(key) ?: return null
        return runCatching { cacheJson.decodeFromString<CachedPlay>(text) }
            .onFailure { AppLog.w("playback", "Ignoring unreadable play cache for $key", it) }
            .getOrNull()
    }
}
