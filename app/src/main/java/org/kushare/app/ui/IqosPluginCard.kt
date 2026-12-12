package org.kushare.app.ui

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.kushare.app.IqosPlugin
import org.kushare.app.IqosProtocol
import org.kushare.app.R

/** Pantalla Plugins → IQOS: activarlo, vincularlo y ver su resumen. */
@Composable
fun IqosPluginCard() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(IqosPlugin.isEnabled(context)) }
    val s by IqosPlugin.status.collectAsState()
    ExpressiveCard(shape = KushareShapes.ListCard) {
        SwitchRow(
            title = stringResource(R.string.plugin_iqos_title),
            subtitle = stringResource(R.string.plugin_iqos_detail),
            checked = enabled,
            onCheckedChange = {
                enabled = it
                IqosPlugin.setEnabled(context, it)
            },
        )
        if (!enabled) return@ExpressiveCard
        Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                s.error.isNotEmpty() ->
                    Text(s.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                s.device == null -> {
                    Text(
                        stringResource(R.string.plugin_iqos_pair_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
                        Text(stringResource(R.string.plugin_iqos_open_bt))
                    }
                }
                else -> IqosSummary(s)
            }
        }
    }
}

/** Tarjeta de Inicio: solo con el IQOS conectado; al tocarla abre Plugins. */
@Composable
fun IqosHomeCard(onOpen: () -> Unit) {
    val s by IqosPlugin.status.collectAsState()
    if (!s.enabled || !s.connected || s.charger == null) return
    ExpressiveCard(shape = KushareShapes.Wide, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(
                icon = Icons.Rounded.BatteryChargingFull,
                polygon = MaterialShapes.Pill,
                container = MaterialTheme.colorScheme.tertiary,
                content = MaterialTheme.colorScheme.onTertiary,
                size = 52.dp,
            )
            Spacer(Modifier.width(16.dp))
            Text(s.device ?: "IQOS", style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
        }
        Spacer(Modifier.padding(top = 8.dp))
        IqosSummary(s, inHome = true)
    }
}

/** El desglose: cargador, holder, usos, días, firmware y modelo. */
@Composable
fun IqosSummary(s: IqosPlugin.Status, inHome: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val state =
            when {
                s.connected -> stringResource(R.string.plugin_iqos_connected)
                s.readAt != null -> stringResource(
                    R.string.plugin_iqos_away_since,
                    ((SystemClock.elapsedRealtime() - s.readAt) / 60_000).toInt(),
                )
                else -> stringResource(R.string.plugin_iqos_away)
            }
        // En Inicio el nombre ya va en la cabecera.
        Text(
            if (inHome) state else "${s.device ?: "IQOS"} · $state",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        s.charger?.let { c ->
            Gauge(stringResource(R.string.plugin_iqos_charger), c, s.chargerMv?.let { "%.2f V".format(java.util.Locale("es"), it / 1000f) })
            if (s.holder != null) Gauge(stringResource(R.string.plugin_iqos_holder), s.holder, null)
            else Line(stringResource(R.string.plugin_iqos_holder), stringResource(R.string.plugin_iqos_holder_out))
        }
        s.uses?.let { Line(stringResource(R.string.plugin_iqos_uses), it.toString()) }
        s.days?.let { Line(stringResource(R.string.plugin_iqos_days), it.toString()) }
        s.firmware?.let { Line(stringResource(R.string.plugin_iqos_firmware), it) }
        if (s.model.isNotEmpty()) Line(stringResource(R.string.plugin_iqos_model), s.model)
        if (!inHome) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { IqosPlugin.onAction("refresh") }, enabled = s.connected) {
                    Text(stringResource(R.string.plugin_iqos_refresh))
                }
                FilledTonalButton(onClick = { IqosPlugin.find(!s.finding) }, enabled = s.connected) {
                    Text(stringResource(if (s.finding) R.string.plugin_iqos_find_stop else R.string.plugin_iqos_find))
                }
            }
            IqosSettings(s)
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Gauge(label: String, percent: Int, extra: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Line(label, if (extra == null) "$percent %" else "$percent % · $extra")
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

/** Ajustes del IQOS: solo los que ha contestado (cada modelo tiene los suyos). */
@Composable
private fun IqosSettings(s: IqosPlugin.Status) {
    val st = s.settings
    val toggles =
        listOf(
            Triple(R.string.plugin_iqos_brightness_high, st.brightnessHigh, IqosProtocol.Setting.BRIGHTNESS_HIGH),
            Triple(R.string.plugin_iqos_flexpuff, st.flexPuff, IqosProtocol.Setting.FLEXPUFF),
            Triple(R.string.plugin_iqos_eco, st.eco, IqosProtocol.Setting.ECO),
            Triple(R.string.plugin_iqos_autostart, st.autostart, IqosProtocol.Setting.AUTOSTART),
            Triple(R.string.plugin_iqos_pause, st.pause, IqosProtocol.Setting.PAUSE),
        ).filter { it.second != null }
    if (toggles.isEmpty() && st.vibration == null) return
    Text(
        stringResource(R.string.plugin_iqos_settings),
        style = MaterialTheme.typography.titleSmallEmphasized,
        modifier = Modifier.padding(top = 8.dp),
    )
    toggles.forEach { (label, on, setting) ->
        SwitchRow(
            title = stringResource(label),
            subtitle = if (setting.writable) null else stringResource(R.string.plugin_iqos_read_only),
            checked = on == true,
            enabled = s.connected && setting.writable,
            onCheckedChange = { IqosPlugin.change(setting, it) },
        )
    }
    st.vibration?.let { reg ->
        Text(
            stringResource(R.string.plugin_iqos_vibrate),
            style = MaterialTheme.typography.titleSmallEmphasized,
            modifier = Modifier.padding(top = 8.dp),
        )
        listOf(
            R.string.plugin_iqos_vib_heating to IqosProtocol.VIB_HEATING_START,
            R.string.plugin_iqos_vib_ready to IqosProtocol.VIB_STARTING_TO_USE,
            R.string.plugin_iqos_vib_end to IqosProtocol.VIB_PUFF_END,
            R.string.plugin_iqos_vib_stopped to IqosProtocol.VIB_MANUALLY_TERMINATED,
        ).forEach { (label, flag) ->
            SwitchRow(
                title = stringResource(label),
                checked = reg and flag != 0,
                enabled = s.connected,
                onCheckedChange = { IqosPlugin.changeVibration(flag, it) },
            )
        }
    }
}
