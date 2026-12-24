package dev.anime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.anime.store.RecentSeries
import dev.anime.util.AppLog
import dev.anime.util.absoluteEpisodeIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class HomeSort(val label: String) {
    RECENT("Recently watched"),
    TITLE("Title"),
    RATING("Rating"),
}

private data class RecentEntry(
    val recent: RecentSeries,
    val title: String,
    val cover: String?,
    val banner: String?,
    val episodeTitle: String?,
    val score: Double?,
    val fraction: Float?,
    val newEpisodes: Boolean,
    val fullyWatched: Boolean,
) {
    val episodeLabel: String get() = "S${recent.season} E${recent.episode}"
    val showNew: Boolean get() = newEpisodes && !fullyWatched
    val timeLeft: String?
        get() {
            val minutes = (recent.durationMs - recent.positionMs) / 60_000
            return if (recent.durationMs > 0 && minutes > 0) "$minutes min left" else null
        }
}

/** Series metadata is only read on IO ([withCachedDetail]); the sync pass is cheap. */
private fun buildRecentEntries(
    deps: Deps,
    recents: List<RecentSeries>,
    titleLanguage: TitleLanguage,
    withCachedDetail: Boolean,
): List<RecentEntry> = recents.map { recent ->
    val view = if (withCachedDetail) deps.core.series.peek(recent.id) else null
    val seasons = view?.seasons
    val fraction = deps.progress.fraction(recent.id, recent.season, recent.episode)
        ?: recent.positionMs.toFloat().div(recent.durationMs.toFloat()).takeIf { recent.durationMs > 0 }
    val total = seasons?.sumOf { (_, episodes) -> episodes.count { it.number != null } } ?: 0
    val watched = recent.absoluteEpisode
        ?: seasons?.let { absoluteEpisodeIndex(it, recent.season, recent.episode) }
    RecentEntry(
        recent = recent,
        title = displayTitle(recent, titleLanguage, view?.detail),
        cover = recent.cover ?: view?.detail?.coverImage,
        banner = view?.detail?.bannerImage,
        episodeTitle = recent.episodeTitle ?: seasons?.firstOrNull { it.first == recent.season }?.second
            ?.firstOrNull { it.number == recent.episode }?.title,
        score = recent.score ?: view?.detail?.averageScore,
        fraction = fraction,
        newEpisodes = total > 0 && watched != null && total > watched,
        fullyWatched = total > 0 && watched == total && (fraction ?: 0f) >= 0.95f,
    )
}

private fun List<RecentEntry>.sortedFor(sort: HomeSort): List<RecentEntry> {
    val unfinishedFirst = compareBy<RecentEntry> { it.fullyWatched }
    return sortedWith(
        when (sort) {
            HomeSort.RECENT -> unfinishedFirst.thenByDescending { it.recent.updatedAt }
            HomeSort.TITLE -> unfinishedFirst.thenBy { it.title.lowercase() }
            HomeSort.RATING -> unfinishedFirst.thenByDescending { it.score ?: -1.0 }
        },
    )
}

