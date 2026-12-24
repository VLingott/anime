package dev.anime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.anime.model.SearchHit
import dev.anime.source.AniListFilter
import dev.anime.source.AniListSource
import dev.anime.source.AniListTag
import dev.anime.util.AppLog
import dev.anime.util.cycleFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SearchFilters.active: Boolean
    get() = genres.isNotEmpty() || excludedGenres.isNotEmpty() || tags.isNotEmpty() || excludedTags.isNotEmpty() ||
        minScore > 0 || formats.isNotEmpty() || statuses.isNotEmpty() || season != null || seasonYear.isNotBlank()

/** The whole tag catalog has hundreds of entries, too many to step through with a remote. */
private const val TV_TAGS = 16

private fun SearchFilters.cleared() = SearchFilters(query = query, sort = sort, showFilters = showFilters)

private val SearchFilters.summary: String
    get() = buildList {
        addAll(genres)
        excludedGenres.forEach { add("not $it") }
        addAll(tags)
        excludedTags.forEach { add("not $it") }
        formats.forEach { add(titleCase(it)) }
        statuses.forEach { add(titleCase(it)) }
        season?.let { add(titleCase(it)) }
        if (seasonYear.isNotBlank()) add(seasonYear)
        if (minScore > 0) add("Score $minScore+")
    }.joinToString(" · ")

/** Survives leaving the screen, so coming back from a series keeps results and scroll position. */
internal class SearchState {
    var hits by mutableStateOf<List<SearchHit>>(emptyList())
    var loadedFilters by mutableStateOf<SearchFilters?>(null)
    var endReached by mutableStateOf(false)
    var page by mutableStateOf(1)
    var includeAdult = false
    var loadedAt = 0L
    val gridState = LazyGridState()
}

