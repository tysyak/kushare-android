package org.kushare.app.ui

import androidx.annotation.StringRes
import org.kushare.app.R
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Cómo se elige entre claro y oscuro. */
enum class ThemeMode(@StringRes val labelRes: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
    OLED(R.string.theme_oled),
}

/**
 * Estilo de diseño de la interfaz. Expressive es Material 3 Expressive (el
 * de siempre); los demás quitan sus rasgos propios (formas orgánicas,
 * botones que cambian de forma, titulares enormes, indicadores ondulados).
 * Los mismos que en la app de escritorio.
 */
enum class Design(@StringRes val labelRes: Int, @StringRes val detailRes: Int) {
    EXPRESSIVE(R.string.design_expressive, R.string.design_expressive_detail),
    LINEAR(R.string.design_linear, R.string.design_linear_detail),
    ADWAITA(R.string.design_adwaita, R.string.design_adwaita_detail),
    FLUENT(R.string.design_fluent, R.string.design_fluent_detail),
}

/** De dónde sale el color de acento. */
enum class Accent(@StringRes val labelRes: Int) {
    /** El propio del estilo. */
    NATIVE(R.string.accent_native),
    /** Siempre el violeta de kushare. */
    KUSHARE(R.string.accent_kushare),
    /** Material You: el color del fondo de pantalla (Android 12+). */
    SYSTEM(R.string.accent_system),
}

/** Ajustes de tema elegidos por el usuario. */
data class ThemeConfig(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val design: Design = Design.EXPRESSIVE,
    /**
     * Acento. Por defecto el del estilo (en Expressive, el violeta de
     * kushare, el mismo que la app de escritorio).
     */
    val accent: Accent = Accent.NATIVE,
    /** Con [ThemeMode.SYSTEM] en oscuro, usar negro puro (pantallas OLED). */
    val oledWhenSystemDark: Boolean = true,
    /**
     * Ya se eligió el tema en la bienvenida: no vuelve a salir nunca
     * (tampoco tras actualizar). Quien ya tenía la app la ve una vez.
     */
    val welcomeDone: Boolean = false,
)

/** Preferencias de apariencia, persistidas en SharedPreferences. */
object ThemeSettings {
    private const val PREFS = "kushare_ui"
    private val state = MutableStateFlow(ThemeConfig())
    /** Ajustes de tema actuales; la interfaz se recompone al cambiar. */
    val config: StateFlow<ThemeConfig> = state

    /** Lee los ajustes de tema guardados. */
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Antes había un interruptor de color dinámico: encendido = acento del sistema.
        val legacyDynamic = p.getBoolean("dynamic_color_v2", false)
        state.value =
            ThemeConfig(
                mode = runCatching { ThemeMode.valueOf(p.getString("mode", null) ?: "") }.getOrDefault(ThemeMode.SYSTEM),
                design = runCatching { Design.valueOf(p.getString("design", null) ?: "") }.getOrDefault(Design.EXPRESSIVE),
                accent =
                    runCatching { Accent.valueOf(p.getString("accent", null) ?: "") }
                        .getOrDefault(if (legacyDynamic) Accent.SYSTEM else Accent.NATIVE),
                oledWhenSystemDark = p.getBoolean("oled_system_dark", true),
                welcomeDone = p.getBoolean("welcome_done", false),
            )
    }

    /** Cambia los ajustes de tema con [transform] y los guarda. */
    fun update(context: Context, transform: (ThemeConfig) -> ThemeConfig) {
        val next = transform(state.value)
        state.value = next
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("mode", next.mode.name)
            .putString("design", next.design.name)
            .putString("accent", next.accent.name)
            .putBoolean("oled_system_dark", next.oledWhenSystemDark)
            .putBoolean("welcome_done", next.welcomeDone)
            .apply()
    }
}
