package dev.anime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.anime.download.DownloadState
import dev.anime.source.AniListSource
import dev.anime.util.absoluteEpisodeIndex
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal data class PlayerArgs(
    val id: Long,
    val season: Int,
    val episode: Int,
    val title: String,
    val cover: String?,
    val score: Double? = null,
    val episodeTitle: String? = null,
    val absoluteEpisode: Int? = null,
)

private val PlayerArgsSaver = listSaver<PlayerArgs?, String>(
    save = { args ->
        if (args == null) emptyList()
        else listOf(
            args.id.toString(),
            args.season.toString(),
            args.episode.toString(),
            args.title,
            args.cover.orEmpty(),
            args.score?.toString().orEmpty(),
            args.episodeTitle.orEmpty(),
            args.absoluteEpisode?.toString().orEmpty(),
        )
    },
    restore = { values ->
        if (values.size < 8) null
        else PlayerArgs(
            id = values[0].toLongOrNull() ?: return@listSaver null,
            season = values[1].toIntOrNull() ?: 1,
            episode = values[2].toIntOrNull() ?: 1,
            title = values[3],
            cover = values[4].ifBlank { null },
            score = values[5].toDoubleOrNull(),
            episodeTitle = values[6].ifBlank { null },
            absoluteEpisode = values[7].toIntOrNull(),
        )
    },
)

private enum class Section(val label: String, val icon: ImageVector) {
    HOME("Home", AppIcons.Home),
    SEARCH("Search", AppIcons.Search),
    DOWNLOADS("Downloads", AppIcons.Download),
    SETTINGS("Settings", AppIcons.Settings),
}

@Composable
fun App(deps: Deps) {
    LaunchedEffect(Unit) { deps.updateChecker.checkForUpdates() }
    AnimeTheme(deps.fontFamily) {
        Surface(Modifier.fillMaxSize(), color = Palette.Background, contentColor = Palette.Ink) {
            var keyboardUse by remember { mutableStateOf(deps.tv) }
            BoxWithConstraints(
                Modifier.fillMaxSize()
                    .onPreviewKeyEvent {
                        if (it.key == Key.Tab) keyboardUse = true
                        false
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) keyboardUse = deps.tv
                            }
                        }
                    },
            ) {
                CompositionLocalProvider(
                    LocalWide provides (maxWidth >= WideBreakpoint),
                    LocalKeyboardUse provides keyboardUse,
                    LocalTv provides deps.tv,
                ) {
                    AppContent(deps)
                    UpdatePrompt(deps.updateChecker)
                }
            }
        }
    }
}

@Composable
private fun UpdatePrompt(checker: UpdateChecker) {
    val updateState by checker.state.collectAsState()
    updateState?.let { state ->
        UpdateDialog(
            state = state,
            onInstall = checker::install,
            onRetry = { checker.checkForUpdates(manual = true) },
            onDismiss = checker::dismiss,
        )
    }
}

