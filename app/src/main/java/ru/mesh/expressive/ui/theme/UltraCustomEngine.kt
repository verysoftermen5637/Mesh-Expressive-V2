package ru.mesh.expressive.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.random.Random

enum class UltraBackgroundEffect(val key: String, val label: String, val subtitle: String) {
    NONE("NONE", "Выключен", "Классический чистый фон"),
    AURORA("AURORA", "Северное сияние", "Шелковистые переливающиеся световые волны"),
    MESH_ORBS("MESH_ORBS", "Жидкая лава", "Крупные плавающие неоновые орбы-градиенты"),
    STARFIELD("STARFIELD", "Глубокий космос", "Мерцающие звёзды и редкие падающие метеоры"),
    CYBER_GRID("CYBER_GRID", "Кибер-сетка", "Перспективная движущаяся сетка Synthwave"),
    MATRIX_RAIN("MATRIX_RAIN", "Цифровой дождь", "Стекающие светящиеся лучи в стиле Матрицы"),
    SAKURA_PETALS("SAKURA_PETALS", "Лепестки сакуры", "Нежные кружащиеся лепестки по экрану"),
    FIREFLIES("FIREFLIES", "Искры и светлячки", "Тёплые мерцающие парящие огоньки"),
    GEOMETRIC_WAVES("GEOMETRIC_WAVES", "Волны Expressive", "Многослойные живые синусоидные волны");

    companion object {
        fun fromKey(k: String?): UltraBackgroundEffect = entries.find { it.key == k } ?: NONE
    }
}

enum class UltraEdgeGlowStyle(val key: String, val label: String) {
    NONE("NONE", "Нет"),
    TOP_AURA("TOP_AURA", "Верхняя аура"),
    FULL_FRAME("FULL_FRAME", "Неоновая рамка"),
    CYBER_CORNERS("CYBER_CORNERS", "Углы Кибер");

    companion object {
        fun fromKey(k: String?): UltraEdgeGlowStyle = entries.find { it.key == k } ?: NONE
    }
}

enum class UltraShapeStyle(val key: String, val label: String) {
    EXPRESSIVE("EXPRESSIVE", "Expressive"),
    BUBBLE("BUBBLE", "Пузыри"),
    SHARP("SHARP", "Острый"),
    BRUTAL("BRUTAL", "Брутализм"),
    CUT_CORNER("CUT_CORNER", "Кибер-срез");

    companion object {
        fun fromKey(k: String?): UltraShapeStyle = entries.find { it.key == k } ?: EXPRESSIVE
    }
}

enum class UltraCardBorderStyle(val key: String, val label: String) {
    NONE("NONE", "Без рамки"),
    HAIRLINE("HAIRLINE", "Стекло"),
    ACCENT_GLOW("ACCENT_GLOW", "Неон-контур"),
    GRADIENT_NEON("GRADIENT_NEON", "Градиент-неон"),
    BRUTAL_SOLID("BRUTAL_SOLID", "Брутал 2.2dp");

    companion object {
        fun fromKey(k: String?): UltraCardBorderStyle = entries.find { it.key == k } ?: NONE
    }
}

enum class UltraColorVibrancy(val key: String, val label: String) {
    PASTEL("PASTEL", "Пастель"),
    STANDARD("STANDARD", "Стандарт"),
    VIVID("VIVID", "Сочный"),
    NEON("NEON", "Неон");

    companion object {
        fun fromKey(k: String?): UltraColorVibrancy = entries.find { it.key == k } ?: STANDARD
    }
}

enum class UltraFontStyle(val key: String, val label: String) {
    DEFAULT("DEFAULT", "Стандарт"),
    SERIF("SERIF", "Книжный Serif"),
    MONOSPACE("MONOSPACE", "Терминал Mono"),
    CURSIVE("CURSIVE", "Каллиграфия");

    companion object {
        fun fromKey(k: String?): UltraFontStyle = entries.find { it.key == k } ?: DEFAULT
    }
}

enum class UltraLetterSpacing(val key: String, val label: String, val deltaSp: Float) {
    TIGHT("TIGHT", "Плотный", -0.35f),
    NORMAL("NORMAL", "Обычный", 0f),
    WIDE("WIDE", "Воздушный", 0.55f);

    companion object {
        fun fromKey(k: String?): UltraLetterSpacing = entries.find { it.key == k } ?: NORMAL
    }
}

enum class UltraMarkShape(val key: String, val label: String) {
    ROUNDED("ROUNDED", "Скруглённый"),
    CIRCLE("CIRCLE", "Круг"),
    COOKIE("COOKIE", "Звезда M3"),
    DIAMOND_CUT("DIAMOND_CUT", "Кристалл"),
    SHARP("SHARP", "Квадрат");

    companion object {
        fun fromKey(k: String?): UltraMarkShape = entries.find { it.key == k } ?: ROUNDED
    }
}

enum class UltraMarkPalette(val key: String, val label: String) {
    CLASSIC("CLASSIC", "Классика"),
    NEON("NEON", "Неон"),
    PASTEL("PASTEL", "Пастель"),
    CANDY("CANDY", "Карамель"),
    MONOCHROME("MONOCHROME", "Монохром");

    companion object {
        fun fromKey(k: String?): UltraMarkPalette = entries.find { it.key == k } ?: CLASSIC
    }
}

enum class UltraHeaderStyle(val key: String, val label: String) {
    CLASSIC("CLASSIC", "Классика"),
    GRADIENT_TEXT("GRADIENT_TEXT", "Градиент"),
    PILL_BADGE("PILL_BADGE", "Капсула"),
    TERMINAL("TERMINAL", "Терминал");

