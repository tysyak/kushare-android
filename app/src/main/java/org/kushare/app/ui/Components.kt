package org.kushare.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon

/**
 * Formas asimétricas por rol: las tarjetas de acción "apuntan" en
 * diagonal (esquinas grandes en una diagonal, pequeñas en la otra), el
 * héroe de estado es casi una píldora, y las tarjetas de lista son más
 * sobrias. Así cada tipo de contenedor se reconoce por su silueta.
 */
object KushareShapes {
    private fun flat(design: Design, big: Boolean): Shape =
        RoundedCornerShape(
            when (design) {
                Design.ADWAITA -> if (big) 15.dp else 12.dp
                Design.LINEAR -> if (big) 12.dp else 8.dp
                else -> 8.dp
            },
        )

    /** Botón de acción del lado izquierdo de una pareja. */
    val ActionLeading: Shape
        @Composable get() = LocalDesign.current.let {
            if (it == Design.EXPRESSIVE) RoundedCornerShape(topStart = 44.dp, topEnd = 16.dp, bottomEnd = 44.dp, bottomStart = 16.dp) else flat(it, false)
        }
    /** Botón de acción del lado derecho de una pareja. */
    val ActionTrailing: Shape
        @Composable get() = LocalDesign.current.let {
            if (it == Design.EXPRESSIVE) RoundedCornerShape(topStart = 16.dp, topEnd = 44.dp, bottomEnd = 16.dp, bottomStart = 44.dp) else flat(it, false)
        }
    /** Tarjeta principal de la pantalla de inicio. */
    val Hero: Shape
        @Composable get() = LocalDesign.current.let {
            if (it == Design.EXPRESSIVE) RoundedCornerShape(topStart = 56.dp, topEnd = 56.dp, bottomEnd = 56.dp, bottomStart = 20.dp) else flat(it, true)
        }
    /** Tarjeta ancha. */
    val Wide: Shape
        @Composable get() = LocalDesign.current.let {
            if (it == Design.EXPRESSIVE) RoundedCornerShape(topStart = 20.dp, topEnd = 44.dp, bottomEnd = 44.dp, bottomStart = 44.dp) else flat(it, false)
        }
    /** Tarjeta de lista. */
    val ListCard: Shape
        @Composable get() = LocalDesign.current.let { if (it == Design.EXPRESSIVE) RoundedCornerShape(28.dp) else flat(it, false) }
    /** Diálogos. */
    val Dialog: Shape
        @Composable get() = LocalDesign.current.let {
            if (it == Design.EXPRESSIVE) RoundedCornerShape(topStart = 44.dp, topEnd = 44.dp, bottomEnd = 44.dp, bottomStart = 16.dp) else flat(it, true)
        }
}

/** Radio de los botones de cada estilo (Expressive: píldora que cambia de forma). */
private fun buttonRadius(design: Design) =
    when (design) {
        Design.LINEAR -> 6.dp
        Design.ADWAITA -> 9.dp
        else -> 4.dp
    }

/**
 * Formas de los botones: en Expressive, las de M3 Expressive (se estrechan
 * al pulsar); en los demás estilos, un radio fijo y pequeño. Compose no saca
 * la forma de los botones del tema, así que cada botón la pide.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun kButtonShapes(): androidx.compose.material3.ButtonShapes {
    val design = LocalDesign.current
    if (design == Design.EXPRESSIVE) return androidx.compose.material3.ButtonDefaults.shapes()
    val shape = RoundedCornerShape(buttonRadius(design))
    return androidx.compose.material3.ButtonShapes(shape, shape)
}

/**
 * Barra superior de las pantallas: la grande y flexible de M3 Expressive, o
 * una normal en los demás estilos (centrada en Adwaita, como GNOME).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KushareTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior? = null,
) {
    val design = LocalDesign.current
    if (design == Design.EXPRESSIVE) {
        androidx.compose.material3.LargeFlexibleTopAppBar(
            title = title,
            modifier = modifier,
            subtitle = subtitle ?: {},
            navigationIcon = navigationIcon,
            actions = actions,
            scrollBehavior = scrollBehavior,
        )
        return
    }
    val centered = design == Design.ADWAITA
    val titles: @Composable () -> Unit = {
        Column(horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            title()
            if (subtitle != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
                    androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.bodySmall,
                ) { subtitle() }
            }
        }
    }
    val colors =
        androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        )
    if (centered) {
        androidx.compose.material3.CenterAlignedTopAppBar(
            title = titles, modifier = modifier, navigationIcon = navigationIcon, actions = actions,
            scrollBehavior = scrollBehavior, colors = colors,
        )
    } else {
        androidx.compose.material3.TopAppBar(
            title = titles, modifier = modifier, navigationIcon = navigationIcon, actions = actions,
            scrollBehavior = scrollBehavior, colors = colors,
        )
    }
}

/** Progreso sin porcentaje: el indicador de carga de M3 Expressive o un círculo normal. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KushareLoading(modifier: Modifier = Modifier) {
    if (LocalDesign.current == Design.EXPRESSIVE) {
        androidx.compose.material3.LoadingIndicator(modifier = modifier)
    } else {
        androidx.compose.material3.CircularProgressIndicator(modifier = modifier, strokeWidth = 2.dp)
    }
}

/**
 * Microinteracción de pulsación: el contenedor se encoge un poco con el
 * muelle rápido del esquema de movimiento expresivo y rebota al soltar.
 */
