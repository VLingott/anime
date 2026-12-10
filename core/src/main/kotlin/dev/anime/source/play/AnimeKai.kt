package dev.anime.source.play

/** AnimeKai mirror using the AniKoto frontend with `/watch/` show URLs. */
class AnimeKaiProvider : AnimeSugeProvider() {
    override val id = "animekai"
    override val name = "AnimeKai"
    override val priority = 28

    override val base = System.getenv("ANIMEKAI_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE_URL

    override val section = "watch"

    private companion object {
        const val BASE_URL = "https://animekaitv.to"
    }
}
