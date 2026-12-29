package com.jerryblum.mail.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** One hand-drawn set: 1.6 px strokes on a 24 px grid. */
object Icons {
    private fun icon(name: String, d: String, width: Float = 1.6f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(d).toNodes(),
        stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

    val search by lazy { icon("search", "M11 4.5a6.5 6.5 0 1 1 0 13a6.5 6.5 0 1 1 0 -13M16 16l4.5 4.5") }
    val back by lazy { icon("back", "M20 12H4.5M11 5l-7 7 7 7") }
    val archive by lazy { icon("archive", "M4 8.5h16V19a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1zM3 4.5h18v4H3zM10 12.5h4") }
    val trash by lazy { icon("trash", "M4.5 6.5h15M9.5 6.5v-2h5v2M6.5 6.5l.8 13h9.4l.8-13M10.5 10.5v5.5M13.5 10.5v5.5") }
    val unread by lazy { icon("unread", "M3.5 6.500h11M3.500 6.500v12h17v-8M4 7l8 6l4.500-3.300M19 3.500a2 2 0 1 1 0 4a2 2 0 1 1 0 -4") }
    val pen by lazy { icon("pen", "M4.5 19.5l1-4.2L16.2 4.6a1.6 1.6 0 0 1 2.3 0l.9.9a1.6 1.6 0 0 1 0 2.3L8.7 18.5z") }
    val reply by lazy { icon("reply", "M10 6l-6 5.5L10 17v-3.5c5 0 8 1.5 10 5 0-6-4-9-10-9z") }
    val close by lazy { icon("close", "M6 6l12 12M18 6L6 18") }
    val clip by lazy { icon("clip", "M19.5 11.5l-7.8 7.8a4.8 4.8 0 0 1-6.8-6.8l8-8a3.2 3.2 0 0 1 4.5 4.500l-7.900 7.900a1.600 1.600 0 0 1-2.200-2.200l7.200-7.200") }
    val photo by lazy { icon("photo", "M5 5h14a1.5 1.5 0 0 1 1.5 1.5v11a1.500 1.500 0 0 1-1.500 1.500h-14a1.500 1.500 0 0 1-1.500-1.500v-11a1.500 1.500 0 0 1 1.500-1.500M4 16.500l4.500-4.500 3.500 3.500 3-3 5 4.500M15.500 7.800a1.200 1.200 0 1 1 0 2.400a1.200 1.200 0 1 1 0 -2.400") }
    val download by lazy { icon("download", "M12 4.5v11M7 11l5 5 5-5M5 19.5h14") }
    val chevron by lazy { icon("chevron", "M7 10l5 5 5-5") }
    val settings by lazy { icon("settings", "M4 8h9M19 8h1M4 16h1M11 16h9M16 5.500a2.500 2.500 0 1 1 0 5a2.500 2.500 0 1 1 0 -5M8 13.500a2.500 2.500 0 1 1 0 5a2.500 2.500 0 1 1 0 -5") }
    val bell by lazy { icon("bell", "M6 16.500V11a6 6 0 0 1 12 0v5.500l1.500 1.500h-15zM10 20.500a2.200 2.200 0 0 0 4 0") }
    val bellOff by lazy { icon("bellOff", "M8 6.500a6 6 0 0 1 10 4.500v4M6 10.500v6L4.500 18H17M10 20.500a2.200 2.200 0 0 0 4 0M4 4l16 16") }
    val parcel by lazy { icon("parcel", "M4 8l8-4 8 4v8.500l-8 4-8-4zM4 8l8 4 8-4M12 12v8.500M8 6l8 4", 1.2f) }
    val file by lazy { icon("file", "M6.500 3.500h7l4 4v13h-11zM13.500 3.500v4h4M9.500 12.500h5M9.500 16h5", 1.2f) }
}
