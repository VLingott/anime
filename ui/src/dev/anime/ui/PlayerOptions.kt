package dev.anime.ui

import dev.anime.model.PlaySource

internal fun languageLabelFor(track: PlayerAudioTrack, source: PlaySource?): String {
    val label = track.label.trim()
    return if (label.equals("Native", ignoreCase = true) || label.startsWith("Track ", ignoreCase = true)) {
        source?.languages?.firstOrNull() ?: label
    } else {
        label
    }
}

internal fun buildResolutionOptions(
    sources: List<PlaySource>,
    index: Int,
    session: PlayerSession?,
    probed: Map<String, List<PlayerResolution>>,
    language: String,
): List<PlayerResolutionOption> {
    val out = LinkedHashMap<String, PlayerResolutionOption>()
    val activeId = session?.activeResolutionId
    val currentSource = sources.getOrNull(index)
    val currentMatches = currentSource?.languages?.any { it.equals(language, ignoreCase = true) } ?: true

    if (currentMatches) {
        out["Auto"] = PlayerResolutionOption(
            label = "Auto",
            id = "auto",
            sourceIndex = index,
            selected = activeId == null || activeId == "auto",
        )
        session?.resolutions?.forEach { resolution ->
            if (resolution.id == "auto") return@forEach
            out[resolution.label] = PlayerResolutionOption(
                label = resolution.label,
                id = resolution.id,
                sourceIndex = index,
                selected = resolution.selected || resolution.id == activeId,
            )
        }
    }
    sources.forEachIndexed { sourceIndex, source ->
        if (source.languages.none { it.equals(language, ignoreCase = true) }) return@forEachIndexed
        probed[source.url].orEmpty().forEach { resolution ->
            if (!out.containsKey(resolution.label)) {
                out[resolution.label] = PlayerResolutionOption(
                    label = resolution.label,
                    id = resolution.id,
                    sourceIndex = sourceIndex,
                    selected = false,
                )
            }
        }
    }
    return orderResolutionOptions(out.values.toList())
}

private val qualityHeightPattern = Regex("""(?<!\d)(\d{3,4})[pi]\b""", RegexOption.IGNORE_CASE)
private val qualityDimensionPattern = Regex("""(?<!\d)\d{3,4}x(\d{3,4})\b""", RegexOption.IGNORE_CASE)
private val qualityBitratePattern = Regex("""(\d+)\s*kbps""", RegexOption.IGNORE_CASE)

/** Auto first, then known heights high to low, then bitrate-labelled streams. */
private fun orderResolutionOptions(options: List<PlayerResolutionOption>): List<PlayerResolutionOption> {
    val auto = options.filter { it.id == "auto" || it.label.equals("Auto", true) }
    val rest = options.filterNot { it.id == "auto" || it.label.equals("Auto", true) }
    return auto + rest.sortedWith(
        compareByDescending<PlayerResolutionOption> { qualityHeight(it.label) ?: -1 }
            .thenByDescending { qualityBitrate(it.label) }
            .thenBy { it.label.lowercase() },
    )
}

private fun qualityHeight(label: String): Int? {
    val lower = label.lowercase()
    if (lower.contains("8k") || lower.contains("4320")) return 4320
    if (lower.contains("4k") || lower.contains("uhd") || lower.contains("2160")) return 2160
    qualityHeightPattern.find(lower)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    return qualityDimensionPattern.find(lower)?.groupValues?.get(1)?.toIntOrNull()
}

private fun qualityBitrate(label: String): Long =
    qualityBitratePattern.find(label)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

internal fun buildLanguages(sources: List<PlaySource>, index: Int, session: PlayerSession?): List<PlayerLanguage> {
    val out = LinkedHashMap<String, PlayerLanguage>()
    val source = sources.getOrNull(index)
    session?.audioTracks?.forEach { track ->
        val label = languageLabelFor(track, source)
        if (out[label] == null) {
            out[label] = PlayerLanguage(
                label = label,
                trackId = track.id,
                sourceIndex = null,
                selected = track.id == session.activeAudioId || track.selected,
            )
        }
    }
    sources.forEachIndexed { sourceIndex, playSource ->
        playSource.languages.forEach { language ->
            if (out[language] == null) {
                out[language] = PlayerLanguage(language, trackId = null, sourceIndex = sourceIndex, selected = false)
            }
        }
    }
    return out.values.toList()
}
