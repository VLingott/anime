package dev.anime.web

private val BANDWIDTH = Regex("""[:,]BANDWIDTH=(\d+)""")
private val GROUP = Regex("""GROUP-ID="([^"]*)"""")

/**
 * Master playlist reduced to one variant and the renditions it references. ffmpeg opens every
 * listed variant before playback starts, so handing it the full playlist delays the first frame.
 * A null or unknown [bandwidth] selects the highest variant.
 */
fun singleVariant(master: String, bandwidth: Long?): String {
    val lines = master.lines().map { it.trim() }
    val variants = lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF") }
    if (variants.size <= 1) return master
    fun bandwidthOf(index: Int) = BANDWIDTH.find(lines[index])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val chosen = variants.firstOrNull { bandwidthOf(it) == bandwidth } ?: variants.maxBy(::bandwidthOf)
    val uri = (chosen + 1 until lines.size).firstOrNull { lines[it].isNotEmpty() && !lines[it].startsWith("#") }
        ?: return master
    return lines.filterIndexed { index, line ->
        when {
            index == chosen || index == uri -> true
            line.startsWith("#EXT-X-STREAM-INF") || line.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> false
            line.startsWith("#EXT-X-MEDIA") ->
                GROUP.find(line)?.groupValues?.get(1)?.let { lines[chosen].contains("\"$it\"") } != false
            else -> line.startsWith("#")
        }
    }.joinToString("\n", postfix = "\n")
}
