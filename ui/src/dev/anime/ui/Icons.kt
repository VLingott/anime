package dev.anime.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object AppIcons {
    val Home = stroke("home", "M4 10.5L12 4l8 6.500V19a1 1 0 0 1-1 1h-4.500v-6h-5v6H5a1 1 0 0 1-1-1z")
    val Search = stroke("search", "M11 4a7 7 0 1 0 0 14a7 7 0 0 0 0-14z M20 20l-4-4")
    val Download = stroke("download", "M12 4v11 M7.500 10.500L12 15l4.500-4.500 M5 19.500h14")
    val Settings = stroke("settings", gear() + "M12 9a3 3 0 1 0 0 6a3 3 0 0 0 0-6z")
    val Back = stroke("back", "M19 12H5 M11 6l-6 6l6 6")
    val Close = stroke("close", "M6.500 6.500l11 11 M17.500 6.500l-11 11")
    val Filter = stroke("filter", "M4 7h16 M7 12h10 M10 17h4")
    val Sort = stroke("sort", "M8 19V5 M4.500 8.500L8 5l3.500 3.500 M16 5v14 M12.500 15.500L16 19l3.500-3.500")
    val Language = stroke(
        "language",
        "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 0 0 0-17z M3.500 12h17 " +
            "M12 3.500c2.300 2.300 3.500 5.300 3.500 8.500s-1.200 6.200-3.500 8.500c-2.300-2.300-3.500-5.300-3.500-8.500s1.200-6.200 3.500-8.500z",
    )
    val Check = stroke("check", "M5 12.500l4.500 4.500L19 7.500", 2.4f)
    val ChevronLeft = stroke("chevron-left", "M14.500 6.500L9 12l5.500 5.500")
    val ChevronRight = stroke("chevron-right", "M9.500 6.500L15 12l-5.500 5.500")
    val Info = stroke("info", "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 0 0 0-17z M12 11v5 M12 8v0.010")
    val Trash = stroke(
        "trash",
        "M5 7h14 M9.500 7V4.500h5V7 M7 7l0.800 12.500h8.400L17 7 M10.500 11v5 M13.500 11v5",
    )
    val Forward = stroke("forward", "M19.500 12a7.500 7.500 0 1 1-2.200-5.300L19.500 9 M19.500 4.500V9H15")
    val Rewind = stroke("rewind", "M4.500 12a7.500 7.500 0 1 0 2.200-5.300L4.500 9 M4.500 4.500V9H9")
    val Alert = stroke("alert", "M12 5v8.500 M12 18.500v0.010", 2.4f)
    val Volume = stroke(
        "volume",
        "M4 9.500v5h3.500L12 18.500v-13L7.500 9.500z M15.500 9a4.200 4.200 0 0 1 0 6 M18 6.500a7.800 7.800 0 0 1 0 11",
    )
    val Captions = stroke(
        "captions",
        "M5 5.500h14a1.500 1.500 0 0 1 1.500 1.500v10a1.500 1.500 0 0 1-1.500 1.500H5a1.500 1.500 0 0 1-1.500-1.500V7a1.500 1.500 0 0 1 1.500-1.500z " +
            "M10.500 10.700a2 2 0 1 0 0 2.600 M17 10.700a2 2 0 1 0 0 2.600",
    )
    val Fullscreen = stroke("fullscreen", "M4.500 9V4.500H9 M15 4.500h4.500V9 M19.500 15v4.500H15 M9 19.500H4.500V15")
    val FullscreenExit = stroke("fullscreen-exit", "M9 4.500V9H4.500 M19.500 9H15V4.500 M15 19.500V15h4.500 M4.500 15H9v4.500")
    val Eye = stroke(
        "eye",
        "M2.500 12s3.500-6.500 9.500-6.500s9.500 6.500 9.500 6.500s-3.500 6.500-9.500 6.500s-9.500-6.500-9.500-6.500z " +
            "M12 9.250a2.750 2.750 0 1 0 0 5.500a2.750 2.750 0 0 0 0-5.500z",
    )
    val Server = stroke(
        "server",
        "M5 4.500h14a1 1 0 0 1 1 1v4.500a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5.500a1 1 0 0 1 1-1z " +
            "M5 13h14a1 1 0 0 1 1 1v4.500a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V14a1 1 0 0 1 1-1z M7.500 7.750v0.010 M7.500 16.250v0.010",
    )
    val Drive = stroke("drive", "M4 14h16 M6.500 5h11l2.500 9v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-4z M7.500 16.500v0.010")
    val External = stroke("external", "M13.500 5H19v5.500 M19 5l-8 8 M17 14v4a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1h4")
    val PlayOutline = stroke("play-outline", PLAY)
    val Play = fill("play", PLAY)
    val Pause = fill(
        "pause",
        "M7.500 4.500h1.500a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H7.500a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1z " +
            "M15 4.500h1.500a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H15a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1z",
    )
    val Star = fill("star", "M12 3l2.750 5.600l6.150 0.900l-4.450 4.300l1.050 6.100L12 17l-5.500 2.900l1.050-6.100L3.100 9.500l6.150-0.900z")
    private val Red = Color(0xFFE5342B)

    val Mark = ImageVector.Builder("mark", 34.dp, 34.dp, 92f, 92f)
        .addGroup(translationX = -8f, translationY = -4f)
        .addPath(addPathNodes("M54 17A33 33 0 1 1 54 83A33 33 0 1 1 54 17Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M54 41C50.500 39 47.500 38 45 37.500C41 30 35 24 28 20C25 30 23.500 42 24 53C25 66 40 76 47 84C49.500 87 52 88 54 88C56 88 58.5 87 61 84C68 76 83 66 84 53C84.5 42 83 30 80 20C73 24 67 30 63 37.5C60.5 38 57.5 39 54 41Z"), fill = SolidColor(Palette.Ink))
        .addPath(addPathNodes("M30.500 27C36 31 39.500 35 41.500 39.500C36 41 32 44 29 48C28 41 29 33 30.500 27Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M77.5 27C72 31 68.5 35 66.5 39.5C72 41 76 44 79 48C80 41 79 33 77.5 27Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M28.500 64.500C33 67 37 68.500 41.500 69C37.500 70.500 32.500 69.500 28.500 64.500Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M79.5 64.5C75 67 71 68.5 66.5 69C70.5 70.5 75.5 69.5 79.5 64.5Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M34 72C38 73.500 41 74 45 73.500C42 76 38 76 34 72Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M74 72C70 73.5 67 74 63 73.5C66 76 70 76 74 72Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M30.500 54C38 52.500 45 57 48.500 65C41 66 33.500 62.500 30.500 54Z"), fill = SolidColor(Color.Black))
        .addPath(addPathNodes("M77.5 54C70 52.5 63 57 59.5 65C67 66 74.5 62.5 77.5 54Z"), fill = SolidColor(Color.Black))
        .addPath(addPathNodes("M50.200 45.800C50.200 44.600 51.400 43.900 52.400 44.500L60 49C61 49.600 61 51 60 51.600L52.400 56.100C51.400 56.700 50.200 56 50.200 54.800Z"), fill = SolidColor(Red))
        .addPath(addPathNodes("M50.500 78.500C52.500 77.500 55.500 77.500 57.500 78.500C57 81 55.500 82.500 54 82.500C52.500 82.500 51 81 50.500 78.500Z"), fill = SolidColor(Color.Black))
        .clearGroup()
        .build()

    private const val PLAY = "M7 5v14a0.800 0.800 0 0 0 1.220 0.680l11.300-7a0.800 0.800 0 0 0 0-1.360l-11.300-7a0.800 0.800 0 0 0-1.220 0.680z"

    private fun stroke(name: String, data: String, width: Float = 1.75f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                addPathNodes(data),
                stroke = SolidColor(Color.White),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    private fun fill(name: String, data: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(addPathNodes(data), fill = SolidColor(Color.White))
            .build()

    private fun gear(): String {
        val teeth = 8
        val step = 2 * PI / teeth
        fun point(angle: Double, radius: Double) = "${12 + radius * sin(angle)} ${12 - radius * cos(angle)}"
        return (0 until teeth).joinToString(" ", postfix = "z ") { tooth ->
            val center = tooth * step
            listOf(-0.30 to 6.9, -0.19 to 9.0, 0.19 to 9.0, 0.30 to 6.9).mapIndexed { index, (offset, radius) ->
                (if (tooth == 0 && index == 0) "M" else "L") + point(center + offset * step * 0.95, radius)
            }.joinToString(" ")
        }
    }
}
