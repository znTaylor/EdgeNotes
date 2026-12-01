package com.nullptr.evernotes.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nullptr.evernotes.i18n.AppI18n

enum class ThemeMode(val id: String, val label: String) {
    System("system", "跟随系统"),
    Light("light", "浅色"),
    Dark("dark", "深色"),
    ;

    fun localizedLabel(): String = when (this) {
        System -> AppI18n.t("跟随系统", "System")
        Light -> AppI18n.t("浅色", "Light")
        Dark -> AppI18n.t("深色", "Dark")
    }

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: System
    }
}

enum class AppTheme(val id: String, val label: String, val subtitle: String) {
    Emerald("emerald", "翡翠经典", "清爽自然 · 默认"),
    Paper("paper", "羊皮暖纸", "温暖护眼 · 纸感"),
    Ocean("ocean", "深海静蓝", "清澈专注 · 冷静"),
    Lavender("lavender", "暮紫微光", "柔和雅致 · 灵感"),
    Sakura("sakura", "樱花绯红", "明快温柔 · 雅绯"),
    Ink("ink", "墨韵极简", "纯净黑白 · OLED纯黑"),
    Dynamic("dynamic", "莫奈动态", "跟随壁纸动态取色"),
    ;

    fun localizedLabel(): String = when (this) {
        Emerald -> AppI18n.t("翡翠经典", "Emerald")
        Paper -> AppI18n.t("羊皮暖纸", "Warm Paper")
        Ocean -> AppI18n.t("深海静蓝", "Deep Ocean")
        Lavender -> AppI18n.t("暮紫微光", "Lavender")
        Sakura -> AppI18n.t("樱花绯红", "Sakura")
        Ink -> AppI18n.t("墨韵极简", "Minimal Ink")
        Dynamic -> AppI18n.t("莫奈动态", "Dynamic Color")
    }

    fun localizedSubtitle(): String = when (this) {
        Emerald -> AppI18n.t("清爽自然 · 默认", "Fresh & Crisp · Default")
        Paper -> AppI18n.t("温暖护眼 · 纸感", "Warm & Gentle · Paper")
        Ocean -> AppI18n.t("清澈专注 · 冷静", "Clear & Focused · Calm")
        Lavender -> AppI18n.t("柔和雅致 · 灵感", "Soft & Refined · Muse")
        Sakura -> AppI18n.t("明快温柔 · 雅绯", "Bright & Warm · Rose")
        Ink -> AppI18n.t("纯净黑白 · OLED纯黑", "Pure Mono · True Black")
        Dynamic -> AppI18n.t("跟随壁纸动态取色", "Matches wallpaper palette")
    }

    companion object {
        fun fromId(id: String?): AppTheme = entries.firstOrNull { it.id == id } ?: Emerald

        fun availableEntries(sdkInt: Int = Build.VERSION.SDK_INT): List<AppTheme> =
            if (sdkInt >= Build.VERSION_CODES.S) entries else entries.filter { it != Dynamic }
    }
}

fun resolveDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.System -> systemDark
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

val Brand = Color(0xFF1FB574)

private val EmeraldLight = lightColorScheme(
    primary = Color(0xFF1FB574),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8F3DD),
    onPrimaryContainer = Color(0xFF00391F),
    secondary = Color(0xFF4E6356),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7E8DC),
    onSecondaryContainer = Color(0xFF1B2E23),
    tertiary = Color(0xFF2B6F84),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE9F0EC),
    onSurfaceVariant = Color(0xFF4F5D55),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6FAF8),
    surfaceContainer = Color(0xFFF1F5F3),
    surfaceContainerHigh = Color(0xFFE9EFEA),
    surfaceContainerHighest = Color(0xFFE0E8E3),
    outline = Color(0xFF7B8A81),
    outlineVariant = Color(0xFFD5E0DA),
)

private val EmeraldDark = darkColorScheme(
    primary = Color(0xFF6EDBA4),
    onPrimary = Color(0xFF003920),
    primaryContainer = Color(0xFF005231),
    onPrimaryContainer = Color(0xFF8AF8BF),
    secondary = Color(0xFFB4CCBC),
    onSecondary = Color(0xFF1D3326),
    secondaryContainer = Color(0xFF2E4739),
    onSecondaryContainer = Color(0xFFD0E8D8),
    tertiary = Color(0xFF88D0E6),
    background = Color(0xFF0F172A),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF0F172A),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerLowest = Color(0xFF0B1120),
    surfaceContainerLow = Color(0xFF162033),
    surfaceContainer = Color(0xFF1E293B),
    surfaceContainerHigh = Color(0xFF263449),
    surfaceContainerHighest = Color(0xFF314158),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFF334155),
)

