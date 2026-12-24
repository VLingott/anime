package dev.anime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.anime.download.DownloadItem
import dev.anime.download.DownloadManager
import dev.anime.download.DownloadRequest
import dev.anime.download.DownloadState

internal fun downloadRequest(
    deps: Deps,
    id: Long,
    title: String,
    cover: String?,
    score: Double?,
    season: Int,
    episode: Int,
    episodeTitle: String?,
    absoluteEpisode: Int?,
): DownloadRequest = DownloadRequest(
    id = id,
    season = season,
    episode = episode,
    title = title,
    language = deps.progress.audioPreference(id) ?: deps.progress.defaultAudioLanguage(),
    cover = cover,
    score = score,
    episodeTitle = episodeTitle,
    absoluteEpisode = absoluteEpisode,
    subtitleLanguage = deps.progress.subtitleLanguage()
        .takeIf { deps.progress.onlineSubtitles() && deps.progress.subtitlesEnabled(id) != false },
)

internal fun downloadLabel(item: DownloadItem): String = when (item.state) {
    DownloadState.QUEUED -> "Queued"
    DownloadState.RUNNING -> "Saving ${(item.progress * 100).toInt()}%"
    DownloadState.DONE -> "Saved"
    DownloadState.FAILED -> "Download failed"
}

internal fun downloadAction(manager: DownloadManager, item: DownloadItem?, request: () -> DownloadRequest): Option =
    when (item?.state) {
        null -> Option("Download", AppIcons.Download) { manager.enqueue(listOf(request())) }
        DownloadState.FAILED -> Option("Retry download", AppIcons.Forward) { manager.enqueue(listOf(request())) }
        DownloadState.QUEUED, DownloadState.RUNNING -> Option("Cancel download", AppIcons.Close) { manager.remove(item.key) }
        DownloadState.DONE -> Option("Delete download", AppIcons.Trash, danger = true) { manager.remove(item.key) }
    }

@Composable
internal fun DownloadButton(
    manager: DownloadManager,
    item: DownloadItem?,
    request: () -> DownloadRequest,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    savedIcon: ImageVector = AppIcons.Check,
) {
    var confirming by remember { mutableStateOf(false) }
    val state = item?.state
    val saved = state == DownloadState.DONE
    val busy = state == DownloadState.QUEUED || state == DownloadState.RUNNING
    val (icon, label) = when (state) {
        null -> AppIcons.Download to "Download"
        DownloadState.FAILED -> AppIcons.Forward to "Retry download"
        DownloadState.QUEUED, DownloadState.RUNNING -> AppIcons.Close to "Cancel download"
        DownloadState.DONE -> savedIcon to "Delete download"
    }
    val inverted = saved && savedIcon == AppIcons.Check
    Box(
        modifier.size(size)
            .pressable(Shapes.Pill) {
                when (state) {
                    null, DownloadState.FAILED -> manager.enqueue(listOf(request()))
                    DownloadState.QUEUED, DownloadState.RUNNING -> manager.remove(item.key)
                    DownloadState.DONE -> confirming = true
                }
            }
            .background(if (inverted) Palette.Ink else Palette.Raised),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(
                progress = { item?.progress ?: 0f },
                modifier = Modifier.size(size - 8.dp),
                color = Palette.Ink,
                trackColor = Palette.Strong,
                strokeWidth = 2.5.dp,
                gapSize = 0.dp,
            )
        }
        Icon(
            icon,
            label,
            Modifier.size(if (busy) 16.dp else 20.dp),
            tint = when {
                inverted -> Color.Black
                state == DownloadState.FAILED -> Palette.Danger
                else -> Palette.Ink
            },
        )
    }
    if (confirming && item != null) {
        ConfirmDialog(
            title = "Delete download?",
            body = "${item.title} · S${item.season} E${item.episode} will be removed from this device.",
            confirm = "Delete",
            onConfirm = { manager.remove(item.key) },
            onDismiss = { confirming = false },
        )
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes.toDouble() / (1L shl 30))
    bytes >= 1L shl 20 -> "${bytes shr 20} MB"
    else -> "${bytes shr 10} KB"
}

private fun status(item: DownloadItem, paused: Boolean, waiting: Boolean): String = when (item.state) {
    DownloadState.DONE -> listOfNotNull(
        formatBytes(item.bytes),
        item.quality,
        item.languages.joinToString("/").ifBlank { null },
    ).joinToString(" · ")
    DownloadState.FAILED -> item.error ?: "Download failed"
    DownloadState.RUNNING ->
        if (item.total > 0) "${(item.progress * 100).toInt()}% · ${formatBytes(item.bytes)}" else "Finding a source…"
    DownloadState.QUEUED -> when {
        paused -> "Paused"
        waiting -> "Waiting for an unmetered network"
        else -> "Queued"
    }
}

private data class SavedSeries(val id: Long, val title: String, val cover: String?, val episodes: List<DownloadItem>)

