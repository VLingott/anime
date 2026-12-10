package dev.anime.source.play

/** AniWave mirror using the AniKoto frontend with `/watch/` show URLs. */
class AniWaveProvider : AnimeSugeProvider() {
    override val id = "aniwave"
    override val name = "AniWave"
    override val priority = 29

    override val base = System.getenv("ANIWAVE_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE_URL

    override val section = "watch"

    private companion object {
        const val BASE_URL = "https://animewave.to"
    }
}