private val PaperLight = lightColorScheme(
    primary = Color(0xFF9A5B25),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF0DEC5),
    onPrimaryContainer = Color(0xFF3D2005),
    secondary = Color(0xFF75604D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBDDD0),
    onSecondaryContainer = Color(0xFF2D2116),
    tertiary = Color(0xFF5D6F47),
    background = Color(0xFFFAF6EE),
    onBackground = Color(0xFF2B231B),
    surface = Color(0xFFFAF6EE),
    onSurface = Color(0xFF2B231B),
    surfaceVariant = Color(0xFFEFE6D6),
    onSurfaceVariant = Color(0xFF6B5B4D),
    surfaceContainerLowest = Color(0xFFFDFBF7),
    surfaceContainerLow = Color(0xFFF5EFE4),
    surfaceContainer = Color(0xFFF3ECE0),
    surfaceContainerHigh = Color(0xFFEBE2D3),
    surfaceContainerHighest = Color(0xFFE3D8C6),
    outline = Color(0xFF8F7D6A),
    outlineVariant = Color(0xFFDDD1BF),
)

private val PaperDark = darkColorScheme(
    primary = Color(0xFFE4B179),
    onPrimary = Color(0xFF3E2208),
    primaryContainer = Color(0xFF4A331C),
    onPrimaryContainer = Color(0xFFFFDCC0),
    secondary = Color(0xFFCBBBA8),
    onSecondary = Color(0xFF33271D),
    secondaryContainer = Color(0xFF473A2D),
    onSecondaryContainer = Color(0xFFE7D8C7),
    tertiary = Color(0xFFB3C79B),
    background = Color(0xFF1B1713),
    onBackground = Color(0xFFEFE7DC),
    surface = Color(0xFF1B1713),
    onSurface = Color(0xFFEFE7DC),
    surfaceVariant = Color(0xFF2D261F),
    onSurfaceVariant = Color(0xFFC4B6A6),
    surfaceContainerLowest = Color(0xFF14110E),
    surfaceContainerLow = Color(0xFF211C17),
    surfaceContainer = Color(0xFF27211B),
    surfaceContainerHigh = Color(0xFF322B23),
    surfaceContainerHighest = Color(0xFF3D352C),
    outline = Color(0xFF8A7A6B),
    outlineVariant = Color(0xFF463C32),
)

private val OceanLight = lightColorScheme(
    primary = Color(0xFF1D6FD8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E7FF),
    onPrimaryContainer = Color(0xFF072B5E),
    secondary = Color(0xFF4D647D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE7F4),
    onSecondaryContainer = Color(0xFF18293D),
    tertiary = Color(0xFF16808B),
    background = Color(0xFFF8FBFF),
    onBackground = Color(0xFF0F1C2E),
    surface = Color(0xFFF8FBFF),
    onSurface = Color(0xFF0F1C2E),
    surfaceVariant = Color(0xFFE6EEF9),
    onSurfaceVariant = Color(0xFF4D5F75),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F6FD),
    surfaceContainer = Color(0xFFEDF4FC),
    surfaceContainerHigh = Color(0xFFE3ECF8),
    surfaceContainerHighest = Color(0xFFD9E5F4),
    outline = Color(0xFF72869E),
    outlineVariant = Color(0xFFCDDAEB),
)

