package dev.anime.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.anime.model.DetailResult
import dev.anime.model.SearchHit
import dev.anime.search.PlaybackService
import dev.anime.store.RecentSeries
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

internal val AudioLanguages = listOf("Japanese", "English", "German")
internal val SubtitleLanguages = listOf("English", "German", "Japanese")

private class Stored<T>(initial: T, private val save: (T) -> Unit) : ReadWriteProperty<Any?, T> {
    private var value by mutableStateOf(initial)

    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
        save(value)
    }
}

internal class Preferences(store: ProgressStore, playback: PlaybackService) {
    var titleLanguage by Stored(
        TitleLanguage.entries.getOrElse(store.titleLanguage()) { TitleLanguage.ROMAJI },
    ) { store.saveTitleLanguage(it.ordinal) }
    var hideAdult by Stored(store.hideAdultContent()) {
        store.saveHideAdultContent(it)
        playback.setAdultContentAllowed(!it)
    }
    var disabledProviders by Stored(store.disabledProviders()) {
        store.saveDisabledProviders(it)
        playback.setDisabledProviders(it)
    }
    var defaultAudio by Stored(store.defaultAudioLanguage(), store::saveDefaultAudioLanguage)
    var autoplayNext by Stored(store.autoplayNext(), store::saveAutoplayNext)
    var subtitleSize by Stored(store.subtitleSize(), store::saveSubtitleSize)
    var onlineSubtitles by Stored(store.onlineSubtitles(), store::saveOnlineSubtitles)
    var subtitleLanguage by Stored(store.subtitleLanguage(), store::saveSubtitleLanguage)

    init {
        playback.setDisabledProviders(disabledProviders)
        playback.setAdultContentAllowed(!hideAdult)
    }
}

internal val TitleLanguage.label: String
    get() = when (this) {
        TitleLanguage.ROMAJI -> "Romaji"
        TitleLanguage.ENGLISH -> "English"
        TitleLanguage.NATIVE -> "Native"
    }

internal val TitleLanguage.next: TitleLanguage
    get() = TitleLanguage.entries[(ordinal + 1) % TitleLanguage.entries.size]

private fun TitleLanguage.pick(romaji: String?, english: String?, native: String?): String = when (this) {
    TitleLanguage.ROMAJI -> romaji ?: english ?: native
    TitleLanguage.ENGLISH -> english ?: romaji ?: native
    TitleLanguage.NATIVE -> native ?: romaji ?: english
} ?: "Untitled"

internal fun displayTitle(detail: DetailResult, language: TitleLanguage): String =
    language.pick(detail.title?.romaji, detail.title?.english, detail.title?.native)

internal fun displayTitle(hit: SearchHit, language: TitleLanguage): String =
    language.pick(hit.title, hit.titleEn, hit.titleNative)

internal fun displayTitle(recent: RecentSeries, language: TitleLanguage, detail: DetailResult?): String {
    if (detail != null) return displayTitle(detail, language)
    return when (language) {
        TitleLanguage.ROMAJI -> recent.titleRomaji
        TitleLanguage.ENGLISH -> recent.titleEnglish ?: recent.titleRomaji
        TitleLanguage.NATIVE -> recent.titleNative ?: recent.titleRomaji
    } ?: recent.title
}

internal fun titleCase(value: String): String =
    value.split('_').joinToString(" ") { word ->
        if (word in setOf("TV", "OVA", "ONA")) word else word.lowercase().replaceFirstChar { it.uppercase() }
    }

internal fun seasonLabel(season: String?, year: Int?): String? =
    listOfNotNull(season?.let(::titleCase), year?.toString()).joinToString(" ").ifBlank { null }