@Composable
fun Modifier.pressScale(interactionSource: MutableInteractionSource, pressed: Float = 0.94f): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressed else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Icono dentro de una forma de [androidx.compose.material3.MaterialShapes]
 * (galleta, trébol, flor…). Con `active`, la forma gira despacio y "late":
 * se usa para señalar actividad (conectado, buscando, transfiriendo).
 */
@Composable
fun ShapeIcon(
    icon: ImageVector,
    polygon: RoundedPolygon,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    active: Boolean = false,
) {
    val design = LocalDesign.current
    if (design != Design.EXPRESSIVE) {
        // Las formas orgánicas (y que giren) son de Material Expressive: aquí
        // una baldosa sobria, círculo en Adwaita y cuadro redondeado en el resto.
        val side = size * 0.8f
        val tile =
            when (design) {
                Design.ADWAITA -> androidx.compose.foundation.shape.CircleShape
                Design.LINEAR -> RoundedCornerShape(side * 0.24f)
                else -> RoundedCornerShape(side * 0.16f)
            }
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.size(side).clip(tile).background(container), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(side * 0.5f))
            }
        }
        return
    }
    val shape = polygon.toShape()
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        // La animación infinita solo existe mientras está activa: si se crea
        // siempre, pide fotogramas sin parar aunque no se use (medido: ~64 %
        // de un núcleo con cuatro iconos quietos en Inicio).
        val motion = if (active) Modifier.spinning() else Modifier
        Box(
            modifier =
                Modifier
                    .size(size)
                    .then(motion)
                    .clip(shape)
                    .background(container),
        )
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(size * 0.45f))
    }
}

/** Giro lento y latido de [ShapeIcon] activo. */
@Composable
private fun Modifier.spinning(): Modifier {
    val transition = rememberInfiniteTransition(label = "shapeIcon")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(12_000, easing = LinearEasing)),
        label = "rotation",
    )
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1_400), RepeatMode.Reverse),
        label = "pulse",
    )
    return graphicsLayer {
        rotationZ = rotation
        scaleX = pulse
        scaleY = pulse
    }
}

/** Tarjeta pulsable con forma propia y realce al pulsar. */
@Composable
fun ExpressiveCard(
    modifier: Modifier = Modifier,
    shape: Shape = KushareShapes.ListCard,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val expressive = LocalDesign.current == Design.EXPRESSIVE
    val body: @Composable () -> Unit = { Column(modifier = Modifier.padding(20.dp), content = content) }
    // Fuera de Expressive: borde de 1 px (la tarjeta un poco hacia su texto) y sin rebote.
    val border =
        if (expressive) null
        else androidx.compose.foundation.BorderStroke(1.dp, Palette.mix(containerColor, contentColor, 0.10f))
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = if (expressive) modifier.pressScale(interaction) else modifier,
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = border,
            interactionSource = interaction,
            content = body,
        )
    } else {
        Surface(modifier = modifier, shape = shape, color = containerColor, contentColor = contentColor, border = border, content = body)
    }
}

/** Título de sección: corto, enfático y en color de acento. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMediumEmphasized,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 20.dp, bottom = 8.dp, start = 4.dp),
    )
}

/** Fila con texto principal, explicación opcional y un interruptor con icono. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLargeEmphasized)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            thumbContent =
                if (LocalDesign.current == Design.EXPRESSIVE) {
                    {
                        Icon(
                            if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                            contentDescription = null,
                            modifier = Modifier.size(SwitchDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
        )
    }
}
