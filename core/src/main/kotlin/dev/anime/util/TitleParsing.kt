package dev.anime.util

private val seasonMarker = Regex(
    "(?i)(\\b(\\d+(st|nd|rd|th)\\s+season|season\\s+\\d+|part\\s+\\d+|cour\\s+\\d+)\\b|\\s(ii|iii|iv|v|vi|vii|viii|ix|x)$)",
)
private val moviePrefix = Regex("""^(?:gekijouban|劇場版)\s*""", RegexOption.IGNORE_CASE)
private val movieSuffix = Regex(
    """(?:[\s:–-]+(?:(?:the\s+)?movie|(?:der\s+)?film)|\s*\[movie])+[\s–-]*$""",
    RegexOption.IGNORE_CASE,
)

fun hasSeasonMarker(title: String): Boolean = seasonMarker.containsMatchIn(title)

fun stripMovieMarkers(title: String): String = title.replace(moviePrefix, "").replace(movieSuffix, "").trim()

fun stripSeasonMarkers(title: String): String {
    var current = title
    while (true) {
        val next = current.replace(seasonMarker, "").trim()
        if (next == current) return current
        current = next
    }
}
