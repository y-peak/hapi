package app.hapi.companion.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Small, optically matched line icons on a 24-unit grid. Labels belong to the parent controls. */
internal enum class ActionGlyph(val path: String) {
    Files("M2.5 7V6Q2.5 4 4.5 4H9L12 7H19.5Q21.5 7 21.5 9V18Q21.5 20 19.5 20H4.5Q2.5 20 2.5 18V7ZM3 10H21"),
    Terminal("M5 5H19Q21 5 21 7V17Q21 19 19 19H5Q3 19 3 17V7Q3 5 5 5ZM7 9L10 12L7 15M13 15H17"),
    Agent("M4 5L11 12L4 19M13 19H21"),
    Notes("M6 3H18Q21 3 21 6V14L14 21H6Q3 21 3 18V6Q3 3 6 3ZM14 21V16Q14 14 16 14H21M7.5 8H16M7.5 12H11"),
    Outline("M4 6H5M4 12H5M4 18H5M9 6H20M9 12H17M9 18H20"),
    Rename("M4 16L16 4Q18 2 20 4Q22 6 20 8L8 20L3 21ZM14 6L18 10M13 20H21"),
    Export("M12 15V3M7.5 7.5L12 3L16.5 7.5M4 12V18Q4 21 7 21H17Q20 21 20 18V12"),
    Translate("M2 6H14M8 3V6M12 6Q11 14 3 18M5 10Q7 14 11 16M13 21L17.5 10L22 21M15 17H20"),
    Save("M4 5Q4 3 6 3H18Q20 3 20 5V21L12 16L4 21ZM12 6V12M9 9H15"),
    Reopen("M3 5V10H8M3 10Q5 3 12 3A9 9 0 1 1 4 16"),
    Delete("M3 6H21M9 6V3H15V6M5.5 6L6.5 19Q6.7 21 9 21H15Q17.3 21 17.5 19L18.5 6M10 10V17M14 10V17"),
    Unlink("M14 4L15 3A4.3 4.3 0 0 1 21 9L16 14M10 20L9 21A4.3 4.3 0 0 1 3 15L8 10M3 3L21 21"),
    Clock("M12 2.5A9.5 9.5 0 1 1 11.99 2.5ZM12 7V12L15.5 14"),
    Send("M12 20V4M5 11L12 4L19 11"),
}

@Composable
internal fun ActionIcon(glyph: ActionGlyph, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.path).toPath() }
    Canvas(modifier.size(20.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
