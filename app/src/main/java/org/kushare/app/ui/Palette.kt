package org.kushare.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Colores de los estilos Linear, Adwaita y Fluent: superficies neutras de
 * cada sistema de diseño y roles derivados del color de acento en OKLCH, con
 * el contraste WCAG suficiente. Los mismos valores y la misma derivación que
 * `src/bin/kushare-gui/{style,accent}.rs` del escritorio.
 */
object Palette {
    /** Violeta de kushare. */
    val KUSHARE = Color(0xFF9D06D8)

    /** Acento propio de cada estilo. */
    fun nativeAccent(design: Design): Color =
        when (design) {
            Design.EXPRESSIVE -> KUSHARE
            Design.LINEAR -> Color(0xFF5E6AD2)
            Design.ADWAITA -> Color(0xFF3584E4)
            Design.FLUENT -> Color(0xFF0F6CBD)
        }

    /** Superficie, contenedor bajo, contenedor, alto, más alto; texto, texto tenue, contorno, error. */
    private class Neutrals(
        val surfaces: List<Long>,
        val onSurface: Long,
        val onSurfaceVariant: Long,
        val outline: Long,
        val error: Long,
    )

    private val LINEAR_LIGHT = Neutrals(listOf(0xFFFDFDFD, 0xFFF5F5F6, 0xFFFFFFFF, 0xFFF0F0F2, 0xFFE6E7EA), 0xFF1B1C1F, 0xFF5F636B, 0xFF8A8F98, 0xFFC8323A)
    private val LINEAR_DARK = Neutrals(listOf(0xFF08090A, 0xFF0E0F10, 0xFF131416, 0xFF1B1C1F, 0xFF26272B), 0xFFF7F8F8, 0xFF9A9FA8, 0xFF62666D, 0xFFFF7A80)
    private val ADWAITA_LIGHT = Neutrals(listOf(0xFFFAFAFB, 0xFFEBEBED, 0xFFFFFFFF, 0xFFF2F2F4, 0xFFE1E1E4), 0xFF2E2E33, 0xFF5E5E64, 0xFF8E8E93, 0xFFC01C28)
    private val ADWAITA_DARK = Neutrals(listOf(0xFF222226, 0xFF2E2E32, 0xFF343438, 0xFF3D3D41, 0xFF48484C), 0xFFFFFFFF, 0xFFC4C4C8, 0xFF8E8E93, 0xFFFF938C)
    private val FLUENT_LIGHT = Neutrals(listOf(0xFFF3F3F3, 0xFFEBEBEB, 0xFFFFFFFF, 0xFFF7F7F7, 0xFFE6E6E6), 0xFF242424, 0xFF5C5C5C, 0xFF757575, 0xFFC50F1F)
    private val FLUENT_DARK = Neutrals(listOf(0xFF1F1F1F, 0xFF272727, 0xFF2B2B2B, 0xFF333333, 0xFF3D3D3D), 0xFFFFFFFF, 0xFFC8C8C8, 0xFF8A8A8A, 0xFFDC626D)
    private val OLED_SURFACES = listOf(0xFF000000, 0xFF0A0A0A, 0xFF111111, 0xFF181818, 0xFF222222)

    /**
     * Esquema de un estilo que no es Expressive. [accent] `null` = el nativo.
     * Las tarjetas de color tonal son de Material: aquí son neutras con un
     * tinte leve del acento y texto normal.
     */
    fun scheme(design: Design, appearance: Appearance, accent: Color?): ColorScheme {
        val dark = appearance != Appearance.LIGHT
        val n =
            when (design) {
                Design.LINEAR -> if (dark) LINEAR_DARK else LINEAR_LIGHT
                Design.ADWAITA -> if (dark) ADWAITA_DARK else ADWAITA_LIGHT
                else -> if (dark) FLUENT_DARK else FLUENT_LIGHT
            }
        val s = (if (appearance == Appearance.OLED) OLED_SURFACES else n.surfaces).map { Color(it) }
        val (surface, low, container, high, highest) = s
        val onSurface = Color(n.onSurface)
        val onVariant = Color(n.onSurfaceVariant)
        val r = roles(accent ?: nativeAccent(design), dark, listOf(surface, low, container, high))
        val tint = if (dark) 0.14f else 0.08f
        val primaryContainer = mix(container, r.primary, tint)
        val tertiaryContainer = mix(container, r.tertiary, tint * 0.75f)
        val stroke = mix(container, onSurface, 0.12f)
        val base = if (dark) darkColorScheme() else lightColorScheme()
        val error = Color(n.error)
        return base.copy(
            primary = r.primary,
            onPrimary = r.onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onSurface,
            inversePrimary = r.primary,
            // Secundario neutro: botones normales y elemento elegido, en gris.
            secondary = onVariant,
            onSecondary = surface,
            secondaryContainer = highest,
            onSecondaryContainer = onSurface,
            tertiary = r.tertiary,
            onTertiary = r.onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onSurface,
            background = surface,
            onBackground = onSurface,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = highest,
            onSurfaceVariant = onVariant,
            surfaceTint = r.primary,
            inverseSurface = onSurface,
            inverseOnSurface = surface,
            error = error,
            onError = if (dark) Color.Black else Color.White,
            errorContainer = mix(container, error, tint),
            onErrorContainer = onSurface,
            outline = Color(n.outline),
            outlineVariant = stroke,
            scrim = Color.Black,
            surfaceBright = mix(surface, onSurface, 0.10f),
            surfaceDim = if (appearance == Appearance.OLED) Color.Black else surface,
            surfaceContainerLowest = surface,
            surfaceContainerLow = low,
            surfaceContainer = container,
            surfaceContainerHigh = high,
            surfaceContainerHighest = highest,
        )
    }

