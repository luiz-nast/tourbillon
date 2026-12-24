package com.implacavel.alarme

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O mudo do teste pelo cabo (Sirene.kt). */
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
}