    companion object {
        fun fromKey(k: String?): UltraHeaderStyle = entries.find { it.key == k } ?: CLASSIC
    }
}

enum class UltraDockIndicatorStyle(val key: String, val label: String) {
    PILL("PILL", "Капсула"),
    GRADIENT_PILL("GRADIENT_PILL", "Градиент"),
    NEON_RING("NEON_RING", "Неон-кольцо"),
    GLOW_DOT("GLOW_DOT", "Точка-свет");

    companion object {
        fun fromKey(k: String?): UltraDockIndicatorStyle = entries.find { it.key == k } ?: PILL
    }
}

/**
 * Глобальная конфигурация кастомизации Mesh Expressive V2 (v1.5 Ultra Style Studio).
 */
data class UltraCustomConfig(
    val activePresetId: String = "CUSTOM",
    val backgroundEffect: UltraBackgroundEffect = UltraBackgroundEffect.NONE,
    val backgroundIntensity: Float = 0.65f,
    val backgroundSpeed: Float = 1.0f,
    val edgeGlowStyle: UltraEdgeGlowStyle = UltraEdgeGlowStyle.NONE,
    val shapeStyle: UltraShapeStyle = UltraShapeStyle.EXPRESSIVE,
    val cornerScale: Float = 1.0f,
    val cardBorderStyle: UltraCardBorderStyle = UltraCardBorderStyle.NONE,
    val colorVibrancy: UltraColorVibrancy = UltraColorVibrancy.STANDARD,
    val surfaceTintStrength: Float = 0.0f,
    val fontStyle: UltraFontStyle = UltraFontStyle.DEFAULT,
    val fontScale: Float = 1.0f,
    val letterSpacing: UltraLetterSpacing = UltraLetterSpacing.NORMAL,
    val boldHeaders: Boolean = false,
    val markShape: UltraMarkShape = UltraMarkShape.ROUNDED,
    val markPalette: UltraMarkPalette = UltraMarkPalette.CLASSIC,
    val markGlowEnabled: Boolean = false,
    val headerStyle: UltraHeaderStyle = UltraHeaderStyle.CLASSIC,
    val customHeaderTag: String = "",
    val dockIndicatorStyle: UltraDockIndicatorStyle = UltraDockIndicatorStyle.PILL,
    val dockNeonBorder: Boolean = false,
) {
    val hasActiveAmbientBackground: Boolean
        get() = backgroundEffect != UltraBackgroundEffect.NONE

    fun toJsonString(): String = JSONObject().apply {
        put("preset", activePresetId)
        put("bg", backgroundEffect.key)
        put("bgInt", backgroundIntensity.toDouble())
        put("bgSpd", backgroundSpeed.toDouble())
        put("edge", edgeGlowStyle.key)
        put("shape", shapeStyle.key)
        put("corner", cornerScale.toDouble())
        put("border", cardBorderStyle.key)
        put("vib", colorVibrancy.key)
        put("tint", surfaceTintStrength.toDouble())
        put("font", fontStyle.key)
        put("fScale", fontScale.toDouble())
        put("lSpace", letterSpacing.key)
        put("boldH", boldHeaders)
        put("mShape", markShape.key)
        put("mPal", markPalette.key)
        put("mGlow", markGlowEnabled)
        put("hdr", headerStyle.key)
        put("tag", customHeaderTag.take(14))
        put("dInd", dockIndicatorStyle.key)
        put("dNeon", dockNeonBorder)
    }.toString()

    companion object {
        val DEFAULT = UltraCustomConfig(activePresetId = "DEFAULT")

        fun fromJsonString(raw: String?): UltraCustomConfig {
            if (raw.isNullOrBlank()) return DEFAULT
            return runCatching {
                val o = JSONObject(raw)
                UltraCustomConfig(
                    activePresetId = o.optString("preset", "CUSTOM"),
                    backgroundEffect = UltraBackgroundEffect.fromKey(o.optString("bg")),
                    backgroundIntensity = o.optDouble("bgInt", 0.65).toFloat().coerceIn(0.15f, 1.0f),
                    backgroundSpeed = o.optDouble("bgSpd", 1.0).toFloat().coerceIn(0.0f, 2.5f),
                    edgeGlowStyle = UltraEdgeGlowStyle.fromKey(o.optString("edge")),
                    shapeStyle = UltraShapeStyle.fromKey(o.optString("shape")),
                    cornerScale = o.optDouble("corner", 1.0).toFloat().coerceIn(0.0f, 1.6f),
                    cardBorderStyle = UltraCardBorderStyle.fromKey(o.optString("border")),
                    colorVibrancy = UltraColorVibrancy.fromKey(o.optString("vib")),
                    surfaceTintStrength = o.optDouble("tint", 0.0).toFloat().coerceIn(0.0f, 1.0f),
                    fontStyle = UltraFontStyle.fromKey(o.optString("font")),
                    fontScale = o.optDouble("fScale", 1.0).toFloat().coerceIn(0.85f, 1.20f),
                    letterSpacing = UltraLetterSpacing.fromKey(o.optString("lSpace")),
                    boldHeaders = o.optBoolean("boldH", false),
                    markShape = UltraMarkShape.fromKey(o.optString("mShape")),
                    markPalette = UltraMarkPalette.fromKey(o.optString("mPal")),
                    markGlowEnabled = o.optBoolean("mGlow", false),
                    headerStyle = UltraHeaderStyle.fromKey(o.optString("hdr")),
                    customHeaderTag = o.optString("tag", "").trim().take(14),
                    dockIndicatorStyle = UltraDockIndicatorStyle.fromKey(o.optString("dInd")),
                    dockNeonBorder = o.optBoolean("dNeon", false),
                )
            }.getOrDefault(DEFAULT)
        }
    }
}

