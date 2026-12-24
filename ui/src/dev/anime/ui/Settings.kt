package dev.anime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.anime.download.DownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class SettingsPage(val label: String, val summary: String, val icon: ImageVector) {
    PLAYBACK("Playback", "Autoplay and controls", AppIcons.PlayOutline),
    AUDIO("Audio & subtitles", "Languages and subtitle size", AppIcons.Captions),
    DOWNLOADS("Downloads", "Quality, speed and automation", AppIcons.Download),
    PROVIDERS("Providers", "Where streams come from", AppIcons.Server),
    CONTENT("Content", "Titles and adult filter", AppIcons.Eye),
    STORAGE("Storage", "Space used and cached data", AppIcons.Drive),
    ABOUT("About", "Version and updates", AppIcons.Info),
}

@Composable
internal fun SettingsScreen(
    deps: Deps,
    preferences: Preferences,
    onHideAdult: (Boolean) -> Unit,
    onDownloads: () -> Unit,
    onBack: () -> Unit,
) {
    val wide = LocalWide.current
    var opened by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    deps.back.Back { if (opened != null && !wide) opened = null else onBack() }
    val page: @Composable (SettingsPage) -> Unit = { SettingsPageContent(it, deps, preferences, onHideAdult, onDownloads) }

    val activeTab = remember { FocusRequester() }

    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val side = gutter(maxWidth)
        if (wide) {
            Row(Modifier.fillMaxSize().padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(
                    Modifier.focusZone(listOf(FocusDirection.Left, FocusDirection.Right)) { activeTab }
                        .width(248.dp).verticalScroll(rememberScrollState()).padding(vertical = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ScreenTitle("Settings", Modifier.padding(start = 14.dp, bottom = 16.dp))
                    SettingsPage.entries.forEach { entry ->
                        val active = entry == (opened ?: SettingsPage.PLAYBACK)
                        PageTab(
                            entry, active,
                            if (active) Modifier.remembersFocus("tab", first = true).focusRequester(activeTab) else Modifier,
                        ) { opened = entry }
                    }
                }
                val current = opened ?: SettingsPage.PLAYBACK
                androidx.compose.runtime.key(current) {
                    Column(
                        Modifier.weight(1f).focusZone(listOf(FocusDirection.Left)).verticalScroll(rememberScrollState()).padding(vertical = 28.dp).widthIn(max = 760.dp),
                    ) {
                        ScreenTitle(current.label, Modifier.padding(bottom = 16.dp))
                        page(current)
                    }
                }
            }
        } else {
            val current = opened
            androidx.compose.runtime.key(current) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = side).padding(top = 12.dp, bottom = 40.dp),
                ) {
                    if (current == null) {
                        ScreenTitle("Settings", Modifier.padding(bottom = 12.dp))
                        SettingsPage.entries.forEach { entry -> PageRow(entry) { opened = entry } }
                    } else {
                        Row(
                            Modifier.padding(bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIconButton(AppIcons.Back, "Back to settings") { opened = null }
                            ScreenTitle(current.label)
                        }
                        page(current)
                    }
                }
            }
        }
    }
}

@Composable
private fun PageTab(page: SettingsPage, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalTv.current
    var focused by remember { mutableStateOf(false) }
    val filled = tv && focused
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp)
            .semantics { selected = active }
            .onFocusChanged {
                focused = it.isFocused
                if (tv && it.isFocused && !active) onClick()
            }
            .pressable(Shapes.Card, role = Role.Tab, framed = !tv, onClick = onClick)
            .background(if (filled) Palette.Ink else if (active && !tv) Palette.Raised else Color.Transparent)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (filled) Color.Black else if (active) Palette.Ink else Palette.Muted
        Icon(page.icon, null, Modifier.size(20.dp), tint = color)
        Text(page.label, color = color, style = type.titleSmall)
    }
}

