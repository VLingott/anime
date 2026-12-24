package dev.anime.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp

internal const val SKIP_MS = 10_000L

@Composable
internal fun PlayerControls(
    session: PlayerSession,
    languages: List<PlayerLanguage>,
    subtitles: List<PlayerSubtitleTrack>,
    subtitlesOn: Boolean,
    onToggleSubtitles: () -> Unit,
    subtitleLanguage: String,
    onSelectSubtitleLanguage: (String) -> Unit,
    subtitlesMissing: Boolean,
    externalActive: Boolean,
    externalCueCount: Int,
    resolutions: List<PlayerResolutionOption>,
    onSelectResolution: (PlayerResolutionOption) -> Unit,
    onSelectLanguage: (PlayerLanguage) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: (() -> Unit)?,
    onMenu: (Boolean) -> Unit,
    scrubMs: Long?,
    onSkip: (Long) -> Unit,
    startOnSeekBar: Boolean,
    modifier: Modifier = Modifier,
) {
    val seekBarFirst = remember { startOnSeekBar }
    var preview by remember { mutableStateOf<Float?>(null) }
    val duration = session.durationMs
    val shownFraction = preview
        ?: if (duration > 0) ((scrubMs ?: session.positionMs).toFloat() / duration).coerceIn(0f, 1f) else 0f
    val shownPosition = preview?.takeIf { duration > 0 }?.let { (it * duration).toLong() } ?: scrubMs ?: session.positionMs

    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(shownPosition), style = type.labelMedium, maxLines = 1)
            SeekBar(
                fraction = shownFraction,
                onPreview = { preview = it },
                onSeek = {
                    preview = null
                    if (duration > 0) session.seekTo((it * duration).toLong())
                },
                onSkip = onSkip,
                onConfirm = session::playPause,
                modifier = Modifier.weight(1f).grabFocus(seekBarFirst),
            )
            Text(formatTime(duration), color = Palette.Soft, style = type.labelMedium, maxLines = 1)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconButton(
                if (session.playing) AppIcons.Pause else AppIcons.Play,
                if (session.playing) "Pause" else "Play",
                Modifier.grabFocus(!seekBarFirst),
                size = 48.dp,
                active = true,
            ) { session.playPause() }
            Spacer(Modifier.width(4.dp))
            ControlButton(AppIcons.Rewind, "Back 10 seconds") { onSkip(-SKIP_MS) }
            ControlButton(AppIcons.Forward, "Forward 10 seconds") { onSkip(SKIP_MS) }
            Spacer(Modifier.weight(1f))
            AudioMenu(languages, onMenu, onSelectLanguage)
            SubtitleMenu(
                subtitles = subtitles,
                activeId = session.activeSubtitleId,
                enabled = subtitlesOn,
                language = subtitleLanguage,
                missing = subtitlesMissing,
                externalActive = externalActive,
                externalCueCount = externalCueCount,
                onMenu = onMenu,
                onToggleEnabled = onToggleSubtitles,
                onSelectLanguage = onSelectSubtitleLanguage,
                onSelect = onSelectSubtitle,
            )
            ResolutionMenu(resolutions, onMenu, onSelectResolution)
            if (onToggleFullscreen != null) {
                ControlButton(
                    if (fullscreen) AppIcons.FullscreenExit else AppIcons.Fullscreen,
                    if (fullscreen) "Exit fullscreen" else "Fullscreen",
                    onClick = onToggleFullscreen,
                )
            }
        }
    }
}

@Composable
private fun ControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = Palette.Ink,
    onClick: () -> Unit,
) = AppIconButton(icon, label, container = Color.Transparent, tint = tint, onClick = onClick)

@Composable
private fun SeekBar(
    fraction: Float,
    onPreview: (Float) -> Unit,
    onSeek: (Float) -> Unit,
    onSkip: (Long) -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val remote = if (!LocalTv.current) Modifier else Modifier
        .onFocusChanged { focused = it.isFocused }
        .onKeyEvent { event ->
            val action: () -> Unit = when {
                event.key == Key.DirectionLeft -> ({ onSkip(-SKIP_MS) })
                event.key == Key.DirectionRight -> ({ onSkip(SKIP_MS) })
                event.key.isConfirm -> onConfirm
                else -> return@onKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) action()
            true
        }
        .focusable()
    var widthPx by remember { mutableStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var lastFraction by remember { mutableStateOf(fraction) }
    val preview by rememberUpdatedState(onPreview)
    val seek by rememberUpdatedState(onSeek)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Canvas(
        modifier.height(32.dp)
            .semantics {
                contentDescription = "Playback position"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { target ->
                    seek(target.coerceIn(0f, 1f))
                    true
                }
            }
            .then(remote)
            .hoverable(interaction)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset -> seek((offset.x / widthPx).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        lastFraction = (offset.x / widthPx).coerceIn(0f, 1f)
                        preview(lastFraction)
                    },
                    onDragEnd = {
                        dragging = false
                        seek(lastFraction)
                    },
                    onDragCancel = {
                        dragging = false
                        seek(lastFraction)
                    },
                ) { change, _ ->
                    change.consume()
                    lastFraction = (change.position.x / widthPx).coerceIn(0f, 1f)
                    preview(lastFraction)
                }
            },
    ) {
        val engaged = hovered || dragging || focused
        val track = (if (engaged) 6.dp else 4.dp).toPx()
        val y = (size.height - track) / 2f
        val radius = CornerRadius(track / 2f, track / 2f)
        drawRoundRect(Color.White.copy(alpha = 0.28f), topLeft = Offset(0f, y), size = Size(size.width, track), cornerRadius = radius)
        val filled = size.width * fraction.coerceIn(0f, 1f)
        if (filled > 0f) drawRoundRect(Palette.Ink, topLeft = Offset(0f, y), size = Size(filled, track), cornerRadius = radius)
        drawCircle(Palette.Ink, radius = (if (engaged) 9.dp else 6.dp).toPx(), center = Offset(filled, size.height / 2f))
    }
}