@Composable
internal fun HomeScreen(
    deps: Deps,
    refreshTick: Int,
    titleLanguage: TitleLanguage,
    onSearch: () -> Unit,
    onOpen: (Long) -> Unit,
    onResume: (RecentSeries) -> Unit,
) {
    var localTick by remember { mutableIntStateOf(0) }
    val recents = remember(refreshTick, localTick) { deps.recents?.list().orEmpty() }
    var sort by remember { mutableStateOf(HomeSort.RECENT) }
    var pendingRemoval by remember { mutableStateOf<RecentSeries?>(null) }

    var lastRecentRefresh by remember { mutableLongStateOf(0L) }
    LaunchedEffect(refreshTick, recents.map { it.id }) {
        val now = System.currentTimeMillis()
        if (recents.isEmpty() || now - lastRecentRefresh < 10 * 60_000L) return@LaunchedEffect
        lastRecentRefresh = now
        withContext(Dispatchers.IO) {
            for (recent in recents.take(10)) {
                val view = runCatching { deps.core.series.load(recent.id, deps.core.ctx) }
                    .onFailure { AppLog.w("series", "Recent metadata refresh failed for " + recent.id, it) }
                    .getOrNull() ?: continue
                if (view.detail.status.equals("RELEASING", ignoreCase = true)) {
                    runCatching { deps.core.series.load(recent.id, deps.core.ctx, refresh = true) }
                        .onFailure { AppLog.w("series", "Recent episode refresh failed for " + recent.id, it) }
                }
            }
        }
        localTick += 1
    }

    val entries by produceState(
        remember { buildRecentEntries(deps, recents, titleLanguage, withCachedDetail = false) },
        recents, titleLanguage, localTick, refreshTick,
    ) {
        value = withContext(Dispatchers.IO) { buildRecentEntries(deps, recents, titleLanguage, withCachedDetail = true) }
    }
    val featured = remember(entries) { entries.sortedFor(HomeSort.RECENT).firstOrNull() }
    val rest = remember(entries, sort, featured) { entries.sortedFor(sort).filter { it !== featured } }

    if (featured == null) {
        Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.Center) {
            EmptyState(
                "Nothing watched yet",
                body = "Search for a series to start. What you watch shows up here.",
                icon = AppIcons.PlayOutline,
                action = "Find something to watch",
                onAction = onSearch,
            )
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = LocalWide.current
            val side = gutter(maxWidth)
            LazyVerticalGrid(
                columns = if (wide) GridCells.Adaptive(168.dp) else GridCells.Fixed(1),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = side, end = side, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(if (wide) 28.dp else 8.dp),
            ) {
                item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                    Featured(
                        deps, featured, side,
                        onResume = { onResume(featured.recent) },
                        onOpen = { onOpen(featured.recent.id) },
                        onRemove = { pendingRemoval = featured.recent },
                    )
                }
                if (rest.isNotEmpty()) {
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = if (wide) 0.dp else 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Continue watching", style = type.titleLarge, modifier = Modifier.weight(1f))
                            if (LocalTv.current) {
                                Text("Hold OK for options", color = Palette.Muted, style = type.labelMedium, modifier = Modifier.padding(end = 16.dp))
                            }
                            SortMenu(HomeSort.entries.map { it to it.label }, sort) { sort = it }
                        }
                    }
                }
                items(rest, key = { it.recent.id }) { entry ->
                    val resume = { onResume(entry.recent) }
                    val open = { onOpen(entry.recent.id) }
                    val remove = { pendingRemoval = entry.recent }
                    if (wide) RecentCard(deps, entry, resume, open, remove) else RecentRow(deps, entry, resume, open, remove)
                }
            }
        }
    }

    pendingRemoval?.let { removal ->
        ConfirmDialog(
            title = "Remove from history?",
            body = "Watch progress and history for ${removal.title} will be deleted.",
            confirm = "Remove",
            onConfirm = {
                deps.recents?.remove(removal.id)
                deps.progress.removeSeries(removal.id)
                localTick += 1
            },
            onDismiss = { pendingRemoval = null },
        )
    }
}

