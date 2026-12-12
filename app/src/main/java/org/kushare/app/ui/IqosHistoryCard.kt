package org.kushare.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import org.kushare.app.IqosHistory
import org.kushare.app.IqosPlugin
import org.kushare.app.IqosSticks
import org.kushare.app.IqosSticks.Period
import org.kushare.app.R
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun Period.label() =
    when (this) {
        Period.HALF_HOUR -> R.string.iqos_period_half_hour
        Period.HOUR -> R.string.iqos_period_hour
        Period.DAY -> R.string.iqos_period_day
        Period.WEEK -> R.string.iqos_period_week
        Period.MONTH -> R.string.iqos_period_month
        Period.YEAR -> R.string.iqos_period_year
    }

private fun ZonedDateTime.text(pattern: String) = format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))

/** Etiqueta corta del eje. */
private fun axisLabel(b: IqosSticks.Bucket, p: Period) =
    when (p) {
        Period.HALF_HOUR, Period.HOUR -> b.start.text("HH:mm")
        Period.DAY, Period.WEEK -> b.start.text("d MMM")
        Period.MONTH -> b.start.text("MMM")
        Period.YEAR -> b.start.text("yyyy")
    }

/** Nombre completo de la barra elegida. */
@Composable
private fun fullLabel(b: IqosSticks.Bucket, p: Period) =
    when (p) {
        Period.HALF_HOUR, Period.HOUR -> "${b.start.text("EEE d MMM, HH:mm")}–${b.end.text("HH:mm")}"
        Period.DAY -> b.start.text("EEEE d MMM")
        Period.WEEK -> stringResource(R.string.iqos_week_of, b.start.text("d MMM"))
        Period.MONTH -> b.start.text("LLLL yyyy")
        Period.YEAR -> b.start.text("yyyy")
    }

/** Sticks por media hora, hora, día, semana, mes o año; al tocar una barra se ve su cifra. */
@Composable
fun IqosHistoryCard() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { IqosHistory.load(context.applicationContext) }
    val status by IqosPlugin.status.collectAsState()
    val events by IqosHistory.events.collectAsState()
    if (!status.enabled) return
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    val series = remember(events, period, status.readClock) {
        IqosSticks.series(events, period, System.currentTimeMillis(), ZoneId.systemDefault())
    }
    var selected by remember(period) { mutableIntStateOf(period.bars - 1) }
    val scheme = MaterialTheme.colorScheme
    ExpressiveCard(shape = KushareShapes.ListCard) {
        Text(stringResource(R.string.iqos_history_title), style = MaterialTheme.typography.titleLargeEmphasized)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Period.entries.forEach { p ->
                FilterChip(selected = p == period, onClick = { period = p }, label = { Text(stringResource(p.label())) })
            }
        }
        val bucket = series.buckets[selected]
        Text(
            pluralStringResource(R.plurals.iqos_sticks, bucket.count, bucket.count),
            style = MaterialTheme.typography.headlineMediumEmphasized,
        )
        Text(
            fullLabel(bucket, period).replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        StickBars(series, period, selected) { selected = it }
        val shown = series.buckets.sumOf { it.count } + series.unplaced
        val note =
            when {
                events.isEmpty() -> stringResource(R.string.iqos_history_empty)
                series.unplaced > 0 -> pluralStringResource(R.plurals.iqos_unplaced, series.unplaced, series.unplaced, shown)
                else -> pluralStringResource(R.plurals.iqos_total, shown, shown)
            }
        Text(note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun StickBars(series: IqosSticks.Series, period: Period, selected: Int, onSelect: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val buckets = series.buckets
    val description = buckets.filter { it.count > 0 }.joinToString { "${axisLabel(it, period)}: ${it.count}" }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(170.dp)
            .padding(top = 12.dp)
            .semantics { contentDescription = description }
            // Vale tocar toda la columna, no solo la barra.
            .pointerInput(buckets.size) {
                detectTapGestures { onSelect((it.x / size.width * buckets.size).toInt().coerceIn(0, buckets.size - 1)) }
            },
    ) {
        val top = buckets.maxOf { it.count }.coerceAtLeast(1)
        val head = 18.dp.toPx()
        val base = size.height - 22.dp.toPx()
        val slot = size.width / buckets.size
        val bar = (slot - 2.dp.toPx()).coerceAtMost(24.dp.toPx())
        val radius = CornerRadius(4.dp.toPx())
        drawLine(scheme.outline.copy(alpha = 0.5f), Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
        // Hasta 4 etiquetas en el eje, terminando en la última barra.
        val every = ((buckets.size + 3) / 4).coerceAtLeast(1)
        buckets.forEachIndexed { i, b ->
            val center = slot * (i + 0.5f)
            if (b.count > 0) {
                val h = (base - head) * b.count / top
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(center - bar / 2, base - h, center + bar / 2, base, topLeftCornerRadius = radius, topRightCornerRadius = radius),
                    )
                }
                drawPath(path, if (i == selected) scheme.primary else scheme.primary.copy(alpha = 0.5f))
            } else if (i == selected) {
                drawRect(scheme.primary, Offset(center - bar / 2, base - 2.dp.toPx()), Size(bar, 2.dp.toPx()))
            }
            // Cifra solo en la barra elegida y en la más alta.
            if (b.count > 0 && (i == selected || i == buckets.indexOfLast { it.count == top })) {
                val t = measurer.measure(b.count.toString(), style)
                val y = base - (base - head) * b.count / top - t.size.height
                drawText(t, topLeft = Offset((center - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), y))
            }
            if ((buckets.size - 1 - i) % every == 0) {
                val t = measurer.measure(axisLabel(b, period), style)
                drawText(t, topLeft = Offset((center - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), base + 6.dp.toPx()))
            }
        }
    }
}
