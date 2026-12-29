package org.kushare.app.ui

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
                    FilledTonalButton(shapes = kButtonShapes(), onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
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

/** El estado: anillos de batería, usos y voltaje, y (en Plugins) botones, detalles y ajustes. */
@Composable
fun IqosSummary(s: IqosPlugin.Status, inHome: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // En Inicio el nombre ya va en la cabecera.
        if (!inHome) Text(s.device ?: "IQOS", style = MaterialTheme.typography.headlineSmallEmphasized)
        StatePill(s)
        s.charger?.let { c ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val lively = s.refreshing || s.finding
                BatteryRing(stringResource(R.string.plugin_iqos_charger), c, MaterialTheme.colorScheme.primary, 136.dp, s.connected, lively, "")
                BatteryRing(
                    stringResource(R.string.plugin_iqos_holder),
                    s.holder.takeUnless { s.holderCharging },
                    MaterialTheme.colorScheme.tertiary,
                    112.dp,
                    s.connected,
                    lively,
                    stringResource(if (s.holderCharging) R.string.plugin_iqos_holder_charging else R.string.plugin_iqos_holder_out),
                )
            }
        }
        if (s.uses != null || s.chargerMv != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                s.uses?.let {
                    StatTile(
                        stringResource(R.string.plugin_iqos_uses),
                        it.toString(),
                        KushareShapes.ActionLeading,
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        Modifier.weight(1f),
                    )
                }
                s.chargerMv?.let {
                    StatTile(
                        stringResource(R.string.plugin_iqos_voltage),
                        "%.2f V".format(it / 1000f),
                        KushareShapes.ActionTrailing,
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                        Modifier.weight(1f),
                    )
                }
            }
        }
        if (s.connected && s.holderOut) {
            Text(
                stringResource(R.string.plugin_iqos_holder_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (inHome) return@Column
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(shapes = kButtonShapes(), 
                onClick = { IqosPlugin.onAction("refresh") },
                enabled = s.connected && !s.refreshing,
                modifier = Modifier.weight(1f),
            ) {
                if (s.refreshing) KushareLoading(Modifier.size(20.dp))
                else Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.plugin_iqos_refresh), maxLines = 1)
            }
            FilledTonalButton(shapes = kButtonShapes(), 
                onClick = { IqosPlugin.find(!s.finding) },
                enabled = s.connected,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Vibration, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (s.finding) R.string.plugin_iqos_find_stop else R.string.plugin_iqos_find), maxLines = 1)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.model.isNotEmpty()) Line(stringResource(R.string.plugin_iqos_model), s.model)
            s.firmware?.let { Line(stringResource(R.string.plugin_iqos_firmware), it) }
            s.days?.let { Line(stringResource(R.string.plugin_iqos_days), it.toString()) }
        }
        Column { IqosSettings(s) }
    }
}

/** Píldora con un punto de color: conectado y de cuándo son los datos. */
@Composable
private fun StatePill(s: IqosPlugin.Status) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val text =
        when {
            s.connected -> "${stringResource(R.string.plugin_iqos_connected)} · ${IqosPlugin.freshness(context, s)}"
            s.readAt != null -> stringResource(
                R.string.plugin_iqos_away_since,
                ((SystemClock.elapsedRealtime() - s.readAt) / 60_000).toInt(),
            )
            else -> stringResource(R.string.plugin_iqos_away)
        }
    val dot =
        when {
            s.refreshFailed -> scheme.error
            s.connected -> scheme.primary
            else -> scheme.outline
        }
    Surface(shape = CircleShape, color = scheme.surfaceContainerHighest) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).animateContentSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
            Text(text.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Anillo ondulado con el porcentaje dentro, o [noValue] si [percent] es null
 * (holder fuera o cargando). La onda solo se mueve con [lively]: quieta no pide fotogramas.
 */
@Composable
private fun BatteryRing(label: String, percent: Int?, color: Color, size: Dp, connected: Boolean, lively: Boolean, noValue: String) {
    val scheme = MaterialTheme.colorScheme
    val level by animateFloatAsState(
        targetValue = (percent ?: 0) / 100f,
        animationSpec = MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "battery",
    )
    val ring =
        when {
            !connected -> scheme.outline
            percent != null && percent <= 20 -> scheme.error
            else -> color
        }
    val stroke = with(LocalDensity.current) { Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round) }
    val expressive = LocalDesign.current == Design.EXPRESSIVE
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size)) {
            CircularWavyProgressIndicator(
                progress = { level.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxSize(),
                color = ring,
                trackColor = scheme.surfaceContainerHighest,
                stroke = stroke,
                trackStroke = stroke,
                // Ondas solo en Expressive: en los demás estilos, anillo liso.
                amplitude = { if (it > 0f && expressive) 1f else 0f },
                wavelength = 28.dp,
                waveSpeed = if (lively) 28.dp else 0.dp,
            )
            if (percent != null) {
                Text("$percent %", style = MaterialTheme.typography.headlineMediumEmphasized, maxLines = 1)
            } else {
                Text(
                    noValue,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 22.dp),
                )
            }
        }
        Text(label, style = MaterialTheme.typography.titleSmallEmphasized, color = scheme.onSurfaceVariant)
    }
}

/** Dato grande en una baldosa de color. */
@Composable
private fun StatTile(label: String, value: String, shape: Shape, container: Color, content: Color, modifier: Modifier) {
    Surface(modifier = modifier, shape = shape, color = container, contentColor = content) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMediumEmphasized, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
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
            enabled = s.connected && !s.holderOut && setting.writable,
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