@Composable
private fun AppContent(deps: Deps) {
    val preferences = remember { Preferences(deps.progress, deps.core.playback) }
    var filters by remember { mutableStateOf(SearchFilters()) }
    val searchState = remember { SearchState() }
    var section by rememberSaveable { mutableStateOf(Section.HOME) }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var player by rememberSaveable(stateSaver = PlayerArgsSaver) { mutableStateOf<PlayerArgs?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var visit by remember { mutableIntStateOf(0) }
    val saved = rememberSaveableStateHolder()
    val focusMemories = remember { HashMap<String, FocusMemory>() }
    val screen = selected?.let { "series-$it" } ?: section.name

    fun closeSeries() {
        if (selected == null) return
        saved.removeState(screen)
        focusMemories.remove(screen)
        selected = null
    }

    val currentPlayer = player
    if (currentPlayer != null) {
        PlayerOverlay(
            deps = deps,
            args = currentPlayer,
            preferences = preferences,
            onClose = { player = null; refreshTick++ },
            onPlayNext = { next -> player = next },
        )
        return
    }

    fun search(next: SearchFilters) {
        filters = next
        closeSeries()
        focusMemories.remove(Section.SEARCH.name)
        section = Section.SEARCH
    }

    Shell(
        deps = deps,
        section = section,
        showBar = selected == null,
        memory = focusMemories.getOrPut(screen) { FocusMemory() },
        screen = screen,
        visit = visit,
        onSection = {
            closeSeries()
            section = it
            visit++
        },
    ) {
        saved.SaveableStateProvider(screen) {
            val open = selected
            when {
                open != null -> DetailScreen(
                    deps = deps,
                    id = open,
                    refreshTick = refreshTick,
                    preferences = preferences,
                    onBack = { closeSeries() },
                    onPlay = { player = it },
                    onGenre = { search(SearchFilters(genres = setOf(it))) },
                    onTag = { search(SearchFilters(tags = setOf(it))) },
                )
                section == Section.SEARCH -> SearchScreen(
                    deps = deps,
                    state = searchState,
                    filters = filters,
                    includeAdult = !preferences.hideAdult,
                    titleLanguage = preferences.titleLanguage,
                    onFilters = { filters = it },
                    onOpen = { selected = it },
                    onBack = { section = Section.HOME },
                )
                section == Section.DOWNLOADS -> DownloadsScreen(
                    deps = deps,
                    onBack = { section = Section.HOME },
                    onSearch = { section = Section.SEARCH },
                    onPlay = { item ->
                        player = PlayerArgs(
                            id = item.id,
                            season = item.season,
                            episode = item.episode,
                            title = item.title,
                            cover = item.cover,
                            score = item.score,
                            episodeTitle = item.episodeTitle,
                            absoluteEpisode = item.absoluteEpisode,
                        )
                    },
                )
                section == Section.SETTINGS -> SettingsScreen(
                    deps = deps,
                    preferences = preferences,
                    onHideAdult = { hide ->
                        preferences.hideAdult = hide
                        if (hide) filters = filters.withoutAdult()
                    },
                    onDownloads = { section = Section.DOWNLOADS },
                    onBack = { section = Section.HOME },
                )
                else -> HomeScreen(
                    deps = deps,
                    refreshTick = refreshTick,
                    titleLanguage = preferences.titleLanguage,
                    onSearch = { section = Section.SEARCH },
                    onOpen = { selected = it },
                    onResume = { recent ->
                        val view = deps.core.series.peek(recent.id)
                        player = PlayerArgs(
                            id = recent.id,
                            season = recent.season,
                            episode = recent.episode,
                            title = displayTitle(recent, preferences.titleLanguage, view?.detail),
                            cover = recent.cover,
                            score = recent.score,
                            episodeTitle = recent.episodeTitle,
                            absoluteEpisode = recent.absoluteEpisode
                                ?: view?.seasons?.let { absoluteEpisodeIndex(it, recent.season, recent.episode) },
                        )
                    },
                )
            }
        }
    }
}

private fun SearchFilters.withoutAdult(): SearchFilters {
    fun Set<String>.clean() = filterNot { it.equals(AniListSource.ADULT_GENRE, true) }.toSet()
    return copy(genres = genres.clean(), tags = tags.clean(), excludedTags = excludedTags.clean())
}

@Composable
private fun Shell(
    deps: Deps,
    section: Section,
    showBar: Boolean,
    memory: FocusMemory,
    screen: String,
    visit: Int,
    onSection: (Section) -> Unit,
    content: @Composable () -> Unit,
) {
    val tv = LocalTv.current
    val contentFocus = remember { FocusRequester() }
    val activeSection = remember { FocusRequester() }
    var inContent by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    if (tv) {
        LaunchedEffect(screen, visit) { memory.settle(contentFocus) { inContent } }
        LaunchedEffect(screen, focused) { if (!focused) memory.settle(contentFocus) { focused } }
    }

    val pending by remember {
        deps.core.downloads.items.map { items -> items.count { it.state != DownloadState.DONE } }.distinctUntilChanged()
    }.collectAsState(0)
    fun badge(target: Section) = if (target == Section.DOWNLOADS) pending else 0

    if (LocalWide.current) {
        Row(Modifier.fillMaxSize().onFocusChanged { focused = it.hasFocus }) {
            Column(
                Modifier.focusZone(listOf(FocusDirection.Right)) { activeSection }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                    .fillMaxHeight()
                    .width(92.dp)
                    .padding(vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(AppIcons.Mark, null, Modifier.padding(bottom = 18.dp).size(34.dp), tint = Color.Unspecified)
                Section.entries.forEach { target ->
                    if (target == Section.SETTINGS) Spacer(Modifier.weight(1f))
                    NavItem(
                        target, target == section, badge(target),
                        Modifier.width(80.dp).then(if (target == section) Modifier.focusRequester(activeSection) else Modifier),
                    ) { onSection(target) }
                }
            }
            VerticalDivider(color = Palette.Line)
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .onFocusChanged { inContent = it.hasFocus }
                    .focusRequester(contentFocus)
                    .focusZone(listOf(FocusDirection.Left)) { memory.target() }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)),
            ) { CompositionLocalProvider(LocalFocusMemory provides memory, content = content) }
        }
    } else {
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (showBar && !typing) {
                HorizontalDivider(color = Palette.Line)
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Section.entries.forEach { target ->
                        NavItem(target, target == section, badge(target), Modifier.weight(1f)) { onSection(target) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavItem(section: Section, active: Boolean, badge: Int, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalTv.current
    var focused by remember { mutableStateOf(false) }
    val filled = if (tv) focused else active
    Column(
        modifier.semantics { selected = active }
            .onFocusChanged { focused = it.isFocused }
            .pressable(Shapes.Card, role = Role.Tab, framed = !tv, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Box(
                Modifier.width(52.dp).height(30.dp).clip(Shapes.Pill)
                    .background(if (filled) Palette.Ink else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(section.icon, null, Modifier.size(20.dp), tint = if (filled) Color.Black else if (active) Palette.Ink else Palette.Muted)
            }
            if (badge > 0) Tag(
                    badge.toString(),
                    Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-6).dp)
                        .background(Palette.Background, Shapes.Pill).padding(2.dp),
                )
        }
        Text(section.label, color = if (active || filled) Palette.Ink else Palette.Muted, style = type.labelSmall, maxLines = 1)
    }
}

@Composable
private fun UpdateDialog(state: UpdateUiState, onInstall: () -> Unit, onRetry: () -> Unit, onDismiss: () -> Unit) {
    AppDialog(
        title = when (state.phase) {
            UpdatePhase.CHECKING -> "Checking for updates…"
            UpdatePhase.DOWNLOADING -> "Downloading update…"
            UpdatePhase.READY -> "Update ready"
            UpdatePhase.ERROR -> "Update failed"
        },
        onDismiss = onDismiss,
        actions = {
            AppButton(if (state.phase == UpdatePhase.READY) "Later" else "Dismiss", Modifier.grabFocus(state.phase != UpdatePhase.READY), ButtonKind.Quiet, onClick = onDismiss)
            when (state.phase) {
                UpdatePhase.READY -> AppButton("Install", Modifier.grabFocus(), kind = ButtonKind.Primary, onClick = onInstall)
                UpdatePhase.ERROR -> AppButton("Retry", kind = ButtonKind.Primary, onClick = onRetry)
                else -> Unit
            }
        },
    ) {
        if (state.version.isNotBlank()) Text("Version ${state.version}", color = Palette.Muted, style = type.bodyMedium)
        if (state.phase == UpdatePhase.DOWNLOADING) {
            ProgressLine(state.progress ?: 0f, Modifier.padding(top = 16.dp), height = 4.dp)
        }
        if (state.phase == UpdatePhase.ERROR) {
            state.error?.let { Text(it, color = Palette.Danger, style = type.bodyMedium) }
        }
    }
}
