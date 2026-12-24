package dev.anime.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import dev.anime.search.Details
import dev.anime.search.PlaybackService
import dev.anime.search.SeriesRepository
import dev.anime.source.AniListSource
import dev.anime.source.TvmazeEpisodesSource
import dev.anime.store.RecentsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class CoreHandles(
    val ctx: dev.anime.source.SourceContext,
    val aniList: AniListSource,
    val tvmaze: TvmazeEpisodesSource,
    val details: Details,
    val playback: PlaybackService,
    val downloads: dev.anime.download.DownloadManager,
    cacheDir: java.io.File? = null,
) {
    val series: SeriesRepository = SeriesRepository(details, tvmaze, cacheDir)
    val subtitles: dev.anime.source.SubtitleService = dev.anime.source.SubtitleService(cacheDir)
}

data class PlayerResolution(
    val id: String,
    val label: String,
    val selected: Boolean = false,
)

data class PlayerResolutionOption(
    val label: String,
    val id: String?,
    val sourceIndex: Int,
    val selected: Boolean,
)

data class PlayerLanguage(
    val label: String,
    val trackId: String?,
    val sourceIndex: Int?,
    val selected: Boolean,
)

data class PlayerAudioTrack(
    val id: String,
    val label: String,
    val detail: String? = null,
    val selected: Boolean = false,
)

data class PlayerSubtitleTrack(
    val id: String,
    val label: String,
    val detail: String? = null,
    val selected: Boolean = false,
    val forced: Boolean = false,
)

interface PlayerSession {
    val playing: Boolean
    val buffering: Boolean
    val positionMs: Long
    val durationMs: Long
    val audioTracks: List<PlayerAudioTrack>
    val activeAudioId: String?
    val resolutions: List<PlayerResolution>
    val activeResolutionId: String?
    val subtitleTracks: List<PlayerSubtitleTrack> get() = emptyList()
    val activeSubtitleId: String? get() = null
    /** true once playback reached the end of the media. */
    val ended: Boolean get() = false

    fun playPause()
    fun seekTo(positionMs: Long)
    fun selectAudio(id: String)
    fun selectResolution(id: String) {}
    fun selectSubtitle(id: String) {}
}

interface PlayerHost {
    val pictureInPicture: StateFlow<Boolean>
    val supportsFullscreen: Boolean get() = false
    fun onScreenShown()
    fun onScreenHidden()
    fun setFullscreen(fullscreen: Boolean) {}

    @Composable
    fun Video(
        url: String,
        resumeMs: Long,
        onProgress: (positionMs: Long, durationMs: Long) -> Unit,
        onError: (reason: String?) -> Unit,
        onSession: (PlayerSession?) -> Unit = {},
    )

    suspend fun probeResolutions(url: String): List<PlayerResolution> = emptyList()
}

enum class UpdatePhase { CHECKING, DOWNLOADING, READY, ERROR }

data class UpdateUiState(
    val version: String,
    val phase: UpdatePhase,
    val progress: Float? = null,
    val error: String? = null,
)

interface UpdateChecker {
    val state: StateFlow<UpdateUiState?>
    val status: StateFlow<String?>
    fun checkForUpdates(manual: Boolean = false)
    fun install()
    fun dismiss()
}

object NoopUpdateChecker : UpdateChecker {
    private val empty = MutableStateFlow<UpdateUiState?>(null)
    private val noStatus = MutableStateFlow<String?>(null)
    override val state: StateFlow<UpdateUiState?> = empty
    override val status: StateFlow<String?> = noStatus
    override fun checkForUpdates(manual: Boolean) = Unit
    override fun install() = Unit
    override fun dismiss() = Unit
}

interface BackHost {
    @Composable
    fun Back(onBack: () -> Unit)
}

object NoBackHost : BackHost {
    @Composable
    override fun Back(onBack: () -> Unit) = Unit
}

interface ImageHost {
    @Composable
    fun Image(url: String?, modifier: Modifier, contentScale: ContentScale)
}

enum class TitleLanguage { ROMAJI, ENGLISH, NATIVE }

data class LastPlayed(val season: Int, val episode: Int, val positionMs: Long)

interface ProgressStore {
    fun resumeMs(id: Long, season: Int, episode: Int): Long
    fun save(id: Long, season: Int, episode: Int, positionMs: Long, durationMs: Long)
    fun fraction(id: Long, season: Int, episode: Int): Float?
    fun last(id: Long): LastPlayed? = null
    fun audioPreference(id: Long): String? = null
    fun saveAudioPreference(id: Long, label: String?) {}
    fun titleLanguage(): Int = 0
    fun saveTitleLanguage(value: Int) {}
    fun defaultAudioLanguage(): String = "Japanese"
    fun saveDefaultAudioLanguage(value: String) {}
    fun hideAdultContent(): Boolean = true
    fun saveHideAdultContent(value: Boolean) {}
    fun disabledProviders(): Set<String> = emptySet()
    fun saveDisabledProviders(value: Set<String>) {}
    fun autoplayNext(): Boolean = true
    fun saveAutoplayNext(value: Boolean) {}
    fun subtitleSize(): Int = 1
    fun saveSubtitleSize(value: Int) {}
    fun onlineSubtitles(): Boolean = true
    fun saveOnlineSubtitles(value: Boolean) {}
    fun subtitleLanguage(): String = "English"
    fun saveSubtitleLanguage(value: String) {}
    fun subtitlesEnabled(id: Long): Boolean? = null
    fun saveSubtitlesEnabled(id: Long, value: Boolean) {}
    fun removeSeries(id: Long) {}
}

data class Deps(
    val core: CoreHandles,
    val player: PlayerHost,
    val images: ImageHost,
    val progress: ProgressStore,
    val openUrl: (String) -> Unit = {},
    val back: BackHost = NoBackHost,
    val recents: RecentsStore? = null,
    val appVersion: String = "0.1",
    val updateChecker: UpdateChecker = NoopUpdateChecker,
    val clearCache: () -> Unit = {},
    val cacheBytes: () -> Long = { 0L },
    val fontFamily: FontFamily = FontFamily.Default,
    val tv: Boolean = false,
)

data class SearchFilters(
    val query: String = "",
    val genres: Set<String> = emptySet(),
    val excludedGenres: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    val excludedTags: Set<String> = emptySet(),
    val minScore: Int = 0,
    val formats: Set<String> = emptySet(),
    val statuses: Set<String> = emptySet(),
    val season: String? = null,
    val seasonYear: String = "",
    val sort: String = "SCORE_DESC",
    val showFilters: Boolean = false,
)
