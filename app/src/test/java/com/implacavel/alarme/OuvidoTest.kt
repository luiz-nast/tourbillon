package com.implacavel.alarme

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** As regras do ouvido local (Transcritor.kt). */
class OuvidoTest {
    @Test
    fun oTextoLocalValeSalvoSemEleOuNumaRespostaCurtaConhecida() {
        assertEquals("Eu dormi mal", textoDaConversa("a you dormi mall", "Eu dormi mal"))
        assertEquals("I slept well", textoDaConversa("I slept well", null))
        assertEquals("I slept well", textoDaConversa("I slept well", " "))
        assertEquals("Sim.", textoDaConversa("Sim.", "See."))
        assertEquals("Stop", textoDaConversa("Stop", "It's top."))
        assertEquals("Não", textoDaConversa("Não", "Now"))
        // Uma palavra só no Google, mas uma frase no local: ele falou mais que "no"
        assertEquals("Não quero levantar agora", textoDaConversa("no", "Não quero levantar agora"))
    }

    @Test
    fun soAbreSeSobrarAMemoriaDoGemma() {
        assertTrue(ouvidoCabe(3_259L * 1024 * 1024))
        assertFalse(ouvidoCabe(2_245L * 1024 * 1024))
    }

    @Test
    fun aMorteComOOuvidoAbertoNaoOFechaPraSempre() {
        val hora = 60 * 60 * 1000L
        assertFalse(ouvidoBloqueado(0, 100 * hora)) // solto
        assertTrue(ouvidoBloqueado(100 * hora, 101 * hora))
        assertFalse(ouvidoBloqueado(100 * hora, 124 * hora))
    }

    @Test
    fun aVozBaixaSobeAteOPico() {
        assertArrayEquals(floatArrayOf(0.45f, -0.9f), normalizadas(shortArrayOf(100, -200)), 0.001f)
        assertArrayEquals(floatArrayOf(0f), normalizadas(shortArrayOf(0)), 0f)
    }
}
