package org.kushare.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.kushare.app.KushareLink
import org.kushare.app.PcPlugin
import org.kushare.app.PcPluginCard
import org.kushare.app.PcWidget
import org.kushare.app.R

/** Sección «Del PC»: las tarjetas de los plugins del PC [deviceId]. */
@Composable
fun PcPluginCards(deviceId: String, plugins: List<PcPlugin>) {
    if (plugins.none { it.cards.isNotEmpty() }) return
    Text(
        stringResource(R.string.devices_plugins),
        style = MaterialTheme.typography.titleSmallEmphasized,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
    plugins.forEach { p -> p.cards.forEach { PcCard(deviceId, p.id, it) } }
}

@Composable
private fun PcCard(deviceId: String, plugin: String, card: PcPluginCard) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(16.dp).alpha(if (card.available) 1f else 0.7f),
        ) {
            Text(card.title, style = MaterialTheme.typography.titleMediumEmphasized)
            if (card.subtitle.isNotEmpty()) {
                Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val buttons = card.widgets.filterIsInstance<PcWidget.Button>()
            card.widgets.forEach { w ->
                when (w) {
                    is PcWidget.Value -> LabelRow(w.label) { Text(w.text, style = MaterialTheme.typography.bodyMedium) }
                    is PcWidget.Gauge -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LabelRow(w.label) {
                            Text(
                                if (w.text.isEmpty()) "${w.percent} %" else "${w.percent} % · ${w.text}",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        LinearProgressIndicator(progress = { w.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is PcWidget.Status -> LabelRow(w.label) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (w.ok) Icons.Rounded.Check else Icons.Rounded.Close,
                                contentDescription = null,
                                tint = if (w.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            if (w.text.isNotEmpty()) Text(" ${w.text}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    is PcWidget.Button -> {}
                }
            }
            if (buttons.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    buttons.forEach { b ->
                        FilledTonalButton(shapes = kButtonShapes(), onClick = {
                            KushareLink.service?.sendPluginAction(deviceId, plugin, card.id, b.id)
                        }) { Text(b.label) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LabelRow(label: String, value: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        value()
    }
}
