package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** As falas que se juntam na Repeat (Ouvinte.kt). */
class OuvinteTest {
    @Test
    fun aFraseDitaEmDoisPedacosVale() {
        val frase = "I am fully awake and ready to make money"
        val comeco = "I am fully awake"
        val fim = "and ready to make money"
        assertFalse(repetiu(frase, comeco))
        assertFalse(repetiu(frase, fim))
        assertTrue(repetiu(frase, juntarFala(comeco, fim)))
    }

    @Test
    fun soAsUltimasVintePalavrasFicam() {
        val palavras = (1..30).map { "p$it" }
        val juntas = juntarFala(palavras.take(15).joinToString(" "), palavras.drop(15).joinToString(" "))
        assertEquals(palavras.takeLast(20).joinToString(" "), juntas)
    }

    @Test
    fun semNadaAntesFicaSoOPedaco() {
        assertEquals("I am fully awake", juntarFala("", "I am fully awake"))
    }
}
