package com.implacavel.alarme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O limite de um aviso a cada 30 s da missão viva (AvisoAoChiron.kt). */
class AvisoAoChironTest {
    private val t0 = 1_000_000L

    @Test
    fun oPrimeiroAvisoSai() = assertTrue(AvisoAoChiron.deveAvisar(t0, AvisoAoChiron.NUNCA))

    @Test
    fun logoDepoisDeLigarOPrimeiroAvisoSai() = assertTrue(AvisoAoChiron.deveAvisar(0L, AvisoAoChiron.ultimo))

    @Test
    fun vinteENoveSegundosDepoisNaoSai() = assertFalse(AvisoAoChiron.deveAvisar(t0 + 29_000, t0))

    @Test
    fun trintaSegundosDepoisSai() = assertTrue(AvisoAoChiron.deveAvisar(t0 + 30_000, t0))
}