private val OceanDark = darkColorScheme(
    primary = Color(0xFF6CB4FF),
    onPrimary = Color(0xFF042750),
    primaryContainer = Color(0xFF123A66),
    onPrimaryContainer = Color(0xFFD2E7FF),
    secondary = Color(0xFFADC4DC),
    onSecondary = Color(0xFF1A2D41),
    secondaryContainer = Color(0xFF293F57),
    onSecondaryContainer = Color(0xFFD3E4F6),
    tertiary = Color(0xFF6BD2DC),
    background = Color(0xFF0B1524),
    onBackground = Color(0xFFEDF4FF),
    surface = Color(0xFF0B1524),
    onSurface = Color(0xFFEDF4FF),
    surfaceVariant = Color(0xFF18283F),
    onSurfaceVariant = Color(0xFFB5C7DE),
    surfaceContainerLowest = Color(0xFF070E19),
    surfaceContainerLow = Color(0xFF101D30),
    surfaceContainer = Color(0xFF132238),
    surfaceContainerHigh = Color(0xFF1B2E4A),
    surfaceContainerHighest = Color(0xFF233A5A),
    outline = Color(0xFF5D7694),
    outlineVariant = Color(0xFF2B415E),
)

private val LavenderLight = lightColorScheme(
    primary = Color(0xFF6D4AFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5DDFF),
    onPrimaryContainer = Color(0xFF270E6E),
    secondary = Color(0xFF625A78),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8E2F6),
    onSecondaryContainer = Color(0xFF241D36),
    tertiary = Color(0xFF9C4B88),
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF1C172B),
    surface = Color(0xFFFAF8FF),
    onSurface = Color(0xFF1C172B),
    surfaceVariant = Color(0xFFECE6F8),
    onSurfaceVariant = Color(0xFF5D5473),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F1FC),
    surfaceContainer = Color(0xFFF2EEFA),
    surfaceContainerHigh = Color(0xFFEAE3F6),
    surfaceContainerHighest = Color(0xFFE2DAF1),
    outline = Color(0xFF7D7394),
    outlineVariant = Color(0xFFD6CEE8),
)

private val LavenderDark = darkColorScheme(
    primary = Color(0xFFB69DFF),
    onPrimary = Color(0xFF260E66),
    primaryContainer = Color(0xFF3A2970),
    onPrimaryContainer = Color(0xFFE9E0FF),
    secondary = Color(0xFFC5BDDA),
    onSecondary = Color(0xFF2B243E),
    secondaryContainer = Color(0xFF3C3452),
    onSecondaryContainer = Color(0xFFE3DCF6),
    tertiary = Color(0xFFEB9CD2),
    background = Color(0xFF141020),
    onBackground = Color(0xFFF3EFFD),
    surface = Color(0xFF141020),
    onSurface = Color(0xFFF3EFFD),
    surfaceVariant = Color(0xFF251F38),
    onSurfaceVariant = Color(0xFFC5BDDD),
    surfaceContainerLowest = Color(0xFF0E0B17),
    surfaceContainerLow = Color(0xFF1B162A),
    surfaceContainer = Color(0xFF1F1930),
    surfaceContainerHigh = Color(0xFF29223E),
    surfaceContainerHighest = Color(0xFF342C4E),
    outline = Color(0xFF73698F),
    outlineVariant = Color(0xFF3B3256),
)

private val SakuraLight = lightColorScheme(
    primary = Color(0xFFC93B67),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFD9E3),
    onPrimaryContainer = Color(0xFF540D25),
    secondary = Color(0xFF7A5861),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF4E0E6),
    onSecondaryContainer = Color(0xFF321B21),
    tertiary = Color(0xFFB05D3B),
    background = Color(0xFFFFF9FA),
    onBackground = Color(0xFF2A141B),
    surface = Color(0xFFFFF9FA),
    onSurface = Color(0xFF2A141B),
    surfaceVariant = Color(0xFFF7E7EC),
    onSurfaceVariant = Color(0xFF6B4C56),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFDF2F5),
    surfaceContainer = Color(0xFFFBEFF2),
    surfaceContainerHigh = Color(0xFFF6E5EA),
    surfaceContainerHighest = Color(0xFFF0DCE2),
    outline = Color(0xFF8C6B75),
    outlineVariant = Color(0xFFE6CCD4),
)