    // --- Roles del acento ----------------------------------------------------

    class Roles(
        val primary: Color,
        val onPrimary: Color,
        val tertiary: Color,
        val onTertiary: Color,
    )

    /** El primario tendrá contraste ≥ 4,5 con todos los [backgrounds] (se usa como texto). */
    fun roles(accent: Color, dark: Boolean, backgrounds: List<Color>): Roles {
        val (_, c, h) = toOklch(accent)
        val (primary, onPrimary) = accentPair(c, h, dark, backgrounds)
        val (tertiary, onTertiary) = accentPair(c * 0.8f, (h + 60f).mod(360f), dark, backgrounds)
        return Roles(primary, onPrimary, tertiary, onTertiary)
    }

    /** En claro se oscurece hasta leerse (texto blanco encima); en oscuro se aclara (texto oscuro). */
    private fun accentPair(c: Float, h: Float, dark: Boolean, backgrounds: List<Color>): Pair<Color, Color> {
        fun readable(col: Color) = backgrounds.all { contrast(col, it) >= 4.5f }
        if (dark) {
            var l = 0.72f
            var col = fromOklch(l, c, h)
            while (!readable(col) && l < 0.97f) {
                l += 0.01f
                col = fromOklch(l, c, h)
            }
            val on = fromOklch(0.22f, c * 0.5f, h)
            return col to (if (contrast(col, on) >= 4.5f) on else Color.Black)
        }
        var l = 0.58f
        var col = fromOklch(l, c, h)
        while (!(readable(col) && contrast(col, Color.White) >= 4.5f) && l > 0.05f) {
            l -= 0.01f
            col = fromOklch(l, c, h)
        }
        return col to Color.White
    }

    fun mix(a: Color, b: Color, t: Float) =
        Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, a.alpha)

    // --- Contraste WCAG --------------------------------------------------------

    private fun linear(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    private fun gamma(v: Float) = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f

    fun luminance(c: Color) = 0.2126f * linear(c.red) + 0.7152f * linear(c.green) + 0.0722f * linear(c.blue)

    /** Relación de contraste WCAG 2 (1–21). */
    fun contrast(a: Color, b: Color): Float {
        val (la, lb) = luminance(a) to luminance(b)
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    // --- OKLab / OKLCH ---------------------------------------------------------

    fun toOklch(c: Color): Triple<Float, Float, Float> {
        val (r, g, b) = Triple(linear(c.red), linear(c.green), linear(c.blue))
        val l = cbrt(0.41222146f * r + 0.53633255f * g + 0.051445995f * b)
        val m = cbrt(0.2119035f * r + 0.6806995f * g + 0.10739696f * b)
        val s = cbrt(0.08830246f * r + 0.28171885f * g + 0.6299787f * b)
        val ll = 0.21045426f * l + 0.7936178f * m - 0.004072047f * s
        val aa = 1.9779985f * l - 2.4285922f * m + 0.4505937f * s
        val bb = 0.025904037f * l + 0.78277177f * m - 0.80867577f * s
        val h = Math.toDegrees(atan2(bb, aa).toDouble()).toFloat().mod(360f)
        return Triple(ll, sqrt(aa * aa + bb * bb), h)
    }

    private fun oklabToLinear(l: Float, a: Float, b: Float): Triple<Float, Float, Float> {
        val l_ = l + 0.39633778f * a + 0.21580376f * b
        val m_ = l - 0.105561346f * a - 0.06385417f * b
        val s_ = l - 0.08948418f * a - 1.2914855f * b
        val (l3, m3, s3) = Triple(l_ * l_ * l_, m_ * m_ * m_, s_ * s_ * s_)
        return Triple(
            4.0767417f * l3 - 3.3077116f * m3 + 0.23096994f * s3,
            -1.268438f * l3 + 2.6097574f * m3 - 0.34131938f * s3,
            -0.0041960863f * l3 - 0.7034186f * m3 + 1.7076147f * s3,
        )
    }

    /** OKLCH → sRGB, bajando el croma hasta que cabe en el gamut. */
    fun fromOklch(lIn: Float, c: Float, h: Float): Color {
        val l = lIn.coerceIn(0f, 1f)
        val rad = Math.toRadians(h.toDouble())
        val (sn, cs) = sin(rad).toFloat() to cos(rad).toFloat()
        fun fits(chroma: Float): Boolean {
            val (r, g, b) = oklabToLinear(l, chroma * cs, chroma * sn)
            return listOf(r, g, b).all { it in -1e-4f..1.0001f }
        }
        var chroma = c.coerceAtLeast(0f)
        if (!fits(chroma)) {
            var lo = 0f
            var hi = chroma
            repeat(20) {
                val mid = (lo + hi) / 2
                if (fits(mid)) lo = mid else hi = mid
            }
            chroma = lo
        }
        val (r, g, b) = oklabToLinear(l, chroma * cs, chroma * sn)
        return Color(gamma(r.coerceIn(0f, 1f)), gamma(g.coerceIn(0f, 1f)), gamma(b.coerceIn(0f, 1f)))
    }
}
