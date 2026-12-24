package dev.anime.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.anime.download.DownloadItem
import dev.anime.download.DownloadManager
import dev.anime.download.DownloadRequest
import dev.anime.download.DownloadState

private val Ink = Color(0xFFF5F5F2)
private val Muted = Color(0xFF9B9B96)
private val Panel = Color(0xFF151515)
private val Danger = Color(0xFFF0A0A0)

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

@Composable
internal fun PillButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Ink,
    onClick: () -> Unit,
) {
    Text(
        text,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF0C0C0C),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(body, color = Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
                Row(
                    Modifier.fillMaxWidth().padding(top = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    PillButton("Cancel", color = Muted, onClick = onDismiss)
                    PillButton(confirm, color = Danger) {
                        onConfirm()
                        onDismiss()
                    }
                }
            }
        }
    }
}

/** One control for every state: start, cancel, delete (confirmed) and retry. */
@Composable
internal fun DownloadButton(
    manager: DownloadManager,
    item: DownloadItem?,
    request: () -> DownloadRequest,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 30.dp,
) {
    var confirming by remember { mutableStateOf(false) }
    val state = item?.state
    Box(
        modifier.size(size)
            .clip(CircleShape)
            .background(if (state == DownloadState.DONE) Ink else Color.Black.copy(alpha = 0.66f))
            .clickable {
                when (state) {
                    null, DownloadState.FAILED -> manager.enqueue(listOf(request()))
                    DownloadState.QUEUED, DownloadState.RUNNING -> manager.remove(item.key)
                    DownloadState.DONE -> confirming = true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size * 0.62f)) {
            val stroke = 1.8.dp.toPx()
            val w = this.size.width
            val h = this.size.height
            fun line(color: Color, x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(color, Offset(w * x1, h * y1), Offset(w * x2, h * y2), stroke, StrokeCap.Round)
            when (state) {
                null -> {
                    line(Ink, 0.5f, 0.12f, 0.5f, 0.66f)
                    line(Ink, 0.28f, 0.46f, 0.5f, 0.68f)
                    line(Ink, 0.72f, 0.46f, 0.5f, 0.68f)
                    line(Ink, 0.22f, 0.88f, 0.78f, 0.88f)
                }
                DownloadState.QUEUED, DownloadState.RUNNING -> {
                    drawCircle(Ink.copy(alpha = 0.25f), style = Stroke(stroke))
                    drawArc(Ink, -90f, 360f * (item.progress), useCenter = false, style = Stroke(stroke))
                    line(Ink, 0.36f, 0.36f, 0.64f, 0.64f)
                    line(Ink, 0.64f, 0.36f, 0.36f, 0.64f)
                }
                DownloadState.DONE -> {
                    line(Color.Black, 0.18f, 0.52f, 0.42f, 0.74f)
                    line(Color.Black, 0.42f, 0.74f, 0.84f, 0.28f)
                }
                DownloadState.FAILED -> {
                    line(Danger, 0.5f, 0.16f, 0.5f, 0.6f)
                    line(Danger, 0.5f, 0.84f, 0.5f, 0.85f)
                }
            }
        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsScreen(deps: Deps, onBack: () -> Unit, onPlay: (DownloadItem) -> Unit) {
    val manager = deps.core.downloads
    val items by manager.items.collectAsState()
    val settings by manager.settings.collectAsState()
    val waiting by manager.waitingForNetwork.collectAsState()
    var confirmingAll by remember { mutableStateOf(false) }
    deps.back.Back(onBack)

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconSquareButton(SquareIcon.Back, active = false, onClick = onBack)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("Downloads", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(formatBytes(items.sumOf { it.bytes }) + " used", color = Muted, fontSize = 11.sp)
            }
        }
        if (items.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No downloads yet", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Use the download button on an episode or season.",
                    color = Muted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            return@Column
        }
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (settings.paused) "Resume downloads" else "Pause downloads") {
                manager.setSettings(settings.copy(paused = !settings.paused))
            }
            if (items.any { it.state == DownloadState.FAILED }) {
                PillButton("Retry failed") {
                    items.filter { it.state == DownloadState.FAILED }.forEach { manager.retry(it.key) }
                }
            }
            PillButton("Delete all", color = Danger) { confirmingAll = true }
        }
        val ordered = remember(items) {
            items.sortedWith(compareBy({ it.title.lowercase() }, { it.id }, { it.season }, { it.episode }))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(ordered, key = { it.key }) { item ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0C0C0C))
                        .clickable { onPlay(item) }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    deps.images.Image(
                        item.cover,
                        Modifier.width(48.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Panel),
                        ContentScale.Crop,
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(item.title, color = Ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "S${item.season} E${item.episode}" + item.episodeTitle?.let { " · $it" }.orEmpty(),
                            color = Color(0xFFC9C9C3),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            status(item, settings.paused, waiting),
                            color = if (item.state == DownloadState.FAILED) Danger else Muted,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.state == DownloadState.RUNNING) {
                            Box(
                                Modifier.fillMaxWidth().padding(top = 5.dp).height(3.dp)
                                    .clip(CircleShape).background(Ink.copy(alpha = 0.18f)),
                            ) {
                                Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(3.dp).background(Ink))
                            }
                        }
                    }
                    DownloadButton(
                        manager,
                        item,
                        request = {
                            downloadRequest(
                                deps, item.id, item.title, item.cover, item.score, item.season,
                                item.episode, item.episodeTitle, item.absoluteEpisode,
                            )
                        },
                        size = 36.dp,
                    )
                    if (item.state == DownloadState.FAILED) {
                        Spacer(Modifier.width(8.dp))
                        IconSquareButton(SquareIcon.Close, active = false) { manager.remove(item.key) }
                    }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadSettingsSection(manager: DownloadManager) {
    val settings by manager.settings.collectAsState()

    @Composable
    fun <T> choices(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
        Label(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (value, text) -> Chip(text, selected = value == selected) { onSelect(value) } }
        }
    }

    @Composable
    fun hint(text: String) {
        Text(text, color = Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp))
    }

    choices(
        "MAX DOWNLOAD QUALITY",
        listOf(Int.MAX_VALUE to "Best available") + listOf(2160, 1440, 1080, 720, 480, 360).map { it to "${it}p" },
        settings.maxHeight,
    ) { manager.setSettings(settings.copy(maxHeight = it)) }
    hint("Applies to every download. A stream without that size is saved at the closest one below it.")
    choices(
        "PARALLEL CONNECTIONS",
        listOf(2 to "2", 4 to "4", 6 to "6"),
        settings.parallel,
    ) { manager.setSettings(settings.copy(parallel = it)) }
    hint("More can be faster, but some hosts limit it.")
    choices(
        "AUTO-DOWNLOAD NEXT EPISODES",
        listOf(0 to "Off", 1 to "1", 2 to "2", 3 to "3"),
        settings.autoNext,
    ) { manager.setSettings(settings.copy(autoNext = it)) }
    hint("While you watch, the following episodes are saved in the background.")
    Label("STORAGE")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Delete after watching", selected = settings.deleteWatched) {
            manager.setSettings(settings.copy(deleteWatched = !settings.deleteWatched))
        }
        if (manager.supportsMetered) {
            Chip("Unmetered networks only", selected = settings.unmeteredOnly) {
                manager.setSettings(settings.copy(unmeteredOnly = !settings.unmeteredOnly))
            }
        }
    }
}