@Composable
private fun PageRow(page: SettingsPage, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).pressable(Shapes.Card, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(Shapes.Pill).background(Palette.Raised), contentAlignment = Alignment.Center) {
            Icon(page.icon, null, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(page.label, style = type.titleMedium)
            Text(page.summary, color = Palette.Muted, style = type.bodySmall)
        }
        Icon(AppIcons.ChevronRight, null, Modifier.size(20.dp), tint = Palette.Muted)
    }
}

@Composable
private fun SettingsPageContent(
    page: SettingsPage,
    deps: Deps,
    preferences: Preferences,
    onHideAdult: (Boolean) -> Unit,
    onDownloads: () -> Unit,
) {
    when (page) {
        SettingsPage.PLAYBACK -> {
            Group {
                ToggleSetting(
                    "Autoplay next episode",
                    "Starts the next episode after a short countdown when one is available.",
                    preferences.autoplayNext,
                ) { preferences.autoplayNext = it }
            }
            if (LocalWide.current) {
                Text(if (LocalTv.current) "Remote" else "Keyboard shortcuts", style = type.titleLarge, modifier = Modifier.padding(top = 32.dp, bottom = 12.dp))
                Group {
                    val shortcuts = if (LocalTv.current) listOf(
                        "OK" to "Play or pause",
                        "← →" to "Skip 10 seconds back or forward",
                        "↑ ↓" to "Show the player controls",
                        "Hold OK" to "More options on an episode or series",
                    ) else listOf(
                        "Space" to "Play or pause",
                        "← →" to "Skip 10 seconds back or forward",
                        "F" to "Toggle fullscreen",
                        "Esc" to "Close the player",
                    )
                    shortcuts.forEachIndexed { index, (key, action) ->
                        if (index > 0) Divider()
                        SettingRow(action) { KeyCap(key) }
                    }
                }
            }
        }
        SettingsPage.AUDIO -> Group {
            ChoiceSetting(
                "Default audio language",
                "Used until you pick another language for a series in the player.",
                AudioLanguages.map { it to it },
                preferences.defaultAudio,
            ) { preferences.defaultAudio = it }
            Divider()
            ChoiceSetting("Subtitle language", null, SubtitleLanguages.map { it to it }, preferences.subtitleLanguage) {
                preferences.subtitleLanguage = it
            }
            Divider()
            ChoiceSetting("Subtitle size", null, listOf(0 to "Small", 1 to "Normal", 2 to "Large"), preferences.subtitleSize) {
                preferences.subtitleSize = it
            }
            Divider()
            ToggleSetting(
                "Download subtitles",
                "Fetches them from OpenSubtitles, only when the stream ships no subtitle track.",
                preferences.onlineSubtitles,
            ) { preferences.onlineSubtitles = it }
        }
        SettingsPage.DOWNLOADS -> DownloadPage(deps)
        SettingsPage.PROVIDERS -> {
            Text(
                "Disabled providers are skipped when resolving streams.",
                color = Palette.Muted,
                style = type.bodyMedium,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            Group {
                deps.core.playback.availableProviders()
                    .filter { !it.adultOnly || !preferences.hideAdult }
                    .forEachIndexed { index, provider ->
                        if (index > 0) Divider()
                        val disabled = preferences.disabledProviders
                        ToggleSetting(provider.name, null, provider.id !in disabled) {
                            preferences.disabledProviders = if (it) disabled - provider.id else disabled + provider.id
                        }
                    }
            }
        }
        SettingsPage.CONTENT -> Group {
            ChoiceSetting("Title language", null, TitleLanguage.entries.map { it to it.label }, preferences.titleLanguage) {
                preferences.titleLanguage = it
            }
            Divider()
            ToggleSetting(
                "Hide adult content",
                "Hides adult search results, tags and adult-only providers.",
                preferences.hideAdult,
                onHideAdult,
            )
        }
        SettingsPage.STORAGE -> StoragePage(deps, onDownloads)
        SettingsPage.ABOUT -> {
            val status by deps.updateChecker.status.collectAsState()
            Group {
                SettingRow("Version") { Text(deps.appVersion, color = Palette.Soft, style = type.bodyMedium) }
                Divider()
                SettingRow("Updates", status ?: "Update checks are limited to once every 10 seconds.") {
                    AppButton("Check for updates", kind = ButtonKind.Primary) { deps.updateChecker.checkForUpdates(manual = true) }
                }
            }
        }
    }
}

@Composable
private fun DownloadPage(deps: Deps) {
    val manager = deps.core.downloads
    val settings by manager.settings.collectAsState()
    Group {
        ChoiceSetting(
            "Max download quality",
            "Applies to every download. A stream without that size is saved at the closest one below it.",
            listOf(Int.MAX_VALUE to "Best available") + listOf(2160, 1440, 1080, 720, 480, 360).map { it to "${it}p" },
            settings.maxHeight,
        ) { manager.setSettings(settings.copy(maxHeight = it)) }
        Divider()
        ChoiceSetting(
            "Parallel connections",
            "More can be faster, but some hosts limit it.",
            listOf(2, 4, 6).map { it to it.toString() },
            settings.parallel,
        ) { manager.setSettings(settings.copy(parallel = it)) }
        Divider()
        ChoiceSetting(
            "Auto-download next episodes",
            "While you watch, the following episodes are saved in the background.",
            listOf(0 to "Off", 1 to "1", 2 to "2", 3 to "3"),
            settings.autoNext,
        ) { manager.setSettings(settings.copy(autoNext = it)) }
        Divider()
        ToggleSetting("Delete after watching", "Removes a download once you finish the episode.", settings.deleteWatched) {
            manager.setSettings(settings.copy(deleteWatched = it))
        }
        if (manager.supportsMetered) {
            Divider()
            ToggleSetting("Unmetered networks only", "Waits for Wi-Fi or another unmetered connection.", settings.unmeteredOnly) {
                manager.setSettings(settings.copy(unmeteredOnly = it))
            }
        }
    }
}

@Composable
private fun StoragePage(deps: Deps, onDownloads: () -> Unit) {
    val items by deps.core.downloads.items.collectAsState()
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { cacheBytes = withContext(Dispatchers.IO) { deps.cacheBytes() } }
    Group {
        val saved = items.count { it.state == DownloadState.DONE }
        SettingRow("Downloads", "${episodeCount(saved)} · ${formatBytes(items.sumOf { it.bytes })}") {
            AppButton("Manage", onClick = onDownloads)
        }
        Divider()
        SettingRow(
            "Metadata cache",
            (cacheBytes?.let(::formatBytes) ?: "Calculating…") +
                ". Clearing removes cached search, series, stream and image data. Progress and downloads are kept.",
        ) {
            AppButton("Clear") {
                deps.clearCache()
                cacheBytes = 0L
            }
        }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(Shapes.Panel).background(Palette.Surface), content = content)
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Palette.Line)

@Composable
private fun SettingText(title: String, hint: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = type.titleMedium)
        if (hint != null) {
            Text(hint, color = Palette.Muted, style = type.bodySmall, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

@Composable
private fun SettingRow(title: String, hint: String? = null, modifier: Modifier = Modifier, control: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingText(title, hint, Modifier.weight(1f))
        control()
    }
}

@Composable
private fun ToggleSetting(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(title, hint, Modifier.focusFrame(Shapes.Panel).toggleable(checked, role = Role.Switch, onValueChange = onChange)) {
        Switch(
            checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Palette.Ink,
                uncheckedThumbColor = Palette.Muted,
                uncheckedTrackColor = Palette.Raised,
                uncheckedBorderColor = Palette.Muted,
            ),
        )
    }
}

@Composable
private fun <T> ChoiceSetting(title: String, hint: String?, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    if (LocalWide.current && options.size <= 4) {
        SettingRow(title, hint) { ChipChoice(options, selected, onSelect = onSelect) }
    } else {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            SettingText(title, hint)
            ChipChoice(options, selected, Modifier.padding(top = 12.dp), onSelect)
        }
    }
}

@Composable
private fun KeyCap(text: String) {
    Text(
        text,
        color = Palette.Ink,
        style = type.labelMedium,
        modifier = Modifier.clip(Shapes.Image).background(Palette.Strong).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
