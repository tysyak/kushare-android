package org.kushare.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.kushare.app.IqosSticks.Event
import org.kushare.app.IqosSticks.Period
import java.time.LocalDateTime
import java.time.ZoneId

class IqosSticksTest {
    private val zone = ZoneId.of("America/Mexico_City")

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private val now = at("2026-12-11T22:50:00")

    @Test fun coloca_cada_stick_en_su_barra() {
        val events = listOf(
            Event(at("2026-12-11T21:40:00"), at("2026-12-11T22:10:00"), 1),
            Event(at("2026-12-11T22:10:00"), at("2026-12-11T22:35:00"), 2),
        )
        val half = IqosSticks.series(events, Period.HALF_HOUR, now, zone)
        assertEquals(24, half.buckets.size)
        assertEquals(listOf(1, 2), half.buckets.takeLast(2).map { it.count })
        assertEquals(3, IqosSticks.series(events, Period.HOUR, now, zone).buckets.last().count)
        Period.entries.forEach { p ->
            val s = IqosSticks.series(events, p, now, zone)
            assertEquals(p.name, 3, s.buckets.sumOf { it.count } + s.unplaced)
        }
    }

    @Test fun un_intervalo_largo_cuenta_en_el_dia_pero_no_en_una_hora() {
        // Lo que pasó de verdad: 13 sticks entre dos lecturas, 17:58 y 22:25.
        val events = listOf(Event(at("2026-12-11T17:58:38"), at("2026-12-11T22:25:49"), 13))
        val hour = IqosSticks.series(events, Period.HOUR, now, zone)
        assertEquals(0, hour.buckets.sumOf { it.count })
        assertEquals(13, hour.unplaced)
        assertEquals(13, IqosSticks.today(events, now, zone))
    }

    @Test fun toda_la_noche_sin_lecturas_no_se_adjudica_a_un_dia() {
        val events = listOf(Event(at("2026-12-10T20:00:00"), at("2026-12-11T09:00:00"), 4))
        val day = IqosSticks.series(events, Period.DAY, now, zone)
        assertEquals(0, day.buckets.sumOf { it.count })
        assertEquals(4, day.unplaced)
        assertEquals(4, IqosSticks.series(events, Period.WEEK, now, zone).buckets.last().count)
    }

    @Test fun la_semana_empieza_el_lunes_y_lo_antiguo_no_sale() {
        val week = IqosSticks.series(emptyList(), Period.WEEK, now, zone)
        assertEquals("2026-12-07", week.buckets.last().start.toLocalDate().toString())
        val old = listOf(Event(at("2026-11-01T10:00:00"), at("2026-11-01T10:20:00"), 1))
        assertEquals(0, IqosSticks.series(old, Period.DAY, now, zone).let { s -> s.buckets.sumOf { it.count } + s.unplaced })
    }

    @Test fun guarda_y_lee_lineas() {
        val e = Event(1, 2, 3)
        assertEquals(e, Event.parse(e.format()))
        assertNull(Event.parse("1,2"))
        assertNull(Event.parse("1,x,3"))
    }
}