@Composable
internal fun DownloadsScreen(deps: Deps, onBack: () -> Unit, onSearch: () -> Unit, onPlay: (DownloadItem) -> Unit) {
    val manager = deps.core.downloads
    val items by manager.items.collectAsState()
    val settings by manager.settings.collectAsState()
    val waiting by manager.waitingForNetwork.collectAsState()
    var confirmingAll by remember { mutableStateOf(false) }
    deps.back.Back(onBack)

    val (saved, active) = remember(items) {
        items.sortedWith(compareBy({ it.title.lowercase() }, { it.id }, { it.season }, { it.episode }))
            .partition { it.state == DownloadState.DONE }
    }
    val series = remember(saved) {
        saved.groupBy { it.id }.map { (id, episodes) ->
            SavedSeries(id, episodes.first().title, episodes.firstNotNullOfOrNull { it.cover }, episodes)
        }
    }
    val failed = active.filter { it.state == DownloadState.FAILED }

    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val wide = LocalWide.current
        val side = gutter(maxWidth)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = side, end = side, top = if (wide) 28.dp else 12.dp, bottom = 48.dp),
        ) {
            item(key = "title") {
                ScreenTitle(
                    "Downloads",
                    detail = if (items.isEmpty()) null else "${episodeCount(saved.size)} saved · ${formatBytes(items.sumOf { it.bytes })} used",
                )
            }
            if (items.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        "No downloads yet",
                        Modifier.padding(top = 64.dp),
                        body = "Use the download button on an episode or season to watch it offline.",
                        icon = AppIcons.Download,
                        action = "Search anime",
                        onAction = onSearch,
                    )
                }
                return@LazyColumn
            }
            item(key = "actions") {
                ChipFlow(Modifier.padding(top = 16.dp)) {
                    AppButton(
                        if (settings.paused) "Resume downloads" else "Pause downloads",
                        kind = if (settings.paused) ButtonKind.Primary else ButtonKind.Secondary,
                        icon = if (settings.paused) AppIcons.Play else AppIcons.Pause,
                    ) { manager.setSettings(settings.copy(paused = !settings.paused)) }
                    if (failed.isNotEmpty()) {
                        AppButton("Retry failed", icon = AppIcons.Forward) { failed.forEach { manager.retry(it.key) } }
                    }
                    AppButton("Delete all", kind = ButtonKind.Danger, icon = AppIcons.Trash) { confirmingAll = true }
                }
            }
            if (active.isNotEmpty()) {
                item(key = "active") {
                    Text("In progress", style = type.titleLarge, modifier = Modifier.padding(top = 32.dp, bottom = 8.dp))
                }
                items(active, key = { it.key }) { item ->
                    ActiveRow(deps, manager, item, status(item, settings.paused, waiting)) { onPlay(item) }
                }
            }
            series.forEach { group ->
                item(key = "series-${group.id}") {
                    Row(
                        Modifier.padding(top = 32.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Poster(deps, group.cover, Modifier.width(56.dp).aspectRatio(2f / 3f))
                        Column(Modifier.weight(1f)) {
                            Text(group.title, style = type.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${episodeCount(group.episodes.size)} · ${formatBytes(group.episodes.sumOf { it.bytes })}",
                                color = Palette.Muted,
                                style = type.bodySmall,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                items(group.episodes, key = { it.key }) { item ->
                    SavedRow(deps, manager, item, status(item, settings.paused, waiting)) { onPlay(item) }
                }
            }
        }
    }

    if (confirmingAll) {
        ConfirmDialog(
            title = "Delete all downloads?",
            body = "Every downloaded and queued episode will be removed from this device.",
            confirm = "Delete all",
            onConfirm = manager::removeAll,
            onDismiss = { confirmingAll = false },
        )
    }
}

internal fun episodeCount(count: Int): String = if (count == 1) "1 episode" else "$count episodes"

private fun requestFor(deps: Deps, item: DownloadItem) = downloadRequest(
    deps, item.id, item.title, item.cover, item.score, item.season,
    item.episode, item.episodeTitle, item.absoluteEpisode,
)

private val DownloadItem.episodeLabel: String
    get() = "S$season E$episode" + episodeTitle?.let { " · $it" }.orEmpty()

@Composable
private fun ActiveRow(deps: Deps, manager: DownloadManager, item: DownloadItem, status: String, onPlay: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).remembersFocus(item.key).pressable(Shapes.Card, label = "Play", inset = true, onClick = onPlay).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Poster(deps, item.cover, Modifier.width(48.dp).aspectRatio(2f / 3f))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.episodeLabel, color = Palette.Soft, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    status,
                    color = if (item.state == DownloadState.FAILED) Palette.Danger else Palette.Muted,
                    style = type.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.state == DownloadState.RUNNING) ProgressLine(item.progress, Modifier.padding(top = 8.dp), height = 4.dp)
            }
        }
        DownloadButton(manager, item, { requestFor(deps, item) })
        if (item.state == DownloadState.FAILED) AppIconButton(AppIcons.Close, "Remove") { manager.remove(item.key) }
    }
}

@Composable
private fun SavedRow(deps: Deps, manager: DownloadManager, item: DownloadItem, status: String, onPlay: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).remembersFocus(item.key).pressable(Shapes.Card, label = "Play", inset = true, onClick = onPlay).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) { Icon(AppIcons.Play, null, Modifier.size(20.dp)) }
            val title: @Composable (Modifier) -> Unit = {
                Text(item.episodeLabel, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = it)
            }
            val detail: @Composable () -> Unit = {
                Text(status, color = Palette.Muted, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (LocalWide.current) {
                title(Modifier.weight(1f))
                detail()
            } else {
                Column(Modifier.weight(1f)) {
                    title(Modifier)
                    detail()
                }
            }
        }
        DownloadButton(manager, item, { requestFor(deps, item) }, savedIcon = AppIcons.Trash)
    }
}