private val SakuraDark = darkColorScheme(
    primary = Color(0xFFFF9CB8),
    onPrimary = Color(0xFF570C27),
    primaryContainer = Color(0xFF5C1D33),
    onPrimaryContainer = Color(0xFFFFDCE5),
    secondary = Color(0xFFDFBAC4),
    onSecondary = Color(0xFF3E222A),
    secondaryContainer = Color(0xFF52333C),
    onSecondaryContainer = Color(0xFFFADEE5),
    tertiary = Color(0xFFF2B696),
    background = Color(0xFF1C1116),
    onBackground = Color(0xFFFCEEF2),
    surface = Color(0xFF1C1116),
    onSurface = Color(0xFFFCEEF2),
    surfaceVariant = Color(0xFF301E26),
    onSurfaceVariant = Color(0xFFDABEC7),
    surfaceContainerLowest = Color(0xFF140B0F),
    surfaceContainerLow = Color(0xFF24161D),
    surfaceContainer = Color(0xFF291921),
    surfaceContainerHigh = Color(0xFF34212B),
    surfaceContainerHighest = Color(0xFF412A36),
    outline = Color(0xFF8A6773),
    outlineVariant = Color(0xFF4A313C),
)

private val InkLight = lightColorScheme(
    primary = Color(0xFF1A1A1A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5E5E5),
    onPrimaryContainer = Color(0xFF111111),
    secondary = Color(0xFF525252),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBEBEB),
    onSecondaryContainer = Color(0xFF1E1E1E),
    tertiary = Color(0xFF3D3D3D),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF111111),
    surface = Color(0xFFFAFAFA),
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFEBEBEB),
    onSurfaceVariant = Color(0xFF555555),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F5F5),
    surfaceContainer = Color(0xFFF0F0F0),
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFDFDFDF),
    outline = Color(0xFF757575),
    outlineVariant = Color(0xFFD6D6D6),
)

private val InkDark = darkColorScheme(
    primary = Color(0xFFEBEBEB),
    onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF2A2A2A),
    onPrimaryContainer = Color(0xFFF5F5F5),
    secondary = Color(0xFFB5B5B5),
    onSecondary = Color(0xFF1A1A1A),
    secondaryContainer = Color(0xFF242424),
    onSecondaryContainer = Color(0xFFE2E2E2),
    tertiary = Color(0xFFD0D0D0),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF181818),
    onSurfaceVariant = Color(0xFFB8B8B8),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0C0C0C),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1A1A1A),
    surfaceContainerHighest = Color(0xFF242424),
    outline = Color(0xFF666666),
    outlineVariant = Color(0xFF2D2D2D),
)

fun staticColorSchemeFor(theme: AppTheme, dark: Boolean): ColorScheme = when (theme) {
    AppTheme.Emerald, AppTheme.Dynamic -> if (dark) EmeraldDark else EmeraldLight
    AppTheme.Paper -> if (dark) PaperDark else PaperLight
    AppTheme.Ocean -> if (dark) OceanDark else OceanLight
    AppTheme.Lavender -> if (dark) LavenderDark else LavenderLight
    AppTheme.Sakura -> if (dark) SakuraDark else SakuraLight
    AppTheme.Ink -> if (dark) InkDark else InkLight
}

