package dev.anime.source.play

/** Anichi uses the AniKoto frontend with `/anime/` show URLs. */
class AnichiProvider : AnimeSugeProvider() {
    override val id = "anichi"
    override val name = "Anichi"
    override val priority = 27

    override val base = System.getenv("ANICHI_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE_URL

    private companion object {
        const val BASE_URL = "https://anichi.cz"
    }
}
