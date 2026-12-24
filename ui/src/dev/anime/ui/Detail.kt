package dev.anime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.anime.download.DownloadItem
import dev.anime.download.DownloadRequest
import dev.anime.download.DownloadState
import dev.anime.download.downloadKey
import dev.anime.model.DetailCharacter
import dev.anime.model.DetailResult
import dev.anime.source.TvmazeEpisode
import dev.anime.util.AppLog
import dev.anime.util.absoluteEpisodeIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun seasonName(number: Int): String = when (number) {
    0 -> "Specials"
    in 1900..2099 -> number.toString()
    else -> "Season $number"
}

@Composable
internal fun DetailScreen(
    deps: Deps,
    id: Long,
    refreshTick: Int,
    preferences: Preferences,
    onBack: () -> Unit,
    onPlay: (PlayerArgs) -> Unit,
    onGenre: (String) -> Unit,
    onTag: (String) -> Unit,
) {
    val cached = remember(id) { deps.core.series.peek(id) }
    var detail by remember(id) { mutableStateOf(cached?.detail) }
    var seasons by remember(id) { mutableStateOf(cached?.seasons.orEmpty()) }
    var loading by remember(id) { mutableStateOf(cached == null) }
    var showSkeleton by remember(id) { mutableStateOf(false) }
    var refreshing by remember(id) { mutableStateOf(false) }
    var refreshTickLocal by remember(id) { mutableIntStateOf(0) }
    var showDesc by remember(id) { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    deps.back.Back { onBack() }

    LaunchedEffect(id, refreshTickLocal) {
        if (cached == null) loading = true
        refreshing = true
        val skeletonTimer = launch {
            delay(350)
            if (loading) showSkeleton = true
        }
        val view = withContext(Dispatchers.IO) {
            runCatching {
                deps.core.series.load(id, deps.core.ctx, refresh = cached != null) {
                    detail = it
                    loading = false
                }
            }
                .onFailure { AppLog.w("series", "Could not load series $id", it) }
                .getOrNull()
        }
        skeletonTimer.cancel()
        detail = view?.detail ?: detail
        seasons = view?.seasons ?: seasons
        loading = false
        refreshing = false
        showSkeleton = false
    }

    if (loading) {
        if (showSkeleton) DetailSkeleton()
        AppIconButton(AppIcons.Back, "Back", Modifier.statusBarsPadding().padding(12.dp), onClick = onBack)
        return
    }
    val d = detail ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                "Couldn't load this series",
                body = "Check your connection and try again.",
                icon = AppIcons.Alert,
                action = "Retry",
                onAction = { refreshTickLocal += 1 },
            )
        }
        AppIconButton(AppIcons.Back, "Back", Modifier.statusBarsPadding().padding(12.dp), onClick = onBack)
        return
    }

    val lastPlayed = remember(id, refreshTick) { deps.progress.last(id) }
    val playTarget: Pair<Int, Int>? = run {
        val resume = lastPlayed
        val resumable = resume != null && seasons.any { (season, eps) ->
            season == resume.season && eps.any { it.number == resume.episode }
        }
        when {
            resumable -> resume!!.season to resume.episode
            seasons.isNotEmpty() -> seasons.first().let { (season, eps) -> season to (eps.firstOrNull()?.number ?: 1) }
            d.format == "MOVIE" -> 1 to 1
            else -> null
        }
    }

    LaunchedEffect(id, playTarget) {
        val target = playTarget ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                deps.core.playback.play(
                    id.toString(),
                    target.first,
                    target.second,
                    absoluteEpisode = absoluteEpisodeIndex(seasons, target.first, target.second),
                    episodeTitle = seasons.firstOrNull { it.first == target.first }
                        ?.second?.firstOrNull { it.number == target.second }?.title,
                )
            }.onFailure { AppLog.w("playback", "Prewarm failed for $id S${target.first} E${target.second}", it) }
        }
    }

    val downloads = deps.core.downloads
    val downloadItems by downloads.items.collectAsState()
    val downloadsByKey = remember(downloadItems) { downloadItems.associateBy { it.key } }
    val title = displayTitle(d, preferences.titleLanguage)
    fun requestFor(season: Int, episode: Int, episodeTitle: String?) = downloadRequest(
        deps, id, title, d.coverImage, d.averageScore, season, episode,
        episodeTitle, absoluteEpisodeIndex(seasons, season, episode),
    )
    fun play(season: Int, episode: Int) = onPlay(
        PlayerArgs(
            id = id,
            season = season,
            episode = episode,
            title = title,
            cover = d.coverImage,
            score = d.averageScore,
            episodeTitle = seasons.firstOrNull { it.first == season }?.second?.firstOrNull { it.number == episode }?.title,
            absoluteEpisode = absoluteEpisodeIndex(seasons, season, episode),
        ),
    )

    var chosenSeason by rememberSaveable(id) { mutableStateOf<Int?>(null) }
    val season = seasons.firstOrNull { it.first == (chosenSeason ?: playTarget?.first) } ?: seasons.firstOrNull()
    val scrolled by remember(id) {
        derivedStateOf { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 420 }
    }
    val playLabel = playTarget?.let { (targetSeason, targetEpisode) ->
        val verb = if (lastPlayed != null) "Resume" else "Play"
        if (seasons.isEmpty()) verb else "$verb S$targetSeason E$targetEpisode"
    }

    val tv = LocalTv.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = LocalWide.current
        val side = gutter(maxWidth)
        LazyVerticalGrid(
            columns = if (wide) GridCells.Adaptive(250.dp) else GridCells.Fixed(1),
            state = gridState,
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(start = side, end = side, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(if (wide) 26.dp else 4.dp),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                DetailHeader(deps, d, title, side, onGenre, onTag, onDescription = { showDesc = true }) {
                    playTarget?.let { (targetSeason, targetEpisode) ->
                        AppButton(playLabel.orEmpty(), Modifier.remembersFocus("play", first = true), kind = ButtonKind.Primary, icon = AppIcons.Play, large = true) {
                            play(targetSeason, targetEpisode)
                        }
                    }
                    if (d.format == "MOVIE" && seasons.isEmpty()) {
                        MovieDownloadButton(downloads, downloadsByKey[downloadKey(id, 1, 1)]) { requestFor(1, 1, null) }
                    }
                    d.siteUrl?.takeIf { !tv }?.let { url ->
                        AppIconButton(AppIcons.External, "Open on AniList", size = 48.dp) { deps.openUrl(url) }
                    }
                }
            }

            val characters: LazyGridScope.() -> Unit = {
                if (d.characters.isNotEmpty()) item(key = "characters", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = if (wide) 0.dp else 20.dp)) {
                        Text("Characters", style = type.titleLarge, modifier = Modifier.padding(bottom = 14.dp))
                        Strip(spacing = 16.dp) {
                            items(d.characters.take(18)) { Character(deps, it) }
                        }
                    }
                }
            }

            if (!tv) characters()

            if (seasons.isEmpty() && d.format != "MOVIE") {
                item(key = "no-episodes", span = { GridItemSpan(maxLineSpan) }) {
                    if (refreshing) {
                        Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { Spinner() }
                    } else {
                        EmptyState("Episodes unavailable", action = "Retry", onAction = { refreshTickLocal += 1 })
                    }
                }
            }

            if (season != null) {
                val (seasonNumber, episodes) = season
                item(key = "seasons", span = { GridItemSpan(maxLineSpan) }) {
                    SeasonHeader(
                        seasons = seasons.map { it.first },
                        current = seasonNumber,
                        onSeason = { chosenSeason = it },
                    ) {
                        val numbered = episodes.filter { it.number != null }
                        val states = numbered.associateWith { downloadsByKey[downloadKey(id, seasonNumber, it.number!!)]?.state }
                        val missing = numbered.filter { states[it] == null || states[it] == DownloadState.FAILED }
                        val saved = states.values.count { it == DownloadState.DONE }
                        when {
                            missing.isNotEmpty() -> AppButton(
                                if (saved == 0) "Download season" else "Download ${missing.size} more",
                                icon = AppIcons.Download,
                            ) { downloads.enqueue(missing.map { requestFor(seasonNumber, it.number!!, it.title) }) }
                            numbered.isNotEmpty() -> Row(
                                Modifier.height(40.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (saved == numbered.size) Icon(AppIcons.Check, null, Modifier.size(18.dp)) else Spinner(size = 18.dp)
                                Text(
                                    if (saved == numbered.size) "Season saved" else "Saving $saved of ${numbered.size}",
                                    color = Palette.Soft,
                                    style = type.labelLarge,
                                )
                            }
                        }
                    }
                }
                items(episodes, key = { "$seasonNumber-${it.number}-${it.title}" }) { episode ->
                    val number = episode.number
                    val saved = number?.let { downloadsByKey[downloadKey(id, seasonNumber, it)] }
                    EpisodeCell(
                        deps, id, seasonNumber, episode, d.bannerImage ?: d.coverImage,
                        saved = saved,
                        options = {
                            val action = number?.let {
                                downloadAction(downloads, saved) { requestFor(seasonNumber, number, episode.title) }
                            }
                            listOfNotNull(Option("Play", AppIcons.Play) { play(seasonNumber, number ?: 0) }, action)
                        },
                        download = {
                            if (number != null) {
                                DownloadButton(
                                    downloads,
                                    saved,
                                    request = { requestFor(seasonNumber, number, episode.title) },
                                )
                            }
                        },
                        onClick = { play(seasonNumber, number ?: 0) },
                    )
                }
            }
            if (tv) characters()
        }

        if (!tv) Box(Modifier.fillMaxWidth()) {
            Column {
                AnimatedVisibility(scrolled, enter = fadeIn(), exit = fadeOut()) {
                    Box(
                        Modifier.fillMaxWidth().background(
                            Brush.verticalGradient(0f to Color.Black, 0.8f to Color.Black, 1f to Color.Transparent),
                        ).statusBarsPadding().height(88.dp),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIconButton(AppIcons.Back, "Back", onClick = onBack)
                if (scrolled) {
                    Text(title, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    playTarget?.let { (targetSeason, targetEpisode) ->
                        AppIconButton(AppIcons.Play, playLabel.orEmpty(), active = true) { play(targetSeason, targetEpisode) }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                AppIconButton(AppIcons.Language, "Title language: ${preferences.titleLanguage.label}") {
                    preferences.titleLanguage = preferences.titleLanguage.next
                }
            }
        }
    }

    if (showDesc) {
        AppDialog(
            title = title,
            onDismiss = { showDesc = false },
            maxWidth = 620.dp,
            actions = { AppButton("Close", Modifier.grabFocus()) { showDesc = false } },
        ) {
            Text(d.description.orEmpty(), color = Palette.Soft, style = type.bodyLarge)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailHeader(
    deps: Deps,
    d: DetailResult,
    title: String,
    side: Dp,
    onGenre: (String) -> Unit,
    onTag: (String) -> Unit,
    onDescription: () -> Unit,
    actions: @Composable () -> Unit,
) {
    val wide = LocalWide.current
    val tv = LocalTv.current

    val heading: @Composable () -> Unit = {
        Text(
            title,
            style = if (wide) type.displayMedium else type.displaySmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = if (d.siteUrl == null || tv) Modifier
            else Modifier.pressable(Shapes.Image, label = "Open on AniList") { d.siteUrl?.let(deps.openUrl) },
        )
        FlowRow(
            Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ScoreBadge(d.averageScore, Modifier.align(Alignment.CenterVertically))
            Text(
                modifier = Modifier.align(Alignment.CenterVertically),
                text = listOfNotNull(
                    seasonLabel(d.season, d.seasonYear),
                    d.studios.firstOrNull(),
                    d.format?.let(::titleCase),
                    d.status?.let(::titleCase),
                ).joinToString(" · "),
                color = Palette.Soft,
                style = type.bodySmall,
                maxLines = 2,
            )
        }
    }
    val body: @Composable () -> Unit = {
        d.description?.takeIf { it.isNotBlank() }?.let { description ->
            Text(
                description,
                color = Palette.Soft,
                style = type.bodyMedium,
                maxLines = if (wide) 4 else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.remembersFocus("description")
                    .pressable(Shapes.Image, label = "Read full description", inset = true, onClick = onDescription),
            )
        }
        val tags = d.tags.filter { it.rank > 50 }.sortedByDescending { it.rank }.take(14).map { it.name }
        if (d.genres.isNotEmpty() || tags.isNotEmpty()) {
            Strip(Modifier.padding(top = 16.dp), spacing = 8.dp) {
                items(d.genres) { genre -> Chip(genre, selected = false) { onGenre(genre) } }
                items(tags) { tag -> Chip(tag, selected = false) { onTag(tag) } }
            }
        }
    }

    Box(Modifier.bleed(side)) {
        Box(Modifier.fillMaxWidth().height(if (tv) 300.dp else if (wide) 400.dp else 300.dp)) {
            deps.images.Image(d.bannerImage ?: d.coverImage, Modifier.fillMaxSize(), ContentScale.Crop)
            Scrim(Modifier, 0f to 0.55f, 0.35f to 0.35f, 1f to 1f)
        }
        if (wide) {
            Row(
                Modifier.padding(start = side, end = side, top = if (tv) 48.dp else 150.dp),
                horizontalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                Poster(deps, d.coverImage, Modifier.width(if (tv) 200.dp else 236.dp).aspectRatio(2f / 3f), Shapes.Card)
                Column(Modifier.weight(1f).padding(top = 24.dp)) {
                    heading()
                    Row(
                        Modifier.revealsAbove(280.dp).padding(top = 22.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { actions() }
                    body()
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = side).padding(top = 96.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                    Poster(deps, d.coverImage, Modifier.width(116.dp).aspectRatio(2f / 3f))
                    Column(Modifier.weight(1f)) { heading() }
                }
                Row(
                    Modifier.padding(top = 18.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { actions() }
                body()
            }
        }
    }
}

@Composable
private fun Character(deps: Deps, character: DetailCharacter) {
    val size = if (LocalWide.current) 92.dp else 76.dp
    val open = character.id?.let { { deps.openUrl("https://anilist.co/character/$it") } }
    Column(
        Modifier.width(size).then(if (LocalTv.current) Modifier.focusFrame(Shapes.Image).focusable().padding(4.dp) else if (open != null) Modifier.pressable(Shapes.Image, label = "Open on AniList", onClick = open) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Poster(deps, character.image, Modifier.fillMaxWidth().aspectRatio(1f), Shapes.Pill)
        Text(
            character.name,
            color = Palette.Soft,
            style = type.labelMedium,
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun SeasonHeader(seasons: List<Int>, current: Int, onSeason: (Int) -> Unit, action: @Composable () -> Unit) {
    val wide = LocalWide.current
    val tabs: @Composable (Modifier) -> Unit = { modifier ->
        if (seasons.size == 1) {
            Text(seasonName(current), style = type.titleLarge, modifier = modifier)
        } else {
            Strip(modifier, spacing = 8.dp) {
                items(seasons) { Chip(seasonName(it), it == current) { onSeason(it) } }
            }
        }
    }
    if (wide || seasons.size == 1) {
        Row(
            Modifier.fillMaxWidth().padding(top = if (wide) 6.dp else 20.dp, bottom = if (wide) 0.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs(Modifier.weight(1f))
            if (LocalTv.current) Text("Hold OK for options", color = Palette.Muted, style = type.labelMedium)
            action()
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp)) {
            tabs(Modifier)
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(seasonName(current), style = type.titleLarge, modifier = Modifier.weight(1f))
                action()
            }
        }
    }
}

@Composable
private fun EpisodeCell(
    deps: Deps,
    id: Long,
    season: Int,
    episode: TvmazeEpisode,
    fallbackImage: String?,
    saved: DownloadItem?,
    options: () -> List<Option>,
    download: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val wide = LocalWide.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val number = episode.number ?: 0
    val tv = LocalTv.current
    var choosing by remember { mutableStateOf(false) }
    if (choosing) OptionsDialog(episode.title ?: "Episode $number", options()) { choosing = false }
    val thumb: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.aspectRatio(16f / 9f).clip(Shapes.Image).background(Palette.Raised)) {
            deps.images.Image(episode.thumb ?: fallbackImage, Modifier.fillMaxSize(), ContentScale.Crop)
            if (hovered) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Play, null, Modifier.size(38.dp))
                }
            }
            deps.progress.fraction(id, season, number)?.let {
                ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(8.dp), height = 4.dp)
            }
        }
    }
    val caption: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Text(
                "Episode $number" + (if (tv) saved?.let { " · ${downloadLabel(it)}" }.orEmpty() else "") + episode.airdate?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                color = Palette.Muted,
                style = type.labelMedium,
                maxLines = 1,
            )
            Text(
                episode.title ?: "Episode ${episode.number}",
                style = type.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
    val press = Modifier.remembersFocus("episode-$season-$number").hoverable(interaction).pressable(
        Shapes.Image,
        label = "Play",
        inset = true,
        longClickLabel = "Options".takeIf { tv },
        onLongClick = if (tv) ({ choosing = true }) else null,
        onClick = onClick,
    )
    if (wide) {
        Column(press) {
            thumb(Modifier.fillMaxWidth())
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                caption(Modifier.weight(1f))
                if (!tv) download()
            }
        }
    } else {
        Row(
            press.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            thumb(Modifier.width(132.dp))
            caption(Modifier.weight(1f))
            download()
        }
    }
}

@Composable
private fun DetailSkeleton() {
    val wide = LocalWide.current
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = if (wide) 32.dp else 16.dp)
            .padding(top = if (wide) 150.dp else 96.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(if (wide) 36.dp else 16.dp)) {
            Skeleton(Modifier.width(if (wide) 236.dp else 116.dp).aspectRatio(2f / 3f), Shapes.Card)
            Column(Modifier.weight(1f).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Skeleton(Modifier.fillMaxWidth(0.6f).height(if (wide) 40.dp else 26.dp))
                Skeleton(Modifier.fillMaxWidth(0.35f).height(14.dp), Shapes.Pill)
                Skeleton(Modifier.width(170.dp).height(48.dp), Shapes.Pill)
                if (wide) listOf(1f, 0.95f, 0.7f).forEach { Skeleton(Modifier.fillMaxWidth(it).height(14.dp), Shapes.Pill) }
            }
        }
        Row(Modifier.padding(top = 40.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            repeat(if (wide) 4 else 2) { Skeleton(Modifier.weight(1f).aspectRatio(16f / 9f)) }
        }
    }
}

@Composable
private fun MovieDownloadButton(manager: dev.anime.download.DownloadManager, item: DownloadItem?, request: () -> DownloadRequest) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        DownloadButton(manager, item, request, size = 48.dp)
        Text(
            item?.let(::downloadLabel) ?: "Download movie",
            color = Palette.Soft,
            style = type.labelLarge,
        )
    }
}
