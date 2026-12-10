package dev.anime.source.play

/** AnimeSogo uses the AniKoto frontend with `/watch/` show URLs. */
class AnimeSogoProvider : AnimeSugeProvider() {
    override val id = "animesogo"
    override val name = "AnimeSogo"
    override val priority = 26

    override val base = System.getenv("ANIMESOGO_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE_URL

    override val section = "watch"

    private companion object {
        const val BASE_URL = "https://animesogo.to"
    }
}
