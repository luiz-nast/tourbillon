package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** A semana da tela principal e o que toca em cada dia, com dados de mentira. */
class TelaPrincipalTest {
    private val quarta = LocalDate.of(2026, 12, 9)
    private val agora = ZonedDateTime.of(2026, 12, 9, 9, 41, 0, 0, ZoneId.of("America/Sao_Paulo"))

    @Test fun aSemanaVaiDeSegundaADomingo() {
        val semana = semanaDe(quarta)
        assertEquals(LocalDate.of(2026, 12, 7), semana.first())
        assertEquals(LocalDate.of(2026, 12, 13), semana.last())
        assertEquals(DayOfWeek.MONDAY, semana.first().dayOfWeek)
    }

    @Test fun domingoPertenceASemanaQueTerminaNele() = assertEquals(LocalDate.of(2026, 12, 7), semanaDe(LocalDate.of(2026, 12, 13)).first())

    @Test fun alarmeQueRepeteTocaNosDiasDele() {
        val a = Alarme(1, 4, 0, dias = setOf(1, 3))
        assertTrue(a.tocaEm(quarta, agora))
        assertFalse(a.tocaEm(quarta.plusDays(1), agora))
    }

    @Test fun alarmeDeUmaVezTocaSoNoProximoDisparo() {
        val depois = Alarme(2, 21, 0) // hoje às 21:00
        val antes = Alarme(3, 7, 0) // já passou: amanhã
        assertTrue(depois.tocaEm(quarta, agora))
        assertFalse(antes.tocaEm(quarta, agora))
        assertTrue(antes.tocaEm(quarta.plusDays(1), agora))
    }

    @Test fun alarmeDeUmaVezQueCaiNaSemanaSeguinteApareceNoDomingo() {
        val domingo = LocalDate.of(2026, 12, 13)
        val noite = ZonedDateTime.of(2026, 12, 13, 22, 0, 0, 0, ZoneId.of("America/Sao_Paulo"))
        val a = Alarme(4, 4, 0) // amanhã de madrugada: segunda, fora da semana
        assertTrue(a.tocaEm(domingo, noite))
        assertFalse(a.tocaEm(domingo.plusDays(1), noite))
    }

    @Test fun idRepetidoNoMesmoDiaVaiUmSo() {
        val l = { id: String, dia: LocalDate -> LembreteDoChiron(id, dia, "09:00", "Dentist", false) }
        val dia = l("7", quarta).dia
        assertEquals(1, listOf(l("7", quarta), l("7", quarta), l("7", quarta.plusDays(1))).doDia(dia).size)
    }

    @Test fun oProximoEOMaisCedoDosLigados() {
        val alarmes = listOf(Alarme(1, 10, 0, ativo = false), Alarme(2, 7, 0), Alarme(3, 21, 0))
        assertEquals("Next alarm Wed 21:00, in 11 h 19 min", textoDoProximo(alarmes, agora))
    }

    @Test fun oProximoDeSegundaASextaVistoNoDomingo() {
        val noite = ZonedDateTime.of(2026, 12, 13, 22, 0, 0, 0, ZoneId.of("America/Sao_Paulo"))
        assertEquals("Next alarm Mon 04:50, in 6 h 50 min", textoDoProximo(listOf(Alarme(1, 4, 50, dias = (1..5).toSet())), noite))
    }

    @Test fun semAlarmeLigadoNaoHaProximo() {
        assertEquals("No alarm is on.", textoDoProximo(emptyList(), agora))
        assertEquals("No alarm is on.", textoDoProximo(listOf(Alarme(1, 4, 50, ativo = false)), agora))
    }

    @Test fun salvoEONovoOuOEditadoENaoOInterruptor() {
        val a = Alarme(1, 4, 0)
        val b = Alarme(2, 5, 0)
        assertEquals(b, salvoEntre(listOf(a), listOf(a, b)))
        assertEquals(b.copy(hora = 6), salvoEntre(listOf(a, b), listOf(a, b.copy(hora = 6))))
        assertNull(salvoEntre(listOf(a, b), listOf(a, b.copy(ativo = false))))
        assertNull(salvoEntre(listOf(a, b), listOf(a)))
    }

    @Test fun excluidoEOQueSaiuDaLista() {
        val a = Alarme(1, 4, 0)
        val b = Alarme(2, 5, 0)
        assertEquals(b, excluidoEntre(listOf(a, b), listOf(a)))
        assertNull(excluidoEntre(listOf(a), listOf(a, b)))
        assertNull(excluidoEntre(listOf(a), listOf(a.copy(ativo = false))))
    }

    @Test fun diaDoSalvoDeHojeEmDianteEDepoisOsQuePassaram() {
        val dia = { dias: Set<Int> -> diaDoSalvo(Alarme(1, 4, 0, dias = dias), semanaDe(quarta), quarta, agora) }
        assertNull(dia(setOf(1, 3, 5))) // toca hoje
        assertEquals(quarta.plusDays(2), dia(setOf(1, 5)))
        assertEquals(quarta.minusDays(2), dia(setOf(1)))
        assertNull(dia(setOf(8))) // nenhum dia da semana
    }
}
