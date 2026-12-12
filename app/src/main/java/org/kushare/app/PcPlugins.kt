package org.kushare.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Tarjetas de los plugins del PC (p. ej. el del IQOS), tal como llegan por el
 * enlace en JSON (`kushare_plugin::PluginInfo`). Se dibujan con los mismos
 * tipos de widget que en el PC; los que no se conozcan se ignoran.
 */
data class PcPlugin(val id: String, val name: String, val cards: List<PcPluginCard>)

data class PcPluginCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val available: Boolean,
    val widgets: List<PcWidget>,
)

sealed interface PcWidget {
    data class Value(val label: String, val text: String) : PcWidget
    data class Gauge(val label: String, val percent: Int, val text: String) : PcWidget
    data class Status(val label: String, val ok: Boolean, val text: String) : PcWidget
    data class Button(val id: String, val label: String) : PcWidget
}

object PcPlugins {
    /** Lee el JSON del PC; si no es válido devuelve una lista vacía. */
    fun parse(json: String): List<PcPlugin> =
        runCatching {
            val list = JSONArray(json)
            (0 until list.length()).map { i ->
                val p = list.getJSONObject(i)
                PcPlugin(
                    id = p.optString("id"),
                    name = p.optString("name"),
                    cards = p.optJSONArray("cards").objects().map(::card),
                )
            }
        }.getOrDefault(emptyList())

    private fun card(c: JSONObject) =
        PcPluginCard(
            id = c.optString("id"),
            title = c.optString("title"),
            subtitle = c.optString("subtitle"),
            available = c.optBoolean("available", true),
            widgets = c.optJSONArray("widgets").objects().mapNotNull(::widget),
        )

    private fun widget(w: JSONObject): PcWidget? =
        when (w.optString("type")) {
            "value" -> PcWidget.Value(w.optString("label"), w.optString("text"))
            "gauge" -> PcWidget.Gauge(w.optString("label"), w.optInt("percent").coerceIn(0, 100), w.optString("text"))
            "status" -> PcWidget.Status(w.optString("label"), w.optBoolean("ok"), w.optString("text"))
            "button" -> PcWidget.Button(w.optString("id"), w.optString("label"))
            else -> null
        }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
