package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** O texto sob os dias do editor: quando o alarme repete ou, sem dias, a única vez em que toca. */
class TelaDoEditorTest {
    private val agora = ZonedDateTime.of(2026, 12, 9, 9, 41, 0, 0, ZoneId.of("America/Sao_Paulo"))

    @Test fun comDiasDizQuandoRepete() = assertEquals("Weekdays", textoDosDias(setOf(1, 2, 3, 4, 5), 4, 50, agora))

    @Test fun semDiasEComAHoraPelaFrenteTocaHoje() = assertEquals("Once, today. Then it turns itself off.", textoDosDias(emptySet(), 21, 0, agora))

    @Test fun semDiasEComAHoraPassadaTocaAmanha() {
        assertEquals("Once, tomorrow. Then it turns itself off.", textoDosDias(emptySet(), 4, 50, agora))
        assertEquals("Once, tomorrow. Then it turns itself off.", textoDosDias(emptySet(), 9, 41, agora)) // o minuto de agora já começou
    }
}
