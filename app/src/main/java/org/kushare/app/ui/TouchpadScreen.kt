package org.kushare.app.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import org.kushare.app.KushareLink
import org.kushare.app.R
import org.kushare.app.SecondScreen

private const val PREFS = "touchpad"

/** Teclas especiales de la fila de atajos: (etiqueta, tecla, modificadores). */
private val SPECIAL_KEYS = listOf(
    Triple("Esc", "escape", emptyList()),
    Triple("Tab", "tab", emptyList()),
    Triple("↵", "enter", emptyList()),
    Triple("⌫", "backspace", emptyList()),
    Triple("Supr", "delete", emptyList()),
    Triple("←", "left", emptyList()),
    Triple("↑", "up", emptyList()),
    Triple("↓", "down", emptyList()),
    Triple("→", "right", emptyList()),
    Triple("Inicio", "home", emptyList()),
    Triple("Fin", "end", emptyList()),
    Triple("Super", "super", emptyList()),
    Triple("Ctrl+C", "c", listOf("ctrl")),
    Triple("Ctrl+V", "v", listOf("ctrl")),
    Triple("Ctrl+Z", "z", listOf("ctrl")),
    Triple("Alt+F4", "f4", listOf("alt")),
    Triple("🔊+", "volumeup", emptyList()),
    Triple("🔊−", "volumedown", emptyList()),
    Triple("⏯", "playpause", emptyList()),
)

/**
 * El teléfono como touchpad y teclado del PC: un dedo mueve, tocar = clic,
 * dos dedos = desplazar (tocar con dos = clic derecho, con tres = central),
 * tocar dos veces y mantener = arrastrar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TouchpadScreen(initialDevice: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val peers by KushareLink.peers.collectAsState()
    val pcs = peers.filter { it.deviceKind == "desktop" && it.connected }
    var selected by remember { mutableStateOf(initialDevice) }
    val target = pcs.firstOrNull { it.deviceId == selected } ?: pcs.firstOrNull()
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var speed by remember { mutableFloatStateOf(prefs.getFloat("speed", 1.6f)) }
    var typed by remember { mutableStateOf("") }

    fun key(k: String, mods: List<String> = emptyList()) {
        val id = target?.deviceId ?: return
        KushareLink.service?.sendKey(id, k, "", mods)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.touchpad_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
                actions = {
                    IconButton(enabled = target != null, onClick = { target?.let { SecondScreen.open(context, it.deviceId) } }) {
                        Icon(Icons.Rounded.Tv, contentDescription = stringResource(R.string.second_screen_title))
                    }
                    IconButton(enabled = target != null, onClick = { key("lock-screen") }) {
                        Icon(Icons.Rounded.Lock, contentDescription = stringResource(R.string.remote_lock_pc))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (target == null) {
                Text(stringResource(R.string.touchpad_no_pc), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(8.dp))
                return@Column
            }
            if (pcs.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pcs.forEach { p ->
                        FilterChip(selected = p.deviceId == target.deviceId, onClick = { selected = p.deviceId }, label = { Text(p.deviceName) })
                    }
                }
            }
            Touchpad(
                deviceId = target.deviceId,
                speed = speed,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                MouseButton(stringResource(R.string.touchpad_left), target.deviceId, 1u, Modifier.weight(1f))
                MouseButton(stringResource(R.string.touchpad_right), target.deviceId, 2u, Modifier.weight(1f))
            }
            OutlinedTextField(
                value = typed,
                onValueChange = { new ->
                    // Se manda solo la diferencia: lo borrado como «retroceso» y lo nuevo como texto.
                    val common = typed.commonPrefixWith(new).length
                    repeat(typed.length - common) { key("backspace") }
                    val added = new.substring(common)
                    if (added.isNotEmpty()) KushareLink.service?.sendKey(target.deviceId, "", added, emptyList())
                    typed = new
                },
                label = { Text(stringResource(R.string.touchpad_type_here)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    key("enter")
                    typed = ""
                }),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().height(96.dp).verticalScroll(rememberScrollState()),
            ) {
                SPECIAL_KEYS.forEach { (label, k, mods) ->
                    AssistChip(onClick = { key(k, mods) }, label = { Text(label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.touchpad_speed), style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = speed,
                    onValueChange = { speed = it },
                    onValueChangeFinished = { prefs.edit().putFloat("speed", speed).apply() },
                    valueRange = 0.5f..4f,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun MouseButton(label: String, deviceId: String, button: UInt, modifier: Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(56.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.large)
            .pointerInput(deviceId, button) {
                // Pulsar y soltar de verdad: se puede arrastrar con el botón apretado.
                awaitEachGesture {
                    awaitFirstDown().consume()
                    KushareLink.service?.sendPointer(deviceId, 0f, 0f, button, 0u, 0f, 0f)
                    do {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                    KushareLink.service?.sendPointer(deviceId, 0f, 0f, 0u, button, 0f, 0f)
                }
            },
    ) { Text(label, color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun Touchpad(deviceId: String, speed: Float, modifier: Modifier) {
    val density = LocalContext.current.resources.displayMetrics.density
    // Último toque (para «tocar dos veces y mantener = arrastrar»).
    val lastTap = remember { longArrayOf(0L) }
    val lastTapPos = remember { arrayOf(Offset.Zero) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.extraLarge)
            .pointerInput(deviceId, speed) {
                val slop = 10 * density
                val scrollStep = 28 * density
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val start = SystemClock.uptimeMillis()
                    val drag = start - lastTap[0] < 300 && (first.position - lastTapPos[0]).getDistance() < 60 * density
                    val link = KushareLink.service
                    if (drag) link?.sendPointer(deviceId, 0f, 0f, 1u, 0u, 0f, 0f)
                    var maxPointers = 1
                    var moved = 0f
                    var lastCentroid: Offset? = null
                    do {
                        val event = awaitPointerEvent()
                        val down = event.changes.filter { it.pressed }
                        maxPointers = max(maxPointers, down.size)
                        if (down.size >= 2) {
                            val c = Offset(down.map { it.position.x }.average().toFloat(), down.map { it.position.y }.average().toFloat())
                            lastCentroid?.let { prev ->
                                val d = prev - c
                                moved += d.getDistance()
                                if (abs(d.y) > 0.5f || abs(d.x) > 0.5f) {
                                    link?.sendPointer(deviceId, 0f, 0f, 0u, 0u, d.x / scrollStep, d.y / scrollStep)
                                }
                            }
                            lastCentroid = c
                        } else if (down.size == 1 && maxPointers == 1) {
                            val p = down[0]
                            val d = p.position - p.previousPosition
                            val dist = d.getDistance()
                            moved += dist
                            if (dist > 0f) {
                                // Aceleración: cuanto más rápido, más lejos.
                                val accel = speed * (1f + dist / (12f * density))
                                link?.sendPointer(deviceId, d.x * accel / density, d.y * accel / density, 0u, 0u, 0f, 0f)
                            }
                        }
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    val now = SystemClock.uptimeMillis()
                    when {
                        drag -> link?.sendPointer(deviceId, 0f, 0f, 0u, 1u, 0f, 0f)
                        moved < slop && now - start < 300 -> {
                            val button: UInt = when (maxPointers) {
                                1 -> 1u
                                2 -> 2u
                                else -> 4u
                            }
                            link?.sendPointer(deviceId, 0f, 0f, button, button, 0f, 0f)
                            if (maxPointers == 1) {
                                lastTap[0] = now
                                lastTapPos[0] = first.position
                            }
                        }
                    }
                }
            },
    ) {
        Text(
            stringResource(R.string.touchpad_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(24.dp),
        )
    }
}
