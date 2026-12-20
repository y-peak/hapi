package app.hapi.companion.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Wash(val ink: Color, val mist: Color, val night: Color, val glow: Color) {
    Sky(Color(0xFF235EB0), Color(0xFFE1EFFF), Color(0xFF203856), Color(0xFFA9D4FF)),
    Iris(Color(0xFF6742B6), Color(0xFFEDE7FF), Color(0xFF392E57), Color(0xFFD2BBFF)),
    Mint(Color(0xFF08715F), Color(0xFFD9F7EE), Color(0xFF153F40), Color(0xFF88E2CE)),
    Slate(Color(0xFF46587E), Color(0xFFE8ECF3), Color(0xFF303A50), Color(0xFFAEC3EB)),
    Amber(Color(0xFF984600), Color(0xFFFFEBD2), Color(0xFF492C17), Color(0xFFFFC17D)),
    Rose(Color(0xFFA53967), Color(0xFFFFE5EF), Color(0xFF502A42), Color(0xFFFFB4D4)),
}

@Composable
internal fun TintTile(wash: Wash, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    Box(modifier.size(38.dp).background(if (dark) wash.night else wash.mist, RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides if (dark) wash.glow else wash.ink, content = content)
    }
}

internal fun peakScheme(base: ColorScheme, dark: Boolean, dynamic: Boolean): ColorScheme {
    fun accent(value: Color) = if (dynamic) lerp(value, base.primary, .12f) else value
    return if (!dark) base.copy(
        background = Color(0xFFF6F7FC), onBackground = Color(0xFF202437),
        surface = Color.White, onSurface = Color(0xFF202437),
        surfaceTint = Color(0xFF777AE5), surfaceVariant = Color(0xFFEEEFFA),
        onSurfaceVariant = Color(0xFF565E74), outline = Color(0xFF757D93), outlineVariant = Color(0xFFE2E5F1),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F9FE),
        surfaceContainer = Color(0xFFEFF1FA), surfaceContainerHigh = Color(0xFFE9ECF7),
        surfaceContainerHighest = Color(0xFFE2E6F3), surfaceBright = Color.White, surfaceDim = Color(0xFFE3E6EF),
        primary = accent(Color(0xFF5157CC)), onPrimary = Color.White,
        primaryContainer = Color(0xFFE6E6FF), onPrimaryContainer = Color(0xFF383D92),
        secondary = Wash.Sky.ink, onSecondary = Color.White,
        secondaryContainer = Wash.Sky.mist, onSecondaryContainer = Wash.Sky.ink,
        tertiary = Wash.Rose.ink, onTertiary = Color.White,
        tertiaryContainer = Wash.Rose.mist, onTertiaryContainer = Wash.Rose.ink,
        inversePrimary = Color(0xFFC4C7FF), inverseSurface = Color(0xFF2D3046), inverseOnSurface = Color.White,
    ) else base.copy(
        background = Color(0xFF10121B), onBackground = Color(0xFFF3F4FF),
        surface = Color(0xFF191D2B), onSurface = Color(0xFFF3F4FF),
        surfaceTint = Color(0xFFB6BCFF), surfaceVariant = Color(0xFF2A3043),
        onSurfaceVariant = Color(0xFFBCC3D8), outline = Color(0xFF8990A9), outlineVariant = Color(0xFF33394E),
        surfaceContainerLowest = Color(0xFF10121B), surfaceContainerLow = Color(0xFF1D2132),
        surfaceContainer = Color(0xFF24283B), surfaceContainerHigh = Color(0xFF2B3045),
        surfaceContainerHighest = Color(0xFF353B50), surfaceBright = Color(0xFF363C53), surfaceDim = Color(0xFF12141E),
        primary = accent(Color(0xFFB8BEFF)), onPrimary = Color(0xFF252968),
        primaryContainer = Color(0xFF363B79), onPrimaryContainer = Color(0xFFE2E5FF),
        secondary = Wash.Sky.glow, onSecondary = Color(0xFF122F56),
        secondaryContainer = Wash.Sky.night, onSecondaryContainer = Wash.Sky.glow,
        tertiary = Wash.Rose.glow, onTertiary = Color(0xFF510D31),
        tertiaryContainer = Wash.Rose.night, onTertiaryContainer = Wash.Rose.glow,
        inversePrimary = Color(0xFF4045B0), inverseSurface = Color(0xFFE9EAFE), inverseOnSurface = Color(0xFF222537),
    )
}

internal val peakShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(19.dp), large = RoundedCornerShape(23.dp), extraLarge = RoundedCornerShape(27.dp),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeakTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        title = { ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), title) },
        navigationIcon = {
            Box(contentAlignment = Alignment.Center) {
                Spacer(Modifier.size(37.dp).background(colors.primaryContainer.copy(alpha = .65f), CircleShape))
                navigationIcon()
            }
        },
        actions = actions, modifier = modifier,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.background, navigationIconContentColor = colors.onPrimaryContainer,
            titleContentColor = colors.onBackground, actionIconContentColor = colors.onSurfaceVariant,
        ),
    )
}
