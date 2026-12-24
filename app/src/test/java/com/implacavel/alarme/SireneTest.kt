package com.implacavel.alarme

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O mudo do teste pelo cabo e a ordem dos sons de reserva (Sirene.kt). */
class SireneTest {
    @After
    fun reporAFlag() {
        mudoPeloCabo = false
    }

    @Test
    fun oMudoDoCaboSoValeNoTeste() {
        mudoPeloCabo = true
        assertTrue(mudoVale(deTeste = true))
        assertFalse(mudoVale(deTeste = false))
        assertFalse(mudoVale(deTeste = null))
        mudoPeloCabo = false
        for (deTeste in listOf(true, false, null)) assertFalse(mudoVale(deTeste))
    }

    @Test
    fun depoisDeQuedasSeguidasOProximoSomTomaAVez() {
        val sons = listOf("música", "alarme", "toque", "reserva")
        val porSom = Sirene.QUEDAS_POR_SOM
        assertEquals(sons, vezDosSons(sons, 0))
        assertEquals("a primeira queda recomeça no mesmo som", sons, vezDosSons(sons, porSom - 1))
        assertEquals(listOf("alarme", "toque", "reserva", "música"), vezDosSons(sons, porSom))
        assertEquals(sons, vezDosSons(sons, porSom * sons.size))
        for (quedas in 0..porSom * sons.size * 2) assertEquals(sons.sorted(), vezDosSons(sons, quedas).sorted())
    }
}