/**
 * Полный авторский Theme Pack: меняет сразу базовую тему, акцент, прозрачность и все 20+ параметров UltraCustomConfig.
 */
data class UltraThemePreset(
    val id: String,
    val name: String,
    val tagline: String,
    val previewPrimary: Color,
    val previewSecondary: Color,
    val previewBg: Color,
    val themeMode: String, // "DARK", "LIGHT", "SYSTEM"
    val amoledDark: Boolean,
    val accentPresetId: String,
    val customAccentArgb: Int? = null,
    val translucentCards: Boolean,
    val cardOpacity: Float,
    val dockOpacity: Float,
    val config: UltraCustomConfig,
)

val ULTRA_THEME_PRESETS: List<UltraThemePreset> = listOf(
    UltraThemePreset(
        id = "CYBERPUNK_2077",
        name = "Cyberpunk Neon",
        tagline = "Кибер-сетка, срез углов, градиент-неон и терминал",
        previewPrimary = Color(0xFF00E5FF),
        previewSecondary = Color(0xFFFF2A85),
        previewBg = Color(0xFF070812),
        themeMode = "DARK",
        amoledDark = true,
        accentPresetId = ACCENT_CUSTOM_ID,
        customAccentArgb = 0xFF00E5FF.toInt(),
        translucentCards = true,
        cardOpacity = 0.78f,
        dockOpacity = 0.88f,
        config = UltraCustomConfig(
            activePresetId = "CYBERPUNK_2077",
            backgroundEffect = UltraBackgroundEffect.CYBER_GRID,
            backgroundIntensity = 0.78f,
            backgroundSpeed = 1.15f,
            edgeGlowStyle = UltraEdgeGlowStyle.CYBER_CORNERS,
            shapeStyle = UltraShapeStyle.CUT_CORNER,
            cornerScale = 0.9f,
            cardBorderStyle = UltraCardBorderStyle.GRADIENT_NEON,
            colorVibrancy = UltraColorVibrancy.NEON,
            surfaceTintStrength = 0.22f,
            fontStyle = UltraFontStyle.MONOSPACE,
            fontScale = 0.98f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = true,
            markShape = UltraMarkShape.DIAMOND_CUT,
            markPalette = UltraMarkPalette.NEON,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.GRADIENT_TEXT,
            customHeaderTag = "CYBER",
            dockIndicatorStyle = UltraDockIndicatorStyle.NEON_RING,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "AURORA_GLASS",
        name = "Северное сияние",
        tagline = "Волны авроры, мягкое стекло и сияющий док",
        previewPrimary = Color(0xFF2DD4BF),
        previewSecondary = Color(0xFF818CF8),
        previewBg = Color(0xFF08141E),
        themeMode = "DARK",
        amoledDark = false,
        accentPresetId = "TEAL",
        translucentCards = true,
        cardOpacity = 0.72f,
        dockOpacity = 0.84f,
        config = UltraCustomConfig(
            activePresetId = "AURORA_GLASS",
            backgroundEffect = UltraBackgroundEffect.AURORA,
            backgroundIntensity = 0.82f,
            backgroundSpeed = 0.9f,
            edgeGlowStyle = UltraEdgeGlowStyle.TOP_AURA,
            shapeStyle = UltraShapeStyle.BUBBLE,
            cornerScale = 1.25f,
            cardBorderStyle = UltraCardBorderStyle.HAIRLINE,
            colorVibrancy = UltraColorVibrancy.VIVID,
            surfaceTintStrength = 0.28f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.0f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = false,
            markShape = UltraMarkShape.CIRCLE,
            markPalette = UltraMarkPalette.CANDY,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.GRADIENT_TEXT,
            customHeaderTag = "AURORA",
            dockIndicatorStyle = UltraDockIndicatorStyle.GRADIENT_PILL,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "LIQUID_LAVA",
        name = "Жидкая лава",
        tagline = "Плавающие огненные орбы и сочные акценты",
        previewPrimary = Color(0xFFFF6B4A),
        previewSecondary = Color(0xFFF59E0B),
        previewBg = Color(0xFF190B09),
        themeMode = "DARK",
        amoledDark = false,
        accentPresetId = "CORAL",
        translucentCards = true,
        cardOpacity = 0.76f,
        dockOpacity = 0.88f,
        config = UltraCustomConfig(
            activePresetId = "LIQUID_LAVA",
            backgroundEffect = UltraBackgroundEffect.MESH_ORBS,
            backgroundIntensity = 0.85f,
            backgroundSpeed = 1.0f,
            edgeGlowStyle = UltraEdgeGlowStyle.TOP_AURA,
            shapeStyle = UltraShapeStyle.EXPRESSIVE,
            cornerScale = 1.3f,
            cardBorderStyle = UltraCardBorderStyle.ACCENT_GLOW,
            colorVibrancy = UltraColorVibrancy.VIVID,
            surfaceTintStrength = 0.25f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.02f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = true,
            markShape = UltraMarkShape.COOKIE,
            markPalette = UltraMarkPalette.CANDY,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.PILL_BADGE,
            customHeaderTag = "LAVA",
            dockIndicatorStyle = UltraDockIndicatorStyle.GRADIENT_PILL,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "SAKURA_TOKYO",
        name = "Сакура Токио",
        tagline = "Светлая нежность, лепестки сакуры и звездочки оценок",
        previewPrimary = Color(0xFFEC4899),
        previewSecondary = Color(0xFFF9A8D4),
        previewBg = Color(0xFFFFF1F5),
        themeMode = "LIGHT",
        amoledDark = false,
        accentPresetId = "SAKURA",
        translucentCards = true,
        cardOpacity = 0.82f,
        dockOpacity = 0.90f,
        config = UltraCustomConfig(
            activePresetId = "SAKURA_TOKYO",
            backgroundEffect = UltraBackgroundEffect.SAKURA_PETALS,
            backgroundIntensity = 0.85f,
            backgroundSpeed = 0.95f,
            edgeGlowStyle = UltraEdgeGlowStyle.TOP_AURA,
            shapeStyle = UltraShapeStyle.BUBBLE,
            cornerScale = 1.35f,
            cardBorderStyle = UltraCardBorderStyle.HAIRLINE,
            colorVibrancy = UltraColorVibrancy.PASTEL,
            surfaceTintStrength = 0.35f,
            fontStyle = UltraFontStyle.SERIF,
            fontScale = 1.02f,
            letterSpacing = UltraLetterSpacing.WIDE,
            boldHeaders = false,
            markShape = UltraMarkShape.COOKIE,
            markPalette = UltraMarkPalette.PASTEL,
            markGlowEnabled = false,
            headerStyle = UltraHeaderStyle.PILL_BADGE,
            customHeaderTag = "🌸",
            dockIndicatorStyle = UltraDockIndicatorStyle.PILL,
            dockNeonBorder = false,
        ),
    ),
    UltraThemePreset(
        id = "DEEP_NEBULA",
        name = "Глубокий космос",
        tagline = "AMOLED звёздное небо, метеоры и фиалковый неон",
        previewPrimary = Color(0xFFA78BFA),
        previewSecondary = Color(0xFF38BDF8),
        previewBg = Color(0xFF03030A),
        themeMode = "DARK",
        amoledDark = true,
        accentPresetId = "VIOLET",
        translucentCards = true,
        cardOpacity = 0.74f,
        dockOpacity = 0.86f,
        config = UltraCustomConfig(
            activePresetId = "DEEP_NEBULA",
            backgroundEffect = UltraBackgroundEffect.STARFIELD,
            backgroundIntensity = 0.90f,
            backgroundSpeed = 1.0f,
            edgeGlowStyle = UltraEdgeGlowStyle.FULL_FRAME,
            shapeStyle = UltraShapeStyle.EXPRESSIVE,
            cornerScale = 1.1f,
            cardBorderStyle = UltraCardBorderStyle.ACCENT_GLOW,
            colorVibrancy = UltraColorVibrancy.VIVID,
            surfaceTintStrength = 0.16f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.0f,
            letterSpacing = UltraLetterSpacing.WIDE,
            boldHeaders = false,
            markShape = UltraMarkShape.CIRCLE,
            markPalette = UltraMarkPalette.NEON,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.GRADIENT_TEXT,
            customHeaderTag = "SPACE",
            dockIndicatorStyle = UltraDockIndicatorStyle.GLOW_DOT,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "MATRIX_TERMINAL",
        name = "Матрица",
        tagline = "Цифровой дождь, чистый чёрный и моноширинный код",
        previewPrimary = Color(0xFF00E676),
        previewSecondary = Color(0xFF69F0AE),
        previewBg = Color(0xFF000802),
        themeMode = "DARK",
        amoledDark = true,
        accentPresetId = ACCENT_CUSTOM_ID,
        customAccentArgb = 0xFF00E676.toInt(),
        translucentCards = true,
        cardOpacity = 0.80f,
        dockOpacity = 0.90f,
        config = UltraCustomConfig(
            activePresetId = "MATRIX_TERMINAL",
            backgroundEffect = UltraBackgroundEffect.MATRIX_RAIN,
            backgroundIntensity = 0.80f,
            backgroundSpeed = 1.25f,
            edgeGlowStyle = UltraEdgeGlowStyle.FULL_FRAME,
            shapeStyle = UltraShapeStyle.SHARP,
            cornerScale = 0.45f,
            cardBorderStyle = UltraCardBorderStyle.ACCENT_GLOW,
            colorVibrancy = UltraColorVibrancy.NEON,
            surfaceTintStrength = 0.14f,
            fontStyle = UltraFontStyle.MONOSPACE,
            fontScale = 0.96f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = true,
            markShape = UltraMarkShape.SHARP,
            markPalette = UltraMarkPalette.MONOCHROME,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.TERMINAL,
            customHeaderTag = "ROOT",
            dockIndicatorStyle = UltraDockIndicatorStyle.NEON_RING,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "ROYAL_OBSIDIAN",
        name = "Королевское золото",
        tagline = "Обсидиан AMOLED, золотые искры и книжный Serif",
        previewPrimary = Color(0xFFF59E0B),
        previewSecondary = Color(0xFFFDE047),
        previewBg = Color(0xFF0A0805),
        themeMode = "DARK",
        amoledDark = true,
        accentPresetId = "AMBER",
        translucentCards = true,
        cardOpacity = 0.82f,
        dockOpacity = 0.90f,
        config = UltraCustomConfig(
            activePresetId = "ROYAL_OBSIDIAN",
            backgroundEffect = UltraBackgroundEffect.FIREFLIES,
            backgroundIntensity = 0.85f,
            backgroundSpeed = 0.85f,
            edgeGlowStyle = UltraEdgeGlowStyle.TOP_AURA,
            shapeStyle = UltraShapeStyle.EXPRESSIVE,
            cornerScale = 1.0f,
            cardBorderStyle = UltraCardBorderStyle.ACCENT_GLOW,
            colorVibrancy = UltraColorVibrancy.VIVID,
            surfaceTintStrength = 0.14f,
            fontStyle = UltraFontStyle.SERIF,
            fontScale = 1.02f,
            letterSpacing = UltraLetterSpacing.WIDE,
            boldHeaders = true,
            markShape = UltraMarkShape.DIAMOND_CUT,
            markPalette = UltraMarkPalette.CLASSIC,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.GRADIENT_TEXT,
            customHeaderTag = "VIP",
            dockIndicatorStyle = UltraDockIndicatorStyle.NEON_RING,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "SUNSET_VAPOR",
        name = "Закат Майами",
        tagline = "Малиново-закатные волны и градиентные капсулы",
        previewPrimary = Color(0xFFF43F5E),
        previewSecondary = Color(0xFFFB923C),
        previewBg = Color(0xFF1A0914),
        themeMode = "DARK",
        amoledDark = false,
        accentPresetId = "ROSE",
        translucentCards = true,
        cardOpacity = 0.76f,
        dockOpacity = 0.88f,
        config = UltraCustomConfig(
            activePresetId = "SUNSET_VAPOR",
            backgroundEffect = UltraBackgroundEffect.GEOMETRIC_WAVES,
            backgroundIntensity = 0.82f,
            backgroundSpeed = 1.05f,
            edgeGlowStyle = UltraEdgeGlowStyle.CYBER_CORNERS,
            shapeStyle = UltraShapeStyle.BUBBLE,
            cornerScale = 1.25f,
            cardBorderStyle = UltraCardBorderStyle.GRADIENT_NEON,
            colorVibrancy = UltraColorVibrancy.VIVID,
            surfaceTintStrength = 0.30f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.0f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = true,
            markShape = UltraMarkShape.CIRCLE,
            markPalette = UltraMarkPalette.CANDY,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.GRADIENT_TEXT,
            customHeaderTag = "WAVE",
            dockIndicatorStyle = UltraDockIndicatorStyle.GRADIENT_PILL,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "FROSTED_ICE",
        name = "Хрустальный лёд",
        tagline = "Светлое стекло, ледяные волны и чистый воздух",
        previewPrimary = Color(0xFF0284C7),
        previewSecondary = Color(0xFF38BDF8),
        previewBg = Color(0xFFF0F9FF),
        themeMode = "LIGHT",
        amoledDark = false,
        accentPresetId = "COBALT",
        translucentCards = true,
        cardOpacity = 0.80f,
        dockOpacity = 0.90f,
        config = UltraCustomConfig(
            activePresetId = "FROSTED_ICE",
            backgroundEffect = UltraBackgroundEffect.AURORA,
            backgroundIntensity = 0.55f,
            backgroundSpeed = 0.7f,
            edgeGlowStyle = UltraEdgeGlowStyle.TOP_AURA,
            shapeStyle = UltraShapeStyle.EXPRESSIVE,
            cornerScale = 1.2f,
            cardBorderStyle = UltraCardBorderStyle.HAIRLINE,
            colorVibrancy = UltraColorVibrancy.STANDARD,
            surfaceTintStrength = 0.25f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.0f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = false,
            markShape = UltraMarkShape.ROUNDED,
            markPalette = UltraMarkPalette.PASTEL,
            markGlowEnabled = false,
            headerStyle = UltraHeaderStyle.PILL_BADGE,
            customHeaderTag = "ICE",
            dockIndicatorStyle = UltraDockIndicatorStyle.GRADIENT_PILL,
            dockNeonBorder = false,
        ),
    ),
    UltraThemePreset(
        id = "NEO_BRUTALISM",
        name = "Нео-Брутализм",
        tagline = "Чёткие 2.2dp рамки, строгие углы и максимальный контраст",
        previewPrimary = Color(0xFFEAB308),
        previewSecondary = Color(0xFF18181B),
        previewBg = Color(0xFFFAF8F0),
        themeMode = "LIGHT",
        amoledDark = false,
        accentPresetId = "AMBER",
        translucentCards = false,
        cardOpacity = 1.0f,
        dockOpacity = 1.0f,
        config = UltraCustomConfig(
            activePresetId = "NEO_BRUTALISM",
            backgroundEffect = UltraBackgroundEffect.NONE,
            backgroundIntensity = 0.5f,
            backgroundSpeed = 1.0f,
            edgeGlowStyle = UltraEdgeGlowStyle.NONE,
            shapeStyle = UltraShapeStyle.BRUTAL,
            cornerScale = 0.25f,
            cardBorderStyle = UltraCardBorderStyle.BRUTAL_SOLID,
            colorVibrancy = UltraColorVibrancy.VIVID,
            surfaceTintStrength = 0.12f,
            fontStyle = UltraFontStyle.MONOSPACE,
            fontScale = 1.0f,
            letterSpacing = UltraLetterSpacing.TIGHT,
            boldHeaders = true,
            markShape = UltraMarkShape.SHARP,
            markPalette = UltraMarkPalette.CLASSIC,
            markGlowEnabled = false,
            headerStyle = UltraHeaderStyle.PILL_BADGE,
            customHeaderTag = "BOLD",
            dockIndicatorStyle = UltraDockIndicatorStyle.NEON_RING,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "ACID_RAVE",
        name = "Кислотный неон",
        tagline = "Безумный лайм, пульсирующие орбы и градиентный док",
        previewPrimary = Color(0xFFA3E635),
        previewSecondary = Color(0xFFC084FC),
        previewBg = Color(0xFF070A04),
        themeMode = "DARK",
        amoledDark = true,
        accentPresetId = ACCENT_CUSTOM_ID,
        customAccentArgb = 0xFFA3E635.toInt(),
        translucentCards = true,
        cardOpacity = 0.74f,
        dockOpacity = 0.86f,
        config = UltraCustomConfig(
            activePresetId = "ACID_RAVE",
            backgroundEffect = UltraBackgroundEffect.MESH_ORBS,
            backgroundIntensity = 0.90f,
            backgroundSpeed = 1.45f,
            edgeGlowStyle = UltraEdgeGlowStyle.CYBER_CORNERS,
            shapeStyle = UltraShapeStyle.CUT_CORNER,
            cornerScale = 1.15f,
            cardBorderStyle = UltraCardBorderStyle.GRADIENT_NEON,
            colorVibrancy = UltraColorVibrancy.NEON,
            surfaceTintStrength = 0.20f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.02f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = true,
            markShape = UltraMarkShape.COOKIE,
            markPalette = UltraMarkPalette.NEON,
            markGlowEnabled = true,
            headerStyle = UltraHeaderStyle.GRADIENT_TEXT,
            customHeaderTag = "ACID",
            dockIndicatorStyle = UltraDockIndicatorStyle.GRADIENT_PILL,
            dockNeonBorder = true,
        ),
    ),
    UltraThemePreset(
        id = "APPLE_CLEAN",
        name = "Чистый минимализм",
        tagline = "Сдержанный монохром, стеклянные линии и идеальная читаемость",
        previewPrimary = Color(0xFF475569),
        previewSecondary = Color(0xFF94A3B8),
        previewBg = Color(0xFFF8FAFC),
        themeMode = "LIGHT",
        amoledDark = false,
        accentPresetId = "GRAPHITE",
        translucentCards = false,
        cardOpacity = 1.0f,
        dockOpacity = 0.96f,
        config = UltraCustomConfig(
            activePresetId = "APPLE_CLEAN",
            backgroundEffect = UltraBackgroundEffect.NONE,
            backgroundIntensity = 0.4f,
            backgroundSpeed = 1.0f,
            edgeGlowStyle = UltraEdgeGlowStyle.NONE,
            shapeStyle = UltraShapeStyle.EXPRESSIVE,
            cornerScale = 0.95f,
            cardBorderStyle = UltraCardBorderStyle.HAIRLINE,
            colorVibrancy = UltraColorVibrancy.PASTEL,
            surfaceTintStrength = 0.0f,
            fontStyle = UltraFontStyle.DEFAULT,
            fontScale = 1.0f,
            letterSpacing = UltraLetterSpacing.NORMAL,
            boldHeaders = false,
            markShape = UltraMarkShape.ROUNDED,
            markPalette = UltraMarkPalette.MONOCHROME,
            markGlowEnabled = false,
            headerStyle = UltraHeaderStyle.CLASSIC,
            customHeaderTag = "",
            dockIndicatorStyle = UltraDockIndicatorStyle.PILL,
            dockNeonBorder = false,
        ),
    ),
)

/**
 * Кодирует всю текущую тему (базовые поля + UltraCustomConfig) в компактную строку `MESH1:...`
 * для обмена с друзьями.
 */
fun exportUltraStyleCode(
    themeMode: String,
    amoledDark: Boolean,
    accentPresetId: String,
    customAccentArgb: Int,
    translucentCards: Boolean,
    cardOpacity: Float,
    dockOpacity: Float,
    config: UltraCustomConfig,
): String {
    val envelope = JSONObject().apply {
        put("v", 1)
        put("tm", themeMode)
        put("am", amoledDark)
        put("ac", accentPresetId)
        put("ca", customAccentArgb)
        put("tr", translucentCards)
        put("co", cardOpacity.toDouble())
        put("do", dockOpacity.toDouble())
        put("u", JSONObject(config.toJsonString()))
    }
    val encoded = Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(envelope.toString().toByteArray(StandardCharsets.UTF_8))
    return "MESH1:$encoded"
}

data class ImportedUltraStyle(
    val themeMode: String,
    val amoledDark: Boolean,
    val accentPresetId: String,
    val customAccentArgb: Int,
    val translucentCards: Boolean,
    val cardOpacity: Float,
    val dockOpacity: Float,
    val config: UltraCustomConfig,
)

fun importUltraStyleCode(rawCode: String): ImportedUltraStyle? {
    val trimmed = rawCode.trim()
    if (!trimmed.startsWith("MESH1:", ignoreCase = true)) return null
    return runCatching {
        val b64 = trimmed.substringAfter(":").trim()
        val jsonStr = String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8)
        val obj = JSONObject(jsonStr)
        val uObj = obj.optJSONObject("u")?.toString()
        val mode = obj.optString("tm", "SYSTEM").uppercase().takeIf { it in setOf("SYSTEM", "DARK", "LIGHT") } ?: "SYSTEM"
        ImportedUltraStyle(
            themeMode = mode,
            amoledDark = obj.optBoolean("am", false),
            accentPresetId = obj.optString("ac", ACCENT_MONET_ID).ifBlank { ACCENT_MONET_ID },
            customAccentArgb = obj.optInt("ca", 0xFF6750A4.toInt()),
            translucentCards = obj.optBoolean("tr", false),
            cardOpacity = obj.optDouble("co", 0.78).toFloat().coerceIn(0.35f, 1f),
            dockOpacity = obj.optDouble("do", 0.90).toFloat().coerceIn(0.35f, 1f),
            config = UltraCustomConfig.fromJsonString(uObj),
        )
    }.getOrNull()
}

fun randomizeUltraConfig(seed: Long = System.nanoTime()): Pair<AccentPreset, UltraCustomConfig> {
    val rng = Random(seed)
    val accent = PRESET_ACCENTS[rng.nextInt(PRESET_ACCENTS.size)]
    val effects = UltraBackgroundEffect.entries.filter { it != UltraBackgroundEffect.NONE }
    val cfg = UltraCustomConfig(
        activePresetId = "RANDOM",
        backgroundEffect = effects[rng.nextInt(effects.size)],
        backgroundIntensity = (0.55f + rng.nextFloat() * 0.35f),
        backgroundSpeed = (0.7f + rng.nextFloat() * 0.8f),
        edgeGlowStyle = UltraEdgeGlowStyle.entries[rng.nextInt(UltraEdgeGlowStyle.entries.size)],
        shapeStyle = UltraShapeStyle.entries[rng.nextInt(UltraShapeStyle.entries.size)],
        cornerScale = (0.6f + rng.nextFloat() * 0.75f),
        cardBorderStyle = UltraCardBorderStyle.entries[rng.nextInt(UltraCardBorderStyle.entries.size)],
        colorVibrancy = UltraColorVibrancy.entries[rng.nextInt(UltraColorVibrancy.entries.size)],
        surfaceTintStrength = rng.nextFloat() * 0.38f,
        fontStyle = listOf(UltraFontStyle.DEFAULT, UltraFontStyle.SERIF, UltraFontStyle.MONOSPACE)[rng.nextInt(3)],
        fontScale = 1.0f,
        letterSpacing = UltraLetterSpacing.entries[rng.nextInt(UltraLetterSpacing.entries.size)],
        boldHeaders = rng.nextBoolean(),
        markShape = UltraMarkShape.entries[rng.nextInt(UltraMarkShape.entries.size)],
        markPalette = UltraMarkPalette.entries[rng.nextInt(UltraMarkPalette.entries.size)],
        markGlowEnabled = rng.nextBoolean(),
        headerStyle = UltraHeaderStyle.entries[rng.nextInt(UltraHeaderStyle.entries.size)],
        customHeaderTag = listOf("", "PRO", "ULTRA", "MO", "✨", "VIP")[rng.nextInt(6)],
        dockIndicatorStyle = UltraDockIndicatorStyle.entries[rng.nextInt(UltraDockIndicatorStyle.entries.size)],
        dockNeonBorder = rng.nextBoolean(),
    )
    return accent to cfg
}

fun applyUltraColorTransforms(
    scheme: ColorScheme,
    config: UltraCustomConfig,
    darkTheme: Boolean,
): ColorScheme {
    val saturated = when (config.colorVibrancy) {
        UltraColorVibrancy.STANDARD -> scheme
        UltraColorVibrancy.PASTEL -> scheme.copy(
            primary = lerp(scheme.primary, if (darkTheme) Color.White else scheme.surface, 0.22f),
            tertiary = lerp(scheme.tertiary, if (darkTheme) Color.White else scheme.surface, 0.22f),
            primaryContainer = lerp(scheme.primaryContainer, scheme.surfaceContainerHigh, 0.18f),
        )
        UltraColorVibrancy.VIVID -> scheme.copy(
            primary = boostColorSaturation(scheme.primary, 1.28f),
            secondary = boostColorSaturation(scheme.secondary, 1.22f),
            tertiary = boostColorSaturation(scheme.tertiary, 1.28f),
        )
        UltraColorVibrancy.NEON -> scheme.copy(
            primary = boostColorSaturation(scheme.primary, 1.55f, minValue = if (darkTheme) 0.96f else 0.72f),
            secondary = boostColorSaturation(scheme.secondary, 1.45f, minValue = if (darkTheme) 0.90f else 0.68f),
            tertiary = boostColorSaturation(scheme.tertiary, 1.55f, minValue = if (darkTheme) 0.96f else 0.72f),
        )
    }

    val tint = config.surfaceTintStrength.coerceIn(0f, 1f) * 0.26f
    if (tint <= 0.005f) return saturated
    return saturated.copy(
        background = lerp(saturated.background, saturated.primary, tint * 0.45f),
        surface = lerp(saturated.surface, saturated.primary, tint * 0.45f),
        surfaceContainerLowest = lerp(saturated.surfaceContainerLowest, saturated.primary, tint * 0.55f),
        surfaceContainerLow = lerp(saturated.surfaceContainerLow, saturated.primary, tint * 0.65f),
        surfaceContainer = lerp(saturated.surfaceContainer, saturated.primary, tint * 0.75f),
        surfaceContainerHigh = lerp(saturated.surfaceContainerHigh, saturated.primary, tint * 0.85f),
        surfaceContainerHighest = lerp(saturated.surfaceContainerHighest, saturated.primary, tint),
    )
}

private fun boostColorSaturation(color: Color, factor: Float, minValue: Float = 0f): Color {
    val r = (color.red * 255f).toInt().coerceIn(0, 255)
    val g = (color.green * 255f).toInt().coerceIn(0, 255)
    val b = (color.blue * 255f).toInt().coerceIn(0, 255)
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV(r, g, b, hsv)
    hsv[1] = (hsv[1] * factor).coerceIn(0f, 1f)
    if (minValue > 0f && hsv[2] < minValue) hsv[2] = minValue
    val out = android.graphics.Color.HSVToColor((color.alpha * 255f).toInt().coerceIn(0, 255), hsv)
    return Color(out)
}

fun buildUltraTypography(config: UltraCustomConfig): Typography {
    val base = Typography()
    val family = when (config.fontStyle) {
        UltraFontStyle.DEFAULT -> FontFamily.Default
        UltraFontStyle.SERIF -> FontFamily.Serif
        UltraFontStyle.MONOSPACE -> FontFamily.Monospace
        UltraFontStyle.CURSIVE -> FontFamily.Cursive
    }
    val scale = config.fontScale.coerceIn(0.85f, 1.20f)
    val lsDelta = config.letterSpacing.deltaSp

    fun TextStyle.adapt(isHeader: Boolean = false): TextStyle {
        val scaledSize = if (fontSize != TextUnit.Unspecified) (fontSize.value * scale).sp else fontSize
        val scaledLine = if (lineHeight != TextUnit.Unspecified) (lineHeight.value * scale).sp else lineHeight
        val baseLs = if (letterSpacing != TextUnit.Unspecified) letterSpacing.value else 0f
        val finalWeight = if (isHeader && config.boldHeaders) FontWeight.ExtraBold else fontWeight
        return copy(
            fontFamily = family,
            fontSize = scaledSize,
            lineHeight = scaledLine,
            letterSpacing = (baseLs + lsDelta).sp,
            fontWeight = finalWeight,
        )
    }

    return Typography(
        displayLarge = base.displayLarge.adapt(isHeader = true),
        displayMedium = base.displayMedium.adapt(isHeader = true),
        displaySmall = base.displaySmall.adapt(isHeader = true),
        headlineLarge = base.headlineLarge.adapt(isHeader = true),
        headlineMedium = base.headlineMedium.adapt(isHeader = true),
        headlineSmall = base.headlineSmall.adapt(isHeader = true),
        titleLarge = base.titleLarge.adapt(isHeader = true),
        titleMedium = base.titleMedium.adapt(isHeader = true),
        titleSmall = base.titleSmall.adapt(isHeader = true),
        bodyLarge = base.bodyLarge.adapt(),
        bodyMedium = base.bodyMedium.adapt(),
        bodySmall = base.bodySmall.adapt(),
        labelLarge = base.labelLarge.adapt(),
        labelMedium = base.labelMedium.adapt(),
        labelSmall = base.labelSmall.adapt(),
    )
}

fun buildUltraShapes(config: UltraCustomConfig): Shapes {
    val k = config.cornerScale.coerceIn(0.0f, 1.6f)
    fun mk(baseDp: Float): androidx.compose.foundation.shape.CornerBasedShape {
        val r = (baseDp * k).dp
        return when (config.shapeStyle) {
            UltraShapeStyle.EXPRESSIVE -> RoundedCornerShape(r)
            UltraShapeStyle.BUBBLE -> RoundedCornerShape((baseDp * k * 1.35f).dp)
            UltraShapeStyle.SHARP -> RoundedCornerShape((baseDp * k * 0.35f).dp)
            UltraShapeStyle.BRUTAL -> RoundedCornerShape((baseDp * k * 0.18f).dp)
            UltraShapeStyle.CUT_CORNER -> CutCornerShape((baseDp * k * 0.72f).dp)
        }
    }
    return Shapes(
        extraSmall = mk(6f),
        small = mk(10f),
        medium = mk(16f),
        large = mk(24f),
        extraLarge = mk(30f),
    )
}

fun ultraMarkShapeFor(style: UltraMarkShape, fallbackCorner: Dp): Shape = when (style) {
    UltraMarkShape.ROUNDED -> RoundedCornerShape(fallbackCorner)
    UltraMarkShape.CIRCLE -> CircleShape
    UltraMarkShape.COOKIE -> M3Cookie7Shape(points = 8)
    UltraMarkShape.DIAMOND_CUT -> CutCornerShape(percent = 24)
    UltraMarkShape.SHARP -> RoundedCornerShape(4.dp)
}

fun ultraCardBorderStroke(
    config: UltraCustomConfig,
    colorScheme: ColorScheme,
    darkTheme: Boolean,
): BorderStroke? = when (config.cardBorderStyle) {
    UltraCardBorderStyle.NONE -> null
    UltraCardBorderStyle.HAIRLINE -> BorderStroke(
        width = 0.85.dp,
        color = if (darkTheme) Color.White.copy(alpha = 0.16f) else colorScheme.outlineVariant.copy(alpha = 0.55f),
    )
    UltraCardBorderStyle.ACCENT_GLOW -> BorderStroke(
        width = 1.35.dp,
        color = colorScheme.primary.copy(alpha = if (darkTheme) 0.62f else 0.45f),
    )
    UltraCardBorderStyle.GRADIENT_NEON -> BorderStroke(
        width = 1.55.dp,
        brush = Brush.linearGradient(
            colors = listOf(
                colorScheme.primary.copy(alpha = if (darkTheme) 0.88f else 0.72f),
                colorScheme.tertiary.copy(alpha = if (darkTheme) 0.85f else 0.68f),
                colorScheme.secondary.copy(alpha = if (darkTheme) 0.75f else 0.60f),
            ),
        ),
    )
    UltraCardBorderStyle.BRUTAL_SOLID -> BorderStroke(
        width = 2.2.dp,
        color = if (darkTheme) colorScheme.primary else Color(0xFF141414),
    )
}

val LocalUltraCustom = staticCompositionLocalOf { UltraCustomConfig.DEFAULT }
