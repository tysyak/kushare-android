package org.kushare.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.kushare.app.R
import uniffi.kushare_mobile.MobilePeer

/** Por dónde va el enlace con un dispositivo. */
enum class Via { BLUETOOTH, HYBRID, WIFI }

/** Transporte de un dispositivo conectado (`null` si no se sabe o no está conectado). */
fun MobilePeer.via(): Via? {
    val t = transport ?: return null
    return when {
        t.startsWith("bluetooth") && wifiReady -> Via.HYBRID
        t.startsWith("bluetooth") -> Via.BLUETOOTH
        else -> Via.WIFI
    }
}

/** Texto para lectores de pantalla (los iconos solos no se leen). */
@Composable
fun Via.description(): String =
    stringResource(
        when (this) {
            Via.BLUETOOTH -> R.string.via_bluetooth
            Via.HYBRID -> R.string.via_hybrid
            Via.WIFI -> R.string.via_wifi
        },
    )

/** Iconos del transporte en lugar de las palabras: ᛒ, Wi‑Fi o los dos (híbrido). */
@Composable
fun TransportIcons(via: Via, modifier: Modifier = Modifier, size: Dp = 16.dp, tint: Color = LocalContentColor.current) {
    val label = via.description()
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (via != Via.WIFI) Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = tint, modifier = Modifier.size(size))
        if (via != Via.BLUETOOTH) Icon(Icons.Rounded.Wifi, contentDescription = null, tint = tint, modifier = Modifier.size(size))
    }
}

/**
 * Etiqueta de un dispositivo conectado: nombre + iconos del transporte.
 * Píldora en Expressive y Adwaita; etiqueta de esquinas pequeñas en Linear y Fluent.
 */
@Composable
fun PeerChip(peer: MobilePeer, container: Color, content: Color) {
    val design = LocalDesign.current
    val shape =
        when (design) {
            Design.EXPRESSIVE, Design.ADWAITA -> CircleShape
            Design.LINEAR -> RoundedCornerShape(6.dp)
            Design.FLUENT -> RoundedCornerShape(4.dp)
        }
    Surface(shape = shape, color = container, contentColor = content) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(peer.deviceName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            peer.via()?.let { TransportIcons(it, size = 15.dp) }
        }
    }
}

/** Los dispositivos conectados como etiquetas que bajan de línea si no caben. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeerChips(peers: List<MobilePeer>, container: Color, content: Color, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        peers.forEach { PeerChip(it, container, content) }
    }
}
