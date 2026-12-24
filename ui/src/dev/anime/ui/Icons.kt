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
    val Mark = ImageVector.Builder("mark", 32.dp, 32.dp, 32f, 32f)
        .addPath(
            addPathNodes("M9 0h14a9 9 0 0 1 9 9v14a9 9 0 0 1-9 9H9a9 9 0 0 1-9-9V9a9 9 0 0 1 9-9z"),
            fill = SolidColor(Palette.Ink),
        )
        .addPath(
            addPathNodes("M12 9.200v13.600a1 1 0 0 0 1.500 0.860l11.200-6.800a1 1 0 0 0 0-1.720l-11.200-6.800a1 1 0 0 0-1.500 0.860z"),
            fill = SolidColor(Color.Black),
        )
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