fun resolveColorScheme(theme: AppTheme, dark: Boolean, context: Context): ColorScheme {
    if (theme == AppTheme.Dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    return staticColorSchemeFor(theme, dark)
}

data class EditorThemeSpec(
    val dark: Boolean,
    val bg: String,
    val text: String,
    val muted: String,
    val border: String,
    val toolbarBg: String,
    val toolbarFg: String,
    val toolbarActiveBg: String,
    val toolbarActiveBorder: String,
    val toolbarActiveFg: String,
    val codeBg: String,
    val inlineCodeBg: String,
    val inlineCodeBorder: String,
    val inlineCodeFg: String,
    val accent: String,
    val cardBg: String,
    val placeholder: String,
) {
    fun toCss(): String {
        val dataAttr = if (dark) "dark" else "light"
        return """
            :root, html[data-theme="$dataAttr"] {
              --text: $text;
              --muted: $muted;
              --border: $border;
              --toolbar-bg: $toolbarBg;
              --toolbar-fg: $toolbarFg;
              --toolbar-active-bg: $toolbarActiveBg;
              --toolbar-active-border: $toolbarActiveBorder;
              --toolbar-active-fg: $toolbarActiveFg;
              --code-bg: $codeBg;
              --placeholder: $placeholder;
            }
            html, body, html[data-theme="$dataAttr"], html[data-theme="$dataAttr"] body {
              background: $bg !important;
              color: $text !important;
            }
            .edgeever-prose, .tiptap, .ProseMirror {
              caret-color: $accent;
            }
            .ProseMirror ul[data-type="taskList"] li[data-checked] > label input {
              accent-color: $accent;
            }
            .edgeever-prose a:not(.edgeever-attachment-link):not([href*="/api/v1/resources/"]),
            .ProseMirror a:not(.edgeever-attachment-link):not([href*="/api/v1/resources/"]),
            html[data-theme="$dataAttr"] .edgeever-prose a:not(.edgeever-attachment-link):not([href*="/api/v1/resources/"]),
            html[data-theme="$dataAttr"] .ProseMirror a:not(.edgeever-attachment-link):not([href*="/api/v1/resources/"]) {
              color: $accent;
              text-decoration-color: $accent;
            }
            html[data-theme="$dataAttr"] .edgeever-prose code,
            html[data-theme="$dataAttr"] .ProseMirror code {
              background: $inlineCodeBg;
              border-color: $inlineCodeBorder;
              color: $inlineCodeFg;
            }
            html[data-theme="$dataAttr"] .edgeever-prose pre code,
            html[data-theme="$dataAttr"] .ProseMirror pre code {
              background: transparent;
              border-color: transparent;
              color: inherit;
            }
            html[data-theme="$dataAttr"] .edgeever-prose a.edgeever-attachment-link,
            html[data-theme="$dataAttr"] .ProseMirror a.edgeever-attachment-link,
            html[data-theme="$dataAttr"] .edgeever-prose a[href*="/api/v1/resources/"],
            html[data-theme="$dataAttr"] .ProseMirror a[href*="/api/v1/resources/"] {
              background: $cardBg;
              border-color: $border;
              color: $text;
            }
            html[data-theme="$dataAttr"] .edgeever-prose a.edgeever-attachment-link:after,
            html[data-theme="$dataAttr"] .ProseMirror a.edgeever-attachment-link:after {
              color: $muted;
            }
            html[data-theme="$dataAttr"] .edgeever-image-node.is-selected,
            html[data-theme="$dataAttr"] .edgeever-image-node.ProseMirror-selectednode {
              outline-color: $accent;
            }
            html[data-theme="$dataAttr"] .edgeever-image-size-button.is-active {
              background: $toolbarActiveBg;
              color: $toolbarActiveFg;
            }
        """.trimIndent()
    }
}

fun Color.toCssHex(): String = String.format("#%06x", toArgb() and 0xFFFFFF)

fun ColorScheme.toEditorThemeSpec(dark: Boolean): EditorThemeSpec = EditorThemeSpec(
    dark = dark,
    bg = background.toCssHex(),
    text = onBackground.toCssHex(),
    muted = onSurfaceVariant.toCssHex(),
    border = outlineVariant.toCssHex(),
    toolbarBg = surfaceContainerLow.toCssHex(),
    toolbarFg = onSurfaceVariant.toCssHex(),
    toolbarActiveBg = primaryContainer.toCssHex(),
    toolbarActiveBorder = outline.toCssHex(),
    toolbarActiveFg = onPrimaryContainer.toCssHex(),
    codeBg = surfaceContainerLow.toCssHex(),
    inlineCodeBg = surfaceContainer.toCssHex(),
    inlineCodeBorder = outlineVariant.toCssHex(),
    inlineCodeFg = onSurface.toCssHex(),
    accent = primary.toCssHex(),
    cardBg = surfaceContainer.toCssHex(),
    placeholder = outline.toCssHex(),
)

val LocalDarkTheme = staticCompositionLocalOf { false }

val LocalEditorThemeStyle = staticCompositionLocalOf {
    staticColorSchemeFor(AppTheme.Emerald, false).toEditorThemeSpec(false)
}

val EdgeShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val EdgeTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontSize = 23.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
    ),
)

@Composable
fun EdgeNotesTheme(
    theme: AppTheme = AppTheme.Emerald,
    themeMode: ThemeMode = ThemeMode.System,
    content: @Composable () -> Unit,
) {
    val dark = resolveDarkTheme(themeMode, isSystemInDarkTheme())
    val context = LocalContext.current
    val scheme = resolveColorScheme(theme, dark, context)
    val editorTheme = scheme.toEditorThemeSpec(dark)
    CompositionLocalProvider(
        LocalDarkTheme provides dark,
        LocalEditorThemeStyle provides editorTheme,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = EdgeShapes,
            typography = EdgeTypography,
            content = content,
        )
    }
}