@Composable
internal fun SearchScreen(
    deps: Deps,
    state: SearchState,
    filters: SearchFilters,
    includeAdult: Boolean,
    titleLanguage: TitleLanguage,
    onFilters: (SearchFilters) -> Unit,
    onOpen: (Long) -> Unit,
    onBack: () -> Unit,
) {
    val wide = LocalWide.current
    deps.back.Back { if (filters.showFilters) onFilters(filters.copy(showFilters = false)) else onBack() }
    val focus = remember { FocusRequester() }
    val tv = LocalTv.current
    LaunchedEffect(Unit) { if (!tv) runCatching { focus.requestFocus() } }
    fun filterFor(pageNumber: Int) = AniListFilter(
        search = filters.query.trim(),
        includeAdult = includeAdult,
        genres = filters.genres,
        excludedGenres = filters.excludedGenres,
        tags = filters.tags,
        excludedTags = filters.excludedTags,
        minScore = filters.minScore.takeIf { it > 0 },
        formats = filters.formats,
        statuses = filters.statuses,
        season = filters.season,
        seasonYear = filters.seasonYear.toIntOrNull(),
        sort = filters.sort,
        page = pageNumber,
    )

    var hits by state::hits
    var loadedFilters by state::loadedFilters
    var endReached by state::endReached
    var page by state::page
    val gridState = state.gridState
    var loading by remember { mutableStateOf(true) }
    var showSkeleton by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tagCatalog by remember { mutableStateOf<List<AniListTag>>(emptyList()) }
    var tagLoading by remember { mutableStateOf(false) }
    var genreCatalog by remember { mutableStateOf(AniListSource.GENRES) }

    LaunchedEffect(filters.showFilters) {
        if (!filters.showFilters) return@LaunchedEffect
        if (tagCatalog.isNotEmpty() || tagLoading) return@LaunchedEffect
        tagLoading = true
        tagCatalog = withContext(Dispatchers.IO) {
            runCatching { deps.core.aniList.allTags(deps.core.ctx) }.getOrDefault(emptyList())
        }
        tagLoading = false
    }

    LaunchedEffect(Unit) {
        val live = withContext(Dispatchers.IO) {
            runCatching { deps.core.aniList.allGenres(deps.core.ctx) }.getOrDefault(AniListSource.GENRES)
        }
        if (live.isNotEmpty()) genreCatalog = live
    }

    val fallbackTags = remember(hits, filters.tags, filters.excludedTags) {
        val counts = hits.flatMap { it.tags }.groupingBy { it }.eachCount()
        val popular = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        (filters.tags.sorted() + filters.excludedTags.sorted() + popular).distinct()
    }

    suspend fun fetch(pageNumber: Int): List<SearchHit> = withContext(Dispatchers.IO) {
        runCatching {
            deps.core.aniList.search(
                filterFor(pageNumber),
                deps.core.ctx,
                refresh = pageNumber == 1,
            )
        }.onFailure { AppLog.w("search", "Search request failed", it) }.getOrDefault(emptyList())
    }

    LaunchedEffect(filters.copy(showFilters = false), includeAdult) {
        val requestFilters = filters.copy(showFilters = false)
        val now = System.currentTimeMillis()
        if (loadedFilters == requestFilters && state.includeAdult == includeAdult &&
            hits.isNotEmpty() && now - state.loadedAt < 5 * 60_000L
        ) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        showSkeleton = false
        loadingMore = false
        endReached = false
        error = null
        page = 1
        val cached = withContext(Dispatchers.IO) {
            runCatching { deps.core.aniList.peekPage1(filterFor(1)) }.getOrNull()
        }
        if (!cached.isNullOrEmpty()) {
            hits = cached
            loadedFilters = requestFilters
            runCatching { gridState.scrollToItem(0) }
        }
        delay(280)
        val skeletonTimer = launch {
            delay(350)
            if (hits.isEmpty()) showSkeleton = true
        }
        val result = runCatching { fetch(1) }
        skeletonTimer.cancel()
        loading = false
        showSkeleton = false
        result.onSuccess { next ->
            if (next.isEmpty() && hits.isNotEmpty() && loadedFilters == requestFilters) {
                // Refresh failed against a warm cache: keep the cached page.
                page = 2
                endReached = hits.size < 30
            } else {
                val unchanged = hits == next
                hits = next
                loadedFilters = requestFilters
                state.includeAdult = includeAdult
                state.loadedAt = System.currentTimeMillis()
                endReached = next.size < 30
                page = 2
                if (!unchanged) runCatching { gridState.scrollToItem(0) }
            }
        }.onFailure { failure ->
            if (hits.isEmpty()) error = failure.message ?: "search failed"
        }
    }

    val shownCount by rememberUpdatedState(hits.size)

    LaunchedEffect(gridState) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (!loading && !loadingMore && !endReached && hits.isNotEmpty() && last >= shownCount - 4) {
                    loadingMore = true
                    val next = runCatching { fetch(page) }
                        .onFailure { AppLog.w("search", "Next search page failed", it) }
                        .getOrDefault(emptyList())
                    val existing = hits.mapNotNull { it.externalId }.toSet()
                    hits = hits + next.filter { it.externalId !in existing }
                    page += 1
                    if (next.size < 30) endReached = true
                    loadingMore = false
                }
            }
    }

    val closeFilters = { onFilters(filters.copy(showFilters = false)) }
    val filterPanel: @Composable (Modifier) -> Unit = { panelModifier ->
        FilterPanel(
            filters = filters,
            genres = if (includeAdult) genreCatalog else genreCatalog.filterNot { it.equals(AniListSource.ADULT_GENRE, true) },
            tagCatalog = tagCatalog,
            fallbackTags = fallbackTags,
            includeAdult = includeAdult,
            loadingTags = tagLoading,
            onFilters = onFilters,
            onDone = closeFilters,
            modifier = panelModifier,
        )
    }

    val closeOnEscape = Modifier.onPreviewKeyEvent { event ->
        val close = filters.showFilters && event.type == KeyEventType.KeyDown && event.key == Key.Escape
        if (close) closeFilters()
        close
    }
    Box(Modifier.fillMaxSize().then(closeOnEscape)) {
        Row(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val side = gutter(maxWidth)
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = side).padding(top = if (wide) 28.dp else 12.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppTextField(
                            value = filters.query,
                            placeholder = "Search anime",
                            onValueChange = { onFilters(filters.copy(query = it)) },
                            modifier = Modifier.weight(1f).remembersFocus("query", first = true),
                            fieldModifier = Modifier.focusRequester(focus),
                            height = if (wide) 48.dp else 44.dp,
                            icon = AppIcons.Search,
                            imeAction = ImeAction.Search,
                        )
                        SortMenu(AniListSource.SORTS, filters.sort) { onFilters(filters.copy(sort = it)) }
                        val toggle = { onFilters(filters.copy(showFilters = !filters.showFilters)) }
                        if (wide) {
                            AppButton(
                                "Filters",
                                Modifier.remembersFocus("filters"),
                                kind = if (filters.active || filters.showFilters) ButtonKind.Primary else ButtonKind.Secondary,
                                icon = AppIcons.Filter,
                                onClick = toggle,
                            )
                        } else {
                            AppIconButton(AppIcons.Filter, "Filters", active = filters.active || filters.showFilters, onClick = toggle)
                        }
                    }
                    if (filters.active) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = side).padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                filters.summary,
                                color = Palette.Soft,
                                style = type.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            AppButton("Clear", kind = ButtonKind.Quiet, icon = AppIcons.Close) {
                                onFilters(filters.cleared())
                            }
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (wide) 340.dp else 300.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = side, end = side, top = 4.dp, bottom = 40.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp),
                    ) {
                        if (showSkeleton) items(9) { SearchCardSkeleton() }
                        items(hits, key = { it.externalId ?: it.url }) { hit ->
                            SearchCard(deps, hit, titleLanguage) { hit.externalId?.toLongOrNull()?.let(onOpen) }
                        }
                        if (loadingMore) items(3) { SearchCardSkeleton() }
                        val failure = error
                        if (failure != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState("Search failed", body = failure, icon = AppIcons.Alert)
                            }
                        } else if (!loading && !showSkeleton && hits.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState(
                                    "Nothing found",
                                    body = "Try another title" + if (filters.active) " or fewer filters." else ", or check your connection.",
                                    icon = AppIcons.Search,
                                )
                            }
                        }
                    }
                }
            }
            if (wide && filters.showFilters) {
                filterPanel(Modifier.focusZone(listOf(FocusDirection.Left)).width(380.dp).fillMaxHeight().background(Palette.Surface))
            }
        }

        if (!wide && filters.showFilters) {
            Surface(Modifier.fillMaxSize(), color = Palette.Background) {
                filterPanel(Modifier.fillMaxSize().statusBarsPadding().imePadding())
            }
        }
    }
}

