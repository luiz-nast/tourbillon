package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O que a Escuta entrega à IA (RegrasConversa.kt). */
class EscutaTest {
    @Test
    fun aFalaVaiComAsOutrasHipotesesDoReconhecedor() {
        assertEquals("Nice, I slept well", falaComAlternativas("Nice, I slept well", emptyList()))
        // Iguais à fala (mesmo de outro jeito) e repetidas ficam de fora; no máximo duas
        assertEquals("Nice, I slept well", falaComAlternativas("Nice, I slept well", listOf("nice, i slept well", " Nice, I slept well ")))
        assertEquals("Nice, I slept well", falaComAlternativas("Nice, I slept well", listOf("Nice I slept well."))) // só a pontuação mudou
        assertEquals(
            "I need a nice cream\n(The speech recognizer also heard: \"I need an ice cream\".)",
            falaComAlternativas("I need a nice cream", listOf("I need an ice cream")), // as mesmas letras, outras palavras
        )
        assertEquals(
            "Nice, I slept well\n(The speech recognizer also heard: \"Knife, I slept well\" / \"Nice, I slept while\".)",
            falaComAlternativas("Nice, I slept well", listOf("Knife, I slept well", "Nice, I slept while", "Knife, I slept well", "Mice, I slept well")),
        )
    }

    @Test
    fun aRespostaDeUmaOuDuasPalavrasVaiMarcada() {
        assertEquals("Yeah\n(He said only one or two words.)", falaComAlternativas("Yeah", emptyList()))
        assertEquals("I slept well", falaComAlternativas("I slept well", emptyList()))
        assertEquals(
            "Not much\n(The speech recognizer also heard: \"Not mush\".)\n(He said only one or two words.)",
            falaComAlternativas("Not much", listOf("Not mush")),
        )
    }

    @Test
    fun somSemPalavraSoDerrubaUmReconhecedorQueNuncaEscreveu() {
        val mudo = Falhas(5)
        repeat(5) { mudo.caiu(semPalavra = true) }
        assertTrue(mudo.demais)
        val vivo = Falhas(5)
        vivo.escreveu()
        repeat(9) { vivo.caiu(semPalavra = true) }
        assertFalse(vivo.demais)
        repeat(5) { vivo.caiu() } // erro de verdade continua contando
        assertTrue(vivo.demais)
    }

    @Test
    fun reconhecedorQueMorreCaladoNoMeioNaoPrendeATalk() {
        val falhas = Falhas(5)
        falhas.escreveu()
        repeat(MUDAS_MAX - 1) { falhas.caiu(semPalavra = true) }
        assertFalse(falhas.demais)
        falhas.escreveu() // uma palavra recomeça a conta
        repeat(MUDAS_MAX - 1) { falhas.caiu(semPalavra = true) }
        assertFalse(falhas.demais)
        falhas.caiu(semPalavra = true)
        assertTrue(falhas.demais)
    }
}
