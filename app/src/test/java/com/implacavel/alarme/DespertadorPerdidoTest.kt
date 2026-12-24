package com.implacavel.alarme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** A janela do despertador perdido (celular desligado na hora): toca quando ele volta, até 12 h depois (Agendador.perdido e tocaComoPerdido). */
class DespertadorPerdidoTest {
    private val agora = 1_800_000_000_000L
    private val dozeHoras = 12 * 60 * 60_000L

    @Test
    fun acabouDePassarToca() = assertTrue(Agendador.perdido(agora - 1_000, agora))

    @Test
    fun naHoraExataToca() = assertTrue(Agendador.perdido(agora, agora))

    @Test
    fun exatamenteDozeHorasAindaToca() = assertTrue(Agendador.perdido(agora - dozeHoras, agora))

    @Test
    fun dozeHorasE1MsJaNaoToca() = assertFalse(Agendador.perdido(agora - dozeHoras - 1, agora))

    @Test
    fun horaNoFuturoNaoToca() = assertFalse(Agendador.perdido(agora + 1, agora))

    @Test
    fun semHoraGuardadaNaoToca() = assertFalse(Agendador.perdido(0, agora))

    // Quinta-feira, 5 h depois do despertador das 04:50
    private val agoraDeManha = ZonedDateTime.of(2026, 12, 24, 9, 50, 0, 0, ZoneId.of("America/Sao_Paulo"))
    private val todoDia = Alarme(1, 4, 50, dias = (1..7).toSet())

    private fun toca(alarme: Alarme, horasAtras: Long) =
        Agendador.tocaComoPerdido(alarme, agoraDeManha.minusHours(horasAtras).toInstant().toEpochMilli(), agoraDeManha)

    @Test
    fun desligadoNaoToca() = assertFalse(toca(todoDia.copy(ativo = false), 5))

    @Test
    fun testeNaoToca() = assertFalse(toca(Alarme.teste(emptyList()), 5))

    @Test
    fun ativoNaJanelaToca() {
        assertTrue(toca(todoDia, 5))
        assertTrue(toca(todoDia.copy(dias = emptySet()), 5))
    }

    @Test
    fun desligadoHa29HorasComAOcorrenciaDeHojeHa5HorasToca() {
        assertTrue(toca(todoDia, 29))
        assertFalse(toca(todoDia.copy(dias = setOf(3)), 29)) // só às quartas: hoje não tinha
        assertFalse(toca(todoDia.copy(hora = 20), 37)) // o das 20:50 de ontem já passou das 12 h, o de hoje ainda vem
    }

    @Test
    fun deUmaVezHa29HorasNaoToca() = assertFalse(toca(todoDia.copy(dias = emptySet()), 29))

    @Test
    fun armadoNoFuturoNaoToca() = assertFalse(toca(todoDia, -19))

    @Test
    fun semHoraArmadaNaoToca() = assertFalse(Agendador.tocaComoPerdido(todoDia, 0, agoraDeManha))
}