@Composable
private fun SearchCard(deps: Deps, hit: SearchHit, titleLanguage: TitleLanguage, onClick: () -> Unit) {
    val height = if (LocalWide.current) 168.dp else 144.dp
    Row(
        Modifier.fillMaxWidth().remembersFocus("series-${hit.externalId}").pressable(Shapes.Card, inset = true, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.height(height).aspectRatio(2f / 3f)) {
            Poster(deps, hit.image, Modifier.fillMaxSize())
            ScoreBadge(hit.score, Modifier.align(Alignment.TopStart).padding(6.dp))
        }
        Column(Modifier.weight(1f).padding(top = 4.dp, end = 8.dp)) {
            Text(displayTitle(hit, titleLanguage), style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            listOfNotNull(seasonLabel(hit.season, hit.year), hit.studio).joinToString(" · ").ifBlank { null }?.let {
                Text(
                    it,
                    color = Palette.Soft,
                    style = type.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            (hit.genres + hit.tags).joinToString(", ").ifBlank { null }?.let {
                Text(
                    it,
                    color = Palette.Muted,
                    style = type.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            hit.snippet?.let {
                Text(
                    it.trim(),
                    color = Palette.Muted,
                    style = type.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchCardSkeleton() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Skeleton(Modifier.height(if (LocalWide.current) 168.dp else 144.dp).aspectRatio(2f / 3f))
        Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(0.8f to 16.dp, 0.5f to 12.dp, 0.65f to 12.dp, 1f to 12.dp, 0.9f to 12.dp).forEach { (width, height) ->
                Skeleton(Modifier.fillMaxWidth(width).height(height), Shapes.Pill)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterPanel(
    filters: SearchFilters,
    genres: List<String>,
    tagCatalog: List<AniListTag>,
    fallbackTags: List<String>,
    includeAdult: Boolean,
    loadingTags: Boolean,
    onFilters: (SearchFilters) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier,
) {
    val tv = LocalTv.current
    var tagQuery by remember { mutableStateOf("") }
    val tagOptions = remember(tagCatalog, fallbackTags, tagQuery, filters.tags, filters.excludedTags, includeAdult) {
        val selected = filters.tags + filters.excludedTags
        val catalog = tagCatalog.filter { includeAdult || !it.adult }.map { it.name }
        val query = tagQuery.trim()
        if (tv && query.isEmpty()) return@remember (selected + fallbackTags).distinct().take(TV_TAGS)
        val matching = (catalog.ifEmpty { fallbackTags } + selected).distinct().filter { tag ->
            query.isEmpty() || tag in selected || tag.contains(query, ignoreCase = true)
        }
        if (tv) matching.take(TV_TAGS) else matching
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Filters", style = type.titleLarge, modifier = Modifier.weight(1f))
            AppButton("Clear", kind = ButtonKind.Quiet) { onFilters(filters.cleared()) }
            AppButton("Done", Modifier.grabFocus(), kind = ButtonKind.Primary, onClick = onDone)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(
                "${if (tv) "Press" else "Tap"} a genre or tag once to include it, twice to exclude it.",
                color = Palette.Muted,
                style = type.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            FilterHeading("Genres")
            ChipFlow {
                genres.forEach { genre ->
                    Chip(genre, selected = genre in filters.genres, excluded = genre in filters.excludedGenres) {
                        val (included, excluded) = cycleFilter(filters.genres, filters.excludedGenres, genre)
                        onFilters(filters.copy(genres = included, excludedGenres = excluded))
                    }
                }
            }

            FilterHeading("Tags", if (loadingTags) "Loading…" else tagOptions.size.toString())
            AppTextField(tagQuery, "Search tags", { tagQuery = it }, icon = AppIcons.Search)
            if (tagOptions.isEmpty()) {
                Text("No tags match.", color = Palette.Muted, style = type.bodySmall, modifier = Modifier.padding(top = 10.dp))
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(140.dp),
                    state = remember(tagCatalog) { LazyGridState() },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(236.dp)
                        .clip(Shapes.Card).border(1.dp, Palette.Line, Shapes.Card),
                    contentPadding = PaddingValues(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(tagOptions, key = { it }) { tag ->
                        Chip(tag, selected = tag in filters.tags, modifier = Modifier.fillMaxWidth(), excluded = tag in filters.excludedTags) {
                            val (included, excluded) = cycleFilter(filters.tags, filters.excludedTags, tag)
                            onFilters(filters.copy(tags = included, excludedTags = excluded))
                        }
                    }
                }
            }

            FilterHeading("Minimum score", if (filters.minScore > 0) "${filters.minScore}+" else "Any")
            if (tv) ChipChoice(
                listOf(0 to "Any") + listOf(60, 70, 80, 90).map { it to "$it+" },
                filters.minScore,
            ) { onFilters(filters.copy(minScore = it)) } else Slider(
                value = filters.minScore.toFloat(),
                onValueChange = { onFilters(filters.copy(minScore = it.toInt())) },
                valueRange = 0f..100f,
                steps = 19,
                thumb = { Box(Modifier.size(20.dp).background(Palette.Ink, Shapes.Pill)) },
                track = { state ->
                    SliderDefaults.Track(
                        state,
                        Modifier.height(6.dp),
                        colors = SliderDefaults.colors(
                            activeTrackColor = Palette.Ink,
                            inactiveTrackColor = Palette.Strong,
                            activeTickColor = Color.Transparent,
                            inactiveTickColor = Color.Transparent,
                        ),
                        drawStopIndicator = null,
                        thumbTrackGapSize = 0.dp,
                    )
                },
            )

            FilterHeading("Format")
            ToggleChips(AniListSource.FORMATS, filters.formats) { onFilters(filters.copy(formats = it)) }
            FilterHeading("Status")
            ToggleChips(AniListSource.STATUSES, filters.statuses) { onFilters(filters.copy(statuses = it)) }
            FilterHeading("Season")
            ChipFlow {
                AniListSource.SEASONS.forEach { season ->
                    Chip(titleCase(season), filters.season == season) {
                        onFilters(filters.copy(season = if (filters.season == season) null else season))
                    }
                }
            }
            AppTextField(
                filters.seasonYear,
                "Year",
                { value -> onFilters(filters.copy(seasonYear = value.filter { it.isDigit() }.take(4))) },
                Modifier.padding(top = 10.dp).width(150.dp),
                keyboardType = KeyboardType.Number,
            )
        }
    }
}

@Composable
private fun FilterHeading(text: String, detail: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = type.titleMedium, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, color = Palette.Muted, style = type.bodySmall)
    }
}

@Composable
private fun ToggleChips(options: List<String>, selected: Set<String>, onChange: (Set<String>) -> Unit) {
    ChipFlow {
        options.forEach { option ->
            Chip(titleCase(option), option in selected) {
                onChange(if (option in selected) selected - option else selected + option)
            }
        }
    }
}