@Composable
private fun Featured(
    deps: Deps,
    entry: RecentEntry,
    side: androidx.compose.ui.unit.Dp,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val wide = LocalWide.current
    val height = if (LocalTv.current) 380.dp else if (wide) 440.dp else 460.dp
    Box(Modifier.bleed(side).height(height)) {
        deps.images.Image(
            if (wide) entry.banner ?: entry.cover else entry.cover ?: entry.banner,
            Modifier.fillMaxSize(),
            ContentScale.Crop,
        )
        Scrim(Modifier, 0f to 0.45f, 0.3f to 0.1f, 0.65f to 0.65f, 1f to 1f)
        if (wide) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.75f), 0.6f to Color.Transparent),
                ),
            )
        }
        Column(
            Modifier.align(Alignment.BottomStart).padding(horizontal = side).padding(bottom = 12.dp).widthIn(max = 640.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (entry.showNew) Tag("New episodes")
                ScoreBadge(entry.score)
            }
            Text(
                entry.title,
                style = if (wide) type.displayMedium else type.displaySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                listOfNotNull(entry.episodeLabel, entry.episodeTitle).joinToString(" · "),
                color = Palette.Soft,
                style = type.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            entry.fraction?.let { fraction ->
                Row(
                    Modifier.padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProgressLine(fraction, Modifier.width(if (wide) 280.dp else 180.dp), height = 4.dp)
                    entry.timeLeft?.let { Text(it, color = Palette.Soft, style = type.labelMedium) }
                }
            }
            Row(Modifier.revealsAbove(height).padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton(
                    if (entry.fraction != null) "Resume" else "Play",
                    Modifier.remembersFocus("series-${entry.recent.id}").remembersFocus("resume", first = true),
                    kind = ButtonKind.Primary, icon = AppIcons.Play, large = true, onClick = onResume,
                )
                AppButton("Episodes", Modifier.remembersFocus("episodes"), icon = AppIcons.Info, large = true, onClick = onOpen)
                AppIconButton(AppIcons.Close, "Remove from history", size = 48.dp, onClick = onRemove)
            }
        }
    }
}

@Composable
private fun RecentCard(deps: Deps, entry: RecentEntry, onResume: () -> Unit, onOpen: () -> Unit, onRemove: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tv = LocalTv.current
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        OptionsDialog(
            entry.title,
            listOf(
                Option("Resume ${entry.episodeLabel}", AppIcons.Play, run = onResume),
                Option("Episodes", AppIcons.Info, run = onOpen),
                Option("Remove from history", AppIcons.Close, danger = true, run = onRemove),
            ),
        ) { choosing = false }
    }
    Column(
        Modifier.remembersFocus("series-${entry.recent.id}").hoverable(interaction).pressable(
            Shapes.Image,
            label = "Resume",
            inset = true,
            longClickLabel = if (tv) "Options" else "Remove from history",
            onLongClick = if (tv) ({ choosing = true }) else onRemove,
            onClick = onResume,
        ),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(Shapes.Image)) {
            Poster(deps, entry.cover, Modifier.fillMaxSize())
            Scrim(Modifier, 0.6f to 0f, 1f to 0.7f)
            if (hovered) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Play, null, Modifier.size(44.dp), tint = Palette.Ink)
                }
                Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppIconButton(AppIcons.Info, "Episodes", size = 36.dp, onClick = onOpen)
                    AppIconButton(AppIcons.Close, "Remove from history", size = 36.dp, onClick = onRemove)
                }
            } else {
                ScoreBadge(entry.score, Modifier.align(Alignment.TopStart).padding(8.dp))
                if (entry.showNew) Tag("New", Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
            entry.fraction?.let {
                ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(10.dp), height = 4.dp)
            }
        }
        Text(
            entry.title,
            style = type.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(
            listOfNotNull(entry.episodeLabel, entry.timeLeft).joinToString(" · "),
            color = Palette.Muted,
            style = type.bodySmall,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun RecentRow(deps: Deps, entry: RecentEntry, onResume: () -> Unit, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .pressable(
                Shapes.Card,
                label = "Resume",
                longClickLabel = "Remove from history",
                onLongClick = onRemove,
                onClick = onResume,
            )
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Poster(deps, entry.cover, Modifier.width(68.dp).aspectRatio(2f / 3f))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(
                Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    listOfNotNull(entry.episodeLabel, entry.timeLeft).joinToString(" · "),
                    color = Palette.Muted,
                    style = type.bodySmall,
                )
                ScoreBadge(entry.score)
                if (entry.showNew) Tag("New")
            }
            entry.fraction?.let { ProgressLine(it, Modifier.padding(top = 10.dp)) }
        }
        AppIconButton(AppIcons.Info, "Episodes", container = Color.Transparent, tint = Palette.Soft, onClick = onOpen)
    }
}
