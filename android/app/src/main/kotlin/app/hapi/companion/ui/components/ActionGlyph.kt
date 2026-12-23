package app.hapi.companion.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import app.hapi.companion.R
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

/** Shared actions and optically matched line icons on a 24-unit grid. Labels belong to the parent controls. */
internal enum class ActionGlyph(val path: String? = null) {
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
    Delete,
    Unlink("M14 4L15 3A4.3 4.3 0 0 1 21 9L16 14M10 20L9 21A4.3 4.3 0 0 1 3 15L8 10M3 3L21 21"),
    Pin,
    Fork("M6 3A2.5 2.5 0 1 1 5.99 3ZM18 3A2.5 2.5 0 1 1 17.99 3ZM6 16A2.5 2.5 0 1 1 5.99 16ZM6 8V16M18 8Q18 13 12 13Q6 13 6 16"),
    Sections("M3 4H10V11H3ZM14 4H21V11H14ZM3 15H10V21H3ZM14 15H21V21H14Z"),
    Plus,
    Clock("M12 2.5A9.5 9.5 0 1 1 11.99 2.5ZM12 7V12L15.5 14"),
    Memory("M12 6Q7 3 2 5V19Q7 17 12 20Q17 17 22 19V5Q17 3 12 6V20M6 9L8 9.4M6 13L8 13.4M16 9.4L18 9"),
    Wallet("M3 8V6Q3 4 5 4H17V8M3 8H19Q21 8 21 10V18Q21 20 19 20H5Q3 20 3 18ZM21 12H16A2 2 0 0 0 16 16H21"),
    Send,
}

@Composable
internal fun ActionIcon(glyph: ActionGlyph, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val bounds = modifier.size(23.dp)
    when (glyph) {
        ActionGlyph.Pin -> return Icon(painterResource(R.drawable.ic_push_pin), null, bounds, tint)
        ActionGlyph.Plus -> return Icon(painterResource(R.drawable.ic_sym_add), null, bounds, tint)
        ActionGlyph.Send -> return Icon(painterResource(R.drawable.ic_sym_arrow_upward), null, bounds, tint)
        ActionGlyph.Delete -> return Icon(Icons.Filled.Delete, null, bounds, tint)
        else -> Unit
    }
    val path = remember(glyph) { PathParser().parsePathString(requireNotNull(glyph.path)).toPath() }
    Canvas(bounds) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
