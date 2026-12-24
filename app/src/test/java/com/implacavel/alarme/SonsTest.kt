package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Qual som da biblioteca o alarme toca (Sons.kt). */
class SonsTest {
    @Test
    fun oSomQueToca() {
        val nomes = listOf("Mar.mp3", "Raya.mp3")
        assertEquals("Raya.mp3", somQueToca("Raya.mp3", "Mar.mp3", nomes))
        assertEquals("Mar.mp3", somQueToca("Sumiu.mp3", "Mar.mp3", nomes)) // o dele foi apagado
        assertEquals("Mar.mp3", somQueToca(null, "Mar.mp3", nomes))
        assertNull(somQueToca(null, null, nomes))
        assertNull(somQueToca("Sumiu.mp3", "Sumiu também.mp3", nomes)) // o toque do celular
    }
}