@Composable
private fun PlayerMenu(
    onMenu: (Boolean) -> Unit,
    button: @Composable (open: () -> Unit) -> Unit,
    content: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    fun show(value: Boolean) {
        open = value
        onMenu(value)
    }
    DisposableEffect(Unit) { onDispose { if (open) onMenu(false) } }
    Box {
        button { show(true) }
        AppMenu(open, { show(false) }) { content { show(false) } }
    }
}

@Composable
private fun ResolutionMenu(
    options: List<PlayerResolutionOption>,
    onMenu: (Boolean) -> Unit,
    onSelect: (PlayerResolutionOption) -> Unit,
) {
    if (options.size <= 1) return
    val active = options.firstOrNull { it.selected } ?: options.first()
    PlayerMenu(onMenu, { open -> AppButton(active.label, kind = ButtonKind.Quiet, onClick = open) }) { close ->
        options.forEach { option ->
            MenuOption(option.label, option.label == active.label) {
                close()
                onSelect(option)
            }
        }
    }
}

@Composable
private fun AudioMenu(languages: List<PlayerLanguage>, onMenu: (Boolean) -> Unit, onSelect: (PlayerLanguage) -> Unit) {
    if (languages.isEmpty()) return
    val active = languages.firstOrNull { it.selected } ?: languages.first()
    PlayerMenu(onMenu, { open -> ControlButton(AppIcons.Volume, "Audio: ${active.label}", onClick = open) }) { close ->
        MenuNote("Audio")
        languages.forEach { language ->
            MenuOption(language.label, language.label == active.label) {
                close()
                onSelect(language)
            }
        }
    }
}

@Composable
private fun SubtitleMenu(
    subtitles: List<PlayerSubtitleTrack>,
    activeId: String?,
    enabled: Boolean,
    language: String,
    missing: Boolean,
    externalActive: Boolean,
    externalCueCount: Int,
    onMenu: (Boolean) -> Unit,
    onToggleEnabled: () -> Unit,
    onSelectLanguage: (String) -> Unit,
    onSelect: (String) -> Unit,
) {
    val active = subtitles.firstOrNull { it.id == activeId }
        ?: subtitles.firstOrNull { it.id.startsWith("ext:") && it.selected }
    PlayerMenu(
        onMenu,
        { open ->
            ControlButton(
                AppIcons.Captions,
                "Subtitles: ${if (enabled) active?.label ?: "none" else "off"}",
                tint = if (enabled) Palette.Ink else Palette.Muted,
                onClick = open,
            )
        },
    ) { close ->
        DropdownMenuItem(
            text = { Text("Subtitles", color = Palette.Ink, style = type.titleSmall) },
            trailingIcon = {
                Switch(
                    enabled,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Palette.Ink),
                )
            },
            modifier = Modifier.focusFrame(Shapes.Image),
            onClick = onToggleEnabled,
        )
        HorizontalDivider(color = Palette.Strong)
        MenuNote("Language")
        SubtitleLanguages.forEach { option -> MenuOption(option, option == language) { onSelectLanguage(option) } }
        if (enabled) {
            HorizontalDivider(color = Palette.Strong)
            MenuNote("Track")
            MenuOption("Off", active == null, grab = false) {
                close()
                onSelect("off")
            }
            subtitles.forEach { track ->
                MenuOption(listOfNotNull(track.label, track.detail).joinToString(" · "), track == active, grab = false) {
                    close()
                    onSelect(track.id)
                }
            }
            when {
                subtitles.isEmpty() && missing -> MenuNote("No $language subtitles found for this episode.")
                subtitles.isEmpty() -> MenuNote("Looking for subtitles…")
                externalActive && externalCueCount > 0 -> MenuNote("Loaded $externalCueCount cues")
                externalActive -> MenuNote("Downloading subtitle…")
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
