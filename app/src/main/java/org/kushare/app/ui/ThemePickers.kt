package org.kushare.app.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.kushare.app.R

/**
 * Fila de opciones unidas, sobria (Linear, Adwaita, Fluent): radio pequeño
 * del estilo, la elegida con el acento. En Expressive se usan los botones
 * conectados de M3 Expressive.
 */
@Composable
fun <T> FlatChoiceRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    content: @Composable (T, Boolean) -> Unit,
) {
    val r = MaterialTheme.shapes.small
    Row(modifier = Modifier.fillMaxWidth().clip(r), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { option ->
            val on = option == selected
            Surface(
                onClick = { onSelect(option) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)) {
                    content(option, on)
                }
            }
        }
    }
}

/** Tarjetas de estilo, cada una con una muestra de su aspecto (apariencia y acento actuales). */
@Composable
fun DesignPicker(config: ThemeConfig, onSelect: (Design) -> Unit) {
    val context = LocalContext.current
    val appearance = currentAppearance(config)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Design.entries.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { design ->
                    val selected = design == config.design
                    val sample = schemeFor(context, design, appearance, config.accent)
                    val cardR = if (design == Design.EXPRESSIVE) 14.dp else if (design == Design.ADWAITA) 9.dp else 5.dp
                    val buttonR = when (design) {
                        Design.EXPRESSIVE -> 50.dp
                        Design.ADWAITA -> 6.dp
                        Design.LINEAR -> 4.dp
                        Design.FLUENT -> 2.dp
                    }
                    Surface(
                        onClick = { onSelect(design) },
                        modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                        shape = MaterialTheme.shapes.medium,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            // Muestra: ventana con una tarjeta y un botón del estilo.
                            Column(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(cardR))
                                        .background(sample.surface)
                                        .border(1.dp, Palette.mix(sample.surface, sample.onSurface, 0.15f), RoundedCornerShape(cardR))
                                        .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier.fillMaxWidth().height(16.dp)
                                        .clip(RoundedCornerShape(cardR))
                                        .background(sample.surfaceContainer),
                                )
                                Row {
                                    Spacer(Modifier.weight(1f))
                                    Box(Modifier.width(30.dp).height(10.dp).clip(RoundedCornerShape(buttonR)).background(sample.primary))
                                }
                            }
                            Text(stringResource(design.labelRes), style = MaterialTheme.typography.titleSmallEmphasized)
                            Text(
                                stringResource(design.detailRes),
                                style = MaterialTheme.typography.bodySmall,
                                minLines = 2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Del estilo / violeta de kushare / Material You. */
@Composable
fun AccentPicker(config: ThemeConfig, onSelect: (Accent) -> Unit) {
    val context = LocalContext.current
    val appearance = currentAppearance(config)
    val youOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlatChoiceRow(Accent.entries, config.accent, onSelect) { accent, _ ->
            // Punto con el color que tendrá ese acento.
            val dot = schemeFor(context, config.design, appearance, accent).primary
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(dot).border(1.5.dp, androidx.compose.material3.LocalContentColor.current, CircleShape))
                Text(
                    stringResource(accent.labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (config.accent == Accent.SYSTEM && !youOk) {
            Text(
                stringResource(R.string.accent_system_unsupported),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Bienvenida de la primera vez, encima de la app: elegir el tema (se aplica
 * al momento detrás, con un velo ligero) y luego recordar dónde se cambia.
 */
@Composable
fun WelcomeOverlay(reminder: Boolean, config: ThemeConfig, onDone: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = if (reminder) 0.45f else 0.3f))
                // Se come los toques: la app de detrás solo se ve.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = if (reminder) Alignment.Center else Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier.systemBarsPadding().padding(12.dp).fillMaxWidth(),
            shape = KushareShapes.Dialog,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            if (!reminder) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ShapeIcon(
                            Icons.Rounded.Palette,
                            MaterialShapes.Flower,
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                            size = 48.dp,
                        )
                        Column {
                            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.titleLargeEmphasized)
                            Text(
                                stringResource(R.string.welcome_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(stringResource(R.string.settings_design), style = MaterialTheme.typography.titleSmallEmphasized)
                    DesignPicker(config) { d -> ThemeSettings.update(context) { it.copy(design = d) } }
                    Text(stringResource(R.string.welcome_mode), style = MaterialTheme.typography.titleSmallEmphasized)
                    ThemeModeSelector(config.mode) { m -> ThemeSettings.update(context) { it.copy(mode = m) } }
                    Text(stringResource(R.string.settings_accent), style = MaterialTheme.typography.titleSmallEmphasized)
                    AccentPicker(config) { a -> ThemeSettings.update(context) { it.copy(accent = a) } }
                    Row {
                        Spacer(Modifier.weight(1f))
                        Button(onClick = onDone, shapes = kButtonShapes()) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.welcome_done))
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ShapeIcon(
                        Icons.Rounded.Settings,
                        MaterialShapes.Cookie9Sided,
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.onPrimary,
                        size = 64.dp,
                    )
                    Text(
                        stringResource(R.string.welcome_reminder_title),
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        textAlign = TextAlign.Center,
                    )
                    // «☰ Menú → ⚙ Ajustes → Tema», con los mismos iconos que la app.
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Menu, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Text(stringResource(R.string.welcome_menu), style = MaterialTheme.typography.labelLarge)
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                            Icon(Icons.Rounded.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.labelLarge)
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Text(
                        stringResource(R.string.welcome_reminder_detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onDismiss, shapes = kButtonShapes(), modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.welcome_got_it))
                    }
                }
            }
        }
    }
}
