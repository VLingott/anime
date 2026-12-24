package dev.anime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.anime.download.downloadKey
import dev.anime.model.PlaySource
import dev.anime.model.StreamResolution
import dev.anime.model.SubtitleCue
import dev.anime.model.SubtitleTrack
import dev.anime.store.RecentSeries
import dev.anime.util.AppLog
import dev.anime.util.nextEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

@Composable
internal fun PlayerOverlay(
    deps: Deps,
    args: PlayerArgs,
    preferences: Preferences,
    onClose: () -> Unit,
    onPlayNext: (PlayerArgs) -> Unit,
) {
    val autoplayNext = preferences.autoplayNext
    val onlineSubtitles = preferences.onlineSubtitles
    deps.back.Back { onClose() }
    var sources by remember(args) { mutableStateOf<List<PlaySource>>(emptyList()) }
    var index by remember(args) { mutableStateOf(0) }
    var status by remember(args) { mutableStateOf("") }
    var failed by remember(args) { mutableStateOf(false) }
    var resolving by remember(args) { mutableStateOf(true) }
    var resumeFrom by remember(args) { mutableStateOf(deps.progress.resumeMs(args.id, args.season, args.episode)) }
    var session by remember(args) { mutableStateOf<PlayerSession?>(null) }
    var controlsVisible by remember(args) { mutableStateOf(true) }
    var poke by remember(args) { mutableIntStateOf(0) }
    var menuOpen by remember(args) { mutableStateOf(false) }
    var fullscreen by remember(args) { mutableStateOf(false) }
    var resolveAttempt by remember(args) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var refreshedOnce by remember(args) { mutableStateOf(false) }
    var probedResolutions by remember(args) { mutableStateOf<Map<String, List<PlayerResolution>>>(emptyMap()) }
    var pendingResolution by remember(args) { mutableStateOf<String?>(null) }
    var playerError by remember(args) { mutableStateOf<String?>(null) }
    val inPictureInPicture by deps.player.pictureInPicture.collectAsState()
    val focus = remember { FocusRequester() }

    val headerDetail = remember(args.id) { deps.core.series.peek(args.id)?.detail }
    val headerTitle = headerDetail?.let { displayTitle(it, preferences.titleLanguage) } ?: args.title
    val currentSource = sources.getOrNull(index)
    val activeLanguage = session?.let { active ->
        active.audioTracks.firstOrNull { it.id == active.activeAudioId }
            ?.let { languageLabelFor(it, currentSource) }
    } ?: deps.progress.audioPreference(args.id) ?: deps.progress.defaultAudioLanguage()
    val titleSource = sources.firstOrNull {
        it.episodeTitleGerman != null || it.episodeTitleEnglish != null
    } ?: currentSource
    val headerEpisodeTitle = (
        if (activeLanguage.equals("German", ignoreCase = true)) {
            titleSource?.episodeTitleGerman ?: args.episodeTitle
        } else {
            titleSource?.episodeTitleEnglish ?: args.episodeTitle
        }
    ) ?: "Episode ${args.episode}"
    val headerLabel = "$headerTitle · S${args.season} E${args.episode}"
    val source = sources.getOrNull(index)

    val seasons = remember(args.id, session?.ended) { deps.core.series.peek(args.id)?.seasons }
    val nextPointer = remember(seasons, args.season, args.episode) {
        seasons?.let { nextEpisode(it, args.season, args.episode) }
    }
    val nextEntry = remember(seasons, nextPointer) {
        nextPointer?.let { pointer ->
            seasons?.firstOrNull { it.first == pointer.season }?.second
                ?.firstOrNull { it.number == pointer.episode }
        }
    }
    val nextArgs = remember(nextPointer, nextEntry, headerTitle, headerDetail) {
        nextPointer?.let { pointer ->
            PlayerArgs(
                id = args.id,
                season = pointer.season,
                episode = pointer.episode,
                title = headerTitle,
                cover = headerDetail?.coverImage ?: args.cover,
                score = args.score,
                episodeTitle = nextEntry?.title,
                absoluteEpisode = pointer.absolute,
            )
        }
    }

    var onlineTracks by remember(args) { mutableStateOf<List<SubtitleTrack>>(emptyList()) }
    val externalTracks = remember(source?.url, source?.subtitles, onlineTracks) {
        ((source?.subtitles ?: emptyList()) + onlineTracks).distinctBy { it.url }
    }
    var subtitlesOn by remember(args.id) {
        mutableStateOf(deps.progress.subtitlesEnabled(args.id) ?: true)
    }
    var subtitleLang by remember { mutableStateOf(deps.progress.subtitleLanguage()) }
    var subtitleFetching by remember(args) { mutableStateOf(false) }
    var activeExternalUrl by remember(args) { mutableStateOf<String?>(null) }
    var preferExternal by remember(args) { mutableStateOf(false) }
    var cues by remember(args) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var upNextSeconds by remember(args) { mutableStateOf<Int?>(null) }
    var upNextDismissed by remember(args) { mutableStateOf(false) }
    LaunchedEffect(session?.ended) {
        if (session?.ended != true) {
            upNextDismissed = false
            upNextSeconds = null
        }
    }
    LaunchedEffect(session?.ended, nextArgs, autoplayNext, upNextDismissed) {
        if (session?.ended != true || nextArgs == null || !autoplayNext || upNextDismissed) return@LaunchedEffect
        for (second in 5 downTo 1) {
            upNextSeconds = second
            delay(1_000)
        }
        upNextSeconds = null
        onPlayNext(nextArgs)
    }

    val recordRecent = { positionMs: Long, durationMs: Long ->
        deps.recents?.record(
            RecentSeries(
                id = args.id,
                title = args.title,
                cover = args.cover,
                score = args.score,
                episodeTitle = args.episodeTitle,
                season = args.season,
                episode = args.episode,
                absoluteEpisode = args.absoluteEpisode,
                positionMs = positionMs,
                durationMs = durationMs,
                titleRomaji = headerDetail?.title?.romaji,
                titleEnglish = headerDetail?.title?.english,
                titleNative = headerDetail?.title?.native,
            ),
        )
    }

    val downloads = deps.core.downloads
    val downloadItems by downloads.items.collectAsState()
    val downloadSettings by downloads.settings.collectAsState()
    val currentDownload = downloadItems.firstOrNull { it.key == downloadKey(args.id, args.season, args.episode) }

    LaunchedEffect(args, sources.isNotEmpty(), downloadSettings.autoNext) {
        val count = downloadSettings.autoNext
        if (count <= 0 || sources.isEmpty()) return@LaunchedEffect
        val known = seasons ?: withContext(Dispatchers.IO) {
            runCatching { deps.core.series.load(args.id, deps.core.ctx)?.seasons }.getOrNull()
        } ?: return@LaunchedEffect
        var season = args.season
        var episode = args.episode
        val upcoming = (1..count).mapNotNull {
            val next = nextEpisode(known, season, episode) ?: return@mapNotNull null
            season = next.season
            episode = next.episode
            downloadRequest(
                deps, args.id, headerTitle, headerDetail?.coverImage ?: args.cover, args.score,
                next.season, next.episode,
                known.firstOrNull { it.first == next.season }?.second?.firstOrNull { it.number == next.episode }?.title,
                next.absolute,
            )
        }
        downloads.enqueue(upcoming)
    }

    DisposableEffect(args) {
        onDispose {
            val watched = session?.let { it.ended || (it.durationMs > 0 && it.positionMs >= it.durationMs * 0.92) }
            if (watched == true) downloads.onWatched(args.id, args.season, args.episode)
        }
    }

    val toggleFullscreen = {
        fullscreen = !fullscreen
        deps.player.setFullscreen(fullscreen)
    }

    DisposableEffect(Unit) {
        deps.player.onScreenShown()
        onDispose {
            deps.player.setFullscreen(false)
            deps.player.onScreenHidden()
        }
    }

    LaunchedEffect(args, controlsVisible, menuOpen) {
        if (!menuOpen) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(inPictureInPicture) {
        if (inPictureInPicture) controlsVisible = false
    }

    LaunchedEffect(args, resolveAttempt) {
        resolving = true
        recordRecent(resumeFrom, 0L)
        val resp = withContext(Dispatchers.IO) {
            runCatching {
                deps.core.playback.play(
                    args.id.toString(),
                    args.season,
                    args.episode,
                    forceRefresh = resolveAttempt > 0,
                    absoluteEpisode = args.absoluteEpisode,
                    episodeTitle = args.episodeTitle,
                )
            }.onFailure {
                AppLog.w("playback", "Play resolution failed for ${args.id} S${args.season} E${args.episode}", it)
            }.getOrNull()
        }
        sources = resp?.sources.orEmpty()
        val preferred = deps.progress.audioPreference(args.id) ?: deps.progress.defaultAudioLanguage()
        val preferredIndex = sources.indexOfFirst { source ->
            source.languages.any { it.equals(preferred, ignoreCase = true) }
        }
        index = preferredIndex.coerceAtLeast(0)
        failed = sources.isEmpty()
        resolving = false
        status = if (sources.isEmpty()) (resp?.error ?: "No playable source.") else ""

        if (sources.isNotEmpty()) {
            delay(900)
            val fresh = withContext(Dispatchers.IO) {
                runCatching {
                    deps.core.playback.play(
                        args.id.toString(),
                        args.season,
                        args.episode,
                        forceRefresh = true,
                        absoluteEpisode = args.absoluteEpisode,
                        episodeTitle = args.episodeTitle,
                    )
                }.onFailure {
                    AppLog.w("playback", "Play source refresh failed for ${args.id} S${args.season} E${args.episode}", it)
                }.getOrNull()
            }
            if (fresh != null && fresh.sources.isNotEmpty()) {
                val oldLanguages = sources.flatMap { it.languages }.toSet()
                val newLanguages = fresh.sources.flatMap { it.languages }.toSet()
                if (newLanguages.size > oldLanguages.size && newLanguages.containsAll(oldLanguages)) {
                    val position = session?.positionMs ?: resumeFrom
                    val preferred = deps.progress.audioPreference(args.id) ?: deps.progress.defaultAudioLanguage()
                    val targetIndex = fresh.sources.indexOfFirst { source ->
                        source.languages.any { it.equals(preferred, ignoreCase = true) }
                    }
                    resumeFrom = position
                    sources = fresh.sources
                    index = if (targetIndex >= 0) targetIndex else index.coerceIn(0, fresh.sources.lastIndex)
                }
            }
        }
    }

    LaunchedEffect(session?.audioTracks, sources, index) {
        val current = session ?: return@LaunchedEffect
        val preferred = deps.progress.audioPreference(args.id) ?: deps.progress.defaultAudioLanguage()
        val source = sources.getOrNull(index)
        val track = current.audioTracks.firstOrNull {
            languageLabelFor(it, source).equals(preferred, ignoreCase = true)
        }
        if (track != null) {
            if (current.activeAudioId != track.id) current.selectAudio(track.id)
            return@LaunchedEffect
        }
        val targetIndex = sources.indexOfFirst { playSource ->
            playSource.languages.any { it.equals(preferred, ignoreCase = true) }
        }
        if (targetIndex >= 0 && targetIndex != index) {
            resumeFrom = current.positionMs
            index = targetIndex
        }
    }

    LaunchedEffect(sources) {
        if (sources.isEmpty()) return@LaunchedEffect
        val seeded = withContext(Dispatchers.IO) {
            sources.mapNotNull { source ->
                val cached = deps.core.playback.cachedResolutions(source.url)
                if (cached.isEmpty()) null else source.url to cached.map { PlayerResolution(it.id, it.label) }
            }.toMap()
        }
        if (seeded.isNotEmpty()) probedResolutions = probedResolutions + seeded

        val missing = sources.map { it.url }.distinct()
            .filter { it !in probedResolutions && it !in seeded }
        if (missing.isEmpty()) return@LaunchedEffect
        val results = coroutineScope {
            missing.map { url ->
                async {
                    url to runCatching { deps.player.probeResolutions(url) }
                        .onFailure { AppLog.w("player", "Resolution probe failed", it) }
                        .getOrDefault(emptyList())
                }
            }.awaitAll()
        }
        probedResolutions = probedResolutions + results
        withContext(Dispatchers.IO) {
            results.forEach { (url, resolutions) ->
                deps.core.playback.storeResolutions(
                    url,
                    resolutions.map { StreamResolution(it.id, it.label) },
                )
            }
        }
    }

    LaunchedEffect(session?.resolutions, session?.activeResolutionId, pendingResolution) {
        val label = pendingResolution ?: return@LaunchedEffect
        val current = session ?: return@LaunchedEffect
        val list = current.resolutions
        if (list.isEmpty()) return@LaunchedEffect
        val target = if (label == "Auto") {
            list.firstOrNull { it.id == "auto" }
        } else {
            list.firstOrNull { it.label.equals(label, ignoreCase = true) }
        }
        if (target != null) current.selectResolution(target.id)
        pendingResolution = null
    }

    LaunchedEffect(poke) { controlsVisible = true }

    LaunchedEffect(poke, controlsVisible, session?.playing, menuOpen) {
        if (controlsVisible && !menuOpen && session?.playing == true) {
            delay(2600)
            controlsVisible = false
        }
    }

    val topBar: @Composable () -> Unit = {
        PlayerTopBar(headerLabel, headerEpisodeTitle, onClose) {
            DownloadButton(
                downloads,
                currentDownload,
                request = {
                    downloadRequest(
                        deps, args.id, args.title, args.cover, args.score, args.season,
                        args.episode, args.episodeTitle, args.absoluteEpisode,
                    )
                },
            )
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.F -> { toggleFullscreen(); true }
                    Key.Escape -> { onClose(); true }
                    Key.Spacebar -> { session?.playPause(); true }
                    Key.DirectionRight -> {
                        session?.let { it.seekTo(it.positionMs + 10_000) }
                        true
                    }
                    Key.DirectionLeft -> {
                        session?.let { it.seekTo((it.positionMs - 10_000).coerceAtLeast(0)) }
                        true
                    }
                    else -> false
                }
            },
    ) {
        LaunchedEffect(source?.url, onlineSubtitles, subtitleLang, subtitlesOn) {
            val currentSource = source ?: return@LaunchedEffect
            onlineTracks = emptyList()
            if (!onlineSubtitles || !subtitlesOn || currentSource.subtitles.isNotEmpty()) {
                subtitleFetching = false
                return@LaunchedEffect
            }
            subtitleFetching = true
            val detail = headerDetail ?: withContext(Dispatchers.IO) {
                runCatching { deps.core.details.byId(args.id.toString()) }.getOrNull()
            }
            if (detail != null) {
                onlineTracks = withTimeoutOrNull(8_000) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            deps.core.subtitles.forEpisode(
                                detail = detail,
                                season = args.season,
                                episode = args.episode,
                                language = subtitleLang,
                                ctx = deps.core.ctx,
                            )
                        }.onFailure { AppLog.w("subtitles", "Online subtitle fetch failed", it) }
                            .getOrDefault(emptyList())
                    }
                } ?: emptyList()
            }
            subtitleFetching = false
        }

        // Native (manifest) tracks win; otherwise use the external overlay.
        LaunchedEffect(subtitlesOn, session?.subtitleTracks) {
            val active = session ?: return@LaunchedEffect
            if (!subtitlesOn) {
                if (active.activeSubtitleId != null) active.selectSubtitle("off")
            } else if (active.activeSubtitleId == null && active.subtitleTracks.isNotEmpty()) {
                active.selectSubtitle(active.subtitleTracks.first().id)
            }
        }
        LaunchedEffect(externalTracks, subtitlesOn, session?.subtitleTracks, preferExternal) {
            val native = session?.subtitleTracks.orEmpty()
            if (!subtitlesOn) {
                cues = emptyList()
                return@LaunchedEffect
            }
            val externalAllowed = native.isEmpty() || preferExternal
            if (!externalAllowed) return@LaunchedEffect
            if (activeExternalUrl == null && externalTracks.isNotEmpty()) {
                val pick = externalTracks.firstOrNull { it.default } ?: externalTracks.first()
                activeExternalUrl = pick.url
                if (preferExternal && native.isNotEmpty()) session?.selectSubtitle("off")
            }
        }
        LaunchedEffect(activeExternalUrl, subtitlesOn) {
            val url = activeExternalUrl
            if (!subtitlesOn || url == null) {
                cues = emptyList()
                return@LaunchedEffect
            }
            cues = withContext(Dispatchers.IO) {
                runCatching { deps.core.subtitles.fetchCues(url, deps.core.ctx) }
                    .onFailure { AppLog.w("subtitles", "Subtitle file parse failed", it) }
                    .getOrDefault(emptyList())
            }
            AppLog.i("subtitles", "External cues loaded: " + cues.size + " from " + url.take(80))
        }

        if (failed || source == null) {
            deps.images.Image(
                headerDetail?.bannerImage ?: args.cover,
                Modifier.fillMaxSize().graphicsLayer { alpha = 0.28f },
                ContentScale.Crop,
            )
            Scrim(Modifier, 0f to 0.8f, 0.5f to 0.2f, 1f to 0.9f)
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                if (failed) {
                    EmptyState(
                        "Couldn't play this episode",
                        body = playerError ?: status.takeIf { it.isNotBlank() },
                        icon = AppIcons.Alert,
                        action = "Retry",
                        onAction = {
                            playerError = null
                            failed = false
                            resolving = true
                            refreshedOnce = false
                            status = ""
                            resolveAttempt += 1
                        },
                    )
                } else {
                    Spinner(size = 40.dp)
                    Text(
                        if (resolving) "Finding a source…" else "Starting stream…",
                        color = Palette.Soft,
                        style = type.bodyMedium,
                        modifier = Modifier.padding(top = 18.dp),
                    )
                }
            }
            topBar()
        } else {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                poke += 1
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { session?.playPause() },
                            onDoubleTap = { offset ->
                                val active = session ?: return@detectTapGestures
                                val width = size.width.toFloat()
                                when {
                                    offset.x < width / 3f ->
                                        active.seekTo((active.positionMs - 10_000).coerceAtLeast(0))
                                    offset.x > width * 2f / 3f ->
                                        active.seekTo(active.positionMs + 10_000)
                                    else -> active.playPause()
                                }
                                controlsVisible = true
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                deps.player.Video(
                    url = source.url,
                    resumeMs = resumeFrom,
                    onProgress = { pos, dur ->
                        deps.progress.save(args.id, args.season, args.episode, pos, dur)
                        recordRecent(pos, dur)
                    },
                    onError = { reason ->
                        playerError = reason
                        val active = session
                        val resumeAt = active?.positionMs ?: resumeFrom
                        val preferred = deps.progress.audioPreference(args.id)
                        val currentLanguage = preferred
                            ?: active?.audioTracks?.firstOrNull { it.id == active.activeAudioId }?.label
                        val candidates = ((index + 1) until sources.size).toList()
                        val sameLanguage = candidates.firstOrNull { candidate ->
                            currentLanguage != null && sources[candidate].languages.any {
                                it.equals(currentLanguage, ignoreCase = true)
                            }
                        }
                        val anyLanguage = candidates.firstOrNull()
                        when {
                            sameLanguage != null -> {
                                index = sameLanguage
                                resumeFrom = resumeAt
                            }
                            !refreshedOnce && currentLanguage != null -> {
                                refreshedOnce = true
                                resumeFrom = resumeAt
                                resolveAttempt += 1
                                failed = false
                            }
                            anyLanguage != null -> {
                                index = anyLanguage
                                resumeFrom = resumeAt
                            }
                            else -> {
                                failed = true
                                status = "All sources failed."
                            }
                        }
                    },
                    onSession = { newSession ->
                        if (newSession != null) {
                            session = newSession
                        }
                    },
                )

                val current = session
                if (current == null || current.buffering && !current.ended) Spinner(size = 44.dp)

                val controlsShown = controlsVisible && !inPictureInPicture
                AnimatedVisibility(controlsShown, enter = fadeIn(), exit = fadeOut()) {
                    Box(Modifier.fillMaxSize()) {
                        Scrim(Modifier, 0f to 0.7f, 0.22f to 0f, 0.65f to 0f, 1f to 0.88f)
                        if (!fullscreen) topBar()
                        if (current != null) {
                            PlayerControls(
                                session = current,
                                languages = buildLanguages(sources, index, current),
                                subtitles = current.subtitleTracks + externalTracks.mapIndexed { i, track ->
                                    PlayerSubtitleTrack(
                                        id = "ext:" + track.url,
                                        label = track.label ?: track.language ?: "Subtitle " + (i + 1),
                                        detail = track.language,
                                        selected = track.url == activeExternalUrl,
                                    )
                                },
                                subtitlesOn = subtitlesOn,
                                onToggleSubtitles = {
                                    subtitlesOn = !subtitlesOn
                                    deps.progress.saveSubtitlesEnabled(args.id, subtitlesOn)
                                },
                                subtitleLanguage = subtitleLang,
                                onSelectSubtitleLanguage = { language ->
                                    subtitleLang = language
                                    preferExternal = true
                                    activeExternalUrl = null
                                    cues = emptyList()
                                    subtitlesOn = true
                                    deps.progress.saveSubtitlesEnabled(args.id, true)
                                    deps.progress.saveSubtitleLanguage(language)
                                },
                                subtitlesMissing = subtitlesOn && !subtitleFetching &&
                                    current.subtitleTracks.isEmpty() && externalTracks.isEmpty(),
                                externalActive = activeExternalUrl != null,
                                externalCueCount = cues.size,
                                resolutions = buildResolutionOptions(
                                    sources = sources,
                                    index = index,
                                    session = current,
                                    probed = probedResolutions,
                                    language = activeLanguage,
                                ),
                                onSelectResolution = { option ->
                                    if (option.sourceIndex == index) {
                                        current.selectResolution(option.id ?: "auto")
                                    } else {
                                        val position = current.positionMs
                                        pendingResolution = option.label
                                        controlsVisible = true
                                        scope.launch {
                                            delay(160)
                                            resumeFrom = position
                                            index = option.sourceIndex
                                        }
                                    }
                                },
                                onSelectLanguage = { language ->
                                    deps.progress.saveAudioPreference(args.id, language.label)
                                    if (language.trackId != null) {
                                        current.selectAudio(language.trackId)
                                    } else if (language.sourceIndex != null && language.sourceIndex != index) {
                                        val targetIndex = language.sourceIndex
                                        val position = current.positionMs
                                        controlsVisible = true
                                        scope.launch {
                                            delay(160)
                                            resumeFrom = position
                                            index = targetIndex
                                        }
                                    }
                                },
                                onSelectSubtitle = { id ->
                                    if (id.startsWith("ext:")) {
                                        preferExternal = true
                                        activeExternalUrl = id.removePrefix("ext:")
                                        cues = emptyList()
                                        current.selectSubtitle("off")
                                    } else if (id == "off") {
                                        preferExternal = false
                                        activeExternalUrl = null
                                        cues = emptyList()
                                        current.selectSubtitle("off")
                                    } else {
                                        preferExternal = false
                                        activeExternalUrl = null
                                        cues = emptyList()
                                        current.selectSubtitle(id)
                                    }
                                },
                                fullscreen = fullscreen,
                                onToggleFullscreen = toggleFullscreen.takeIf { deps.player.supportsFullscreen },
                                onMenu = { menuOpen = it },
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }

                val caption = if (subtitlesOn) {
                    val position = session?.positionMs ?: 0L
                    cues.firstOrNull { position >= it.startMs && position < it.endMs }?.text
                } else null
                val captionLift by animateDpAsState(if (controlsShown) 116.dp else 40.dp)
                if (caption != null && !inPictureInPicture) {
                    val scale = when (preferences.subtitleSize) {
                        0 -> 0.8f
                        2 -> 1.25f
                        else -> 1f
                    } * if (LocalWide.current) 1.3f else 1f
                    Text(
                        caption,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        style = type.titleMedium.copy(
                            fontSize = (16 * scale).sp,
                            lineHeight = (21 * scale).sp,
                            shadow = Shadow(Color.Black, Offset(0f, 1.5f), blurRadius = 6f),
                        ),
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = captionLift),
                    )
                }

                val upcoming = nextArgs
                val upNext = upNextSeconds
                if (upcoming != null && upNext != null && !inPictureInPicture) {
                    val dismiss = {
                        upNextDismissed = true
                        upNextSeconds = null
                    }
                    UpNextCard(
                        deps, upcoming, nextEntry?.thumb ?: upcoming.cover, upNext,
                        onPlay = {
                            dismiss()
                            onPlayNext(upcoming)
                        },
                        onDismiss = dismiss,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 128.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerTopBar(label: String, episodeTitle: String, onClose: () -> Unit, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconButton(AppIcons.Back, "Close player", onClick = onClose)
        Column(Modifier.weight(1f)) {
            Text(episodeTitle, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, color = Palette.Soft, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
private fun UpNextCard(
    deps: Deps,
    upcoming: PlayerArgs,
    image: String?,
    seconds: Int,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    var drag by remember(upcoming) { mutableStateOf(Offset.Zero) }
    Column(
        modifier.width(320.dp)
            .graphicsLayer {
                translationX = drag.x
                translationY = drag.y
                alpha = 1f - (drag.getDistance() / 600f).coerceIn(0f, 0.5f)
            }
            .pointerInput(upcoming) {
                detectDragGestures(
                    onDrag = { change, amount ->
                        change.consume()
                        drag += amount
                    },
                    onDragEnd = {
                        if (abs(drag.x) > size.width * 0.3f || drag.y > size.height * 0.3f) onDismiss()
                        drag = Offset.Zero
                    },
                    onDragCancel = { drag = Offset.Zero },
                )
            }
            .pressable(Shapes.Panel, label = "Play next episode", onClick = onPlay)
            .background(Palette.Surface)
            .border(1.dp, Palette.Strong, Shapes.Panel)
            .padding(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Poster(deps, image, Modifier.width(124.dp).aspectRatio(16f / 9f))
            Column(Modifier.weight(1f)) {
                Text("Up next in ${seconds}s", color = Palette.Soft, style = type.labelMedium)
                Text(
                    upcoming.episodeTitle ?: "Episode ${upcoming.episode}",
                    style = type.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text("S${upcoming.season} E${upcoming.episode}", color = Palette.Muted, style = type.labelMedium)
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("Dismiss", Modifier.weight(1f), onClick = onDismiss)
            AppButton("Play now", Modifier.weight(1f), ButtonKind.Primary, AppIcons.Play, onClick = onPlay)
        }
    }
}
