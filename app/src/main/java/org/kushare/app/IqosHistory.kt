package org.kushare.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Historial de sticks del IQOS, guardado solo en este teléfono.
 *
 * El IQOS no da la hora de cada uso, solo el total: cada subida se guarda con
 * el intervalo en que ocurrió (entre la lectura anterior y la que la vio). El
 * total se lee al volver el holder al cargador, así que normalmente son pocos
 * minutos; si el teléfono estuvo lejos, el intervalo es largo y no se inventa
 * una hora (ver [IqosSticks.series]).
 */
object IqosHistory {
    private const val TAG = "IqosHistory"
    private const val FILE = "iqos-sticks.csv"
    private const val PREFS = "iqos_history"

    /** Subidas del contador, de la más antigua a la más reciente. */
    val events = MutableStateFlow<List<IqosSticks.Event>>(emptyList())

    private var loaded = false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val f = File(context.filesDir, FILE)
        if (f.exists()) {
            events.value =
                runCatching { f.readLines().mapNotNull(IqosSticks.Event::parse) }
                    .onFailure { Log.w(TAG, "no se pudo leer el historial", it) }
                    .getOrDefault(emptyList())
        }
    }

    /** Se leyó el contador: [total] usos en [at] (ms de reloj). */
    fun onTotal(context: Context, address: String?, total: Int, at: Long) {
        load(context)
        val p = prefs(context)
        val last = p.getInt("total", -1)
        val seen = p.getLong("seen", at)
        val known = p.getString("address", null)
        val sameDevice = known == null || address == null || known == address
        // Primera lectura, otro IQOS o contador a cero: solo punto de partida.
        if (last in 0 until total && sameDevice) {
            val e = IqosSticks.Event(minOf(seen, at), at, total - last)
            val saved = runCatching { File(context.filesDir, FILE).appendText("${e.format()}\n") }
            if (saved.isFailure) {
                // Sin guardar no se avanza el total: se reintenta en la próxima lectura.
                Log.w(TAG, "no se pudo guardar el historial", saved.exceptionOrNull())
                return
            }
            events.value += e
        }
        p.edit().putInt("total", total).putLong("seen", at).putString("address", address ?: known).apply()
    }
}

/** Cuentas del historial (sin Android, para poder probarlas). */
object IqosSticks {
    /** [count] sticks en algún momento entre [from] y [to] (ms de reloj). */
    data class Event(val from: Long, val to: Long, val count: Int) {
        fun format() = "$from,$to,$count"

        companion object {
            fun parse(line: String): Event? {
                val p = line.split(",").map { it.trim().toLongOrNull() ?: return null }
                return if (p.size == 3 && p[2] > 0) Event(p[0], p[1], p[2].toInt()) else null
            }
        }
    }

    /** Tamaño de cada barra y cuántas se enseñan. */
    enum class Period(val bars: Int) { HALF_HOUR(24), HOUR(24), DAY(14), WEEK(12), MONTH(12), YEAR(5) }

    data class Bucket(val start: ZonedDateTime, val end: ZonedDateTime, val count: Int)

    /** [unplaced]: sticks de esas fechas cuya barra no se puede saber. */
    data class Series(val buckets: List<Bucket>, val unplaced: Int)

    /** Con un intervalo de hasta esto, la hora en que se vio vale como hora del stick. */
    private const val CLOSE_MS = 90 * 60_000L

    private fun floor(t: ZonedDateTime, p: Period): ZonedDateTime {
        val day = t.truncatedTo(ChronoUnit.DAYS)
        return when (p) {
            Period.HALF_HOUR -> t.truncatedTo(ChronoUnit.HOURS).plusMinutes(if (t.minute >= 30) 30 else 0)
            Period.HOUR -> t.truncatedTo(ChronoUnit.HOURS)
            Period.DAY -> day
            Period.WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            Period.MONTH -> day.withDayOfMonth(1)
            Period.YEAR -> day.withDayOfYear(1)
        }
    }

    private fun plus(t: ZonedDateTime, p: Period, n: Long): ZonedDateTime =
        when (p) {
            Period.HALF_HOUR -> t.plusMinutes(30 * n)
            Period.HOUR -> t.plusHours(n)
            Period.DAY -> t.plusDays(n)
            Period.WEEK -> t.plusWeeks(n)
            Period.MONTH -> t.plusMonths(n)
            Period.YEAR -> t.plusYears(n)
        }

    fun series(events: List<Event>, period: Period, now: Long, zone: ZoneId): Series {
        val last = floor(Instant.ofEpochMilli(now).atZone(zone), period)
        val starts = (0 until period.bars).map { plus(last, period, (it - period.bars + 1).toLong()) }
        val edges = starts.map { it.toInstant().toEpochMilli() } + plus(last, period, 1).toInstant().toEpochMilli()
        val counts = IntArray(period.bars)
        var unplaced = 0
        for (e in events) {
            if (e.to < edges.first() || e.to >= edges.last()) continue
            val bar = edges.indexOfLast { it <= e.to }
            if (e.from >= edges[bar] || e.to - e.from <= CLOSE_MS) counts[bar] += e.count else unplaced += e.count
        }
        return Series(starts.mapIndexed { i, s -> Bucket(s, plus(s, period, 1), counts[i]) }, unplaced)
    }

    /** Sticks de hoy. */
    fun today(events: List<Event>, now: Long, zone: ZoneId): Int = series(events, Period.DAY, now, zone).buckets.last().count
}
