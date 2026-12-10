package dev.anime.source.play

/**
 * Serienstream is the sister site of AniWorld and runs the same Laravel
 * frontend, only with `/serie/...` instead of `/anime/...`.
 */
class SerienstreamProvider : AniWorldProvider() {
    override val id = "serienstream"
    override val name = "Serienstream"
    override val priority = 15

    override val base = System.getenv("SERIENSTREAM_BASE")?.trim()?.trimEnd('/')
        ?.takeIf { it.startsWith("http") }
        ?: BASE_URL

    override val section = "serie"

    private companion object {
        const val BASE_URL = "https://serienstream.to"
    }
}
