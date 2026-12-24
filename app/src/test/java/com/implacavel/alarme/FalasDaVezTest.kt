package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Test

/** O que a pessoa disse na vez, com as sessões do reconhecedor caindo e os resultados atrasados (Escuta.kt). */
class FalasDaVezTest {
    private val falas = FalasDaVez()

    /** Uma frase da vez anterior ainda aberta no reconhecedor quando a vez nova começa, em [agora]. */
    private fun vezNovaComFraseAberta(agora: Long) {
        falas.pedaco("Nice, I slept", agora - 100)
        falas.novaVez(agora)
        assertEquals("", falas.texto)
    }

    @Test
    fun aSessaoQueCaiNoMeioDaFraseNaoPerdeAsPalavras() {
        falas.terminou(listOf("Good morning."), 1_000)
        falas.pedaco("I slept", 2_000)
        assertEquals("Good morning. I slept", falas.texto)
        falas.fechouSemResultado()
        falas.fechouSemResultado() // a reabertura fecha outra vez: nada em dobro
        assertEquals("Good morning. I slept", falas.texto)
        falas.pedaco("very", 3_000)
        falas.pedaco("very well", 3_200)
        assertEquals("Good morning. I slept very well", falas.texto)
        falas.terminou(listOf("Very well."), 3_500)
        assertEquals("Good morning. I slept Very well.", falas.texto)
    }

    @Test
    fun oFinalVazioNaoPerdeAsPalavrasNemDescartaAVezSeguinte() {
        falas.pedaco("I slept", 1_000)
        falas.fechouSemResultado()
        falas.pedaco("very well", 2_000)
        assertEquals("I slept very well", falas.texto)
        falas.fechouSemResultado()
        falas.novaVez(3_000)
        falas.pedaco("Coffee", 3_100)
        assertEquals("Coffee", falas.texto)
    }

    @Test
    fun oFinalAtrasadoDaVezAnteriorNaoEntra() {
        vezNovaComFraseAberta(10_000)
        falas.terminou(listOf("Nice, I slept well."), 10_900)
        assertEquals("", falas.texto)
        // Só ele: a frase seguinte já é da vez nova, mesmo dentro dos 2 s
        falas.pedaco("Coffee", 11_200)
        assertEquals("Coffee", falas.texto)
        falas.terminou(listOf("Coffee."), 11_500)
        assertEquals("Coffee.", falas.texto)
    }

    @Test
    fun oParcialAtrasadoTambemNaoEntraAteDoisSegundos() {
        vezNovaComFraseAberta(10_000)
        falas.pedaco("Nice, I slept well", 11_999)
        assertEquals("", falas.texto)
        falas.pedaco("Coffee", 12_000)
        assertEquals("Coffee", falas.texto)
    }

    @Test
    fun semFraseAbertaAVezNovaValeNaHora() {
        falas.terminou(listOf("Nice, I slept well."), 9_000)
        falas.novaVez(10_000)
        falas.terminou(listOf("Coffee."), 10_100)
        assertEquals("Coffee.", falas.texto)
    }

    @Test
    fun umSomNovoOuOFimDaSessaoParaODescarte() {
        vezNovaComFraseAberta(10_000)
        falas.somNovo()
        falas.pedaco("Coffee", 10_500)
        assertEquals("Coffee", falas.texto)

        vezNovaComFraseAberta(20_000)
        falas.fechouSemResultado()
        assertEquals("", falas.texto) // a frase velha não volta com a queda
        falas.terminou(listOf("Bread."), 20_500)
        assertEquals("Bread.", falas.texto)
    }

    @Test
    fun duasVezesSeguidasComAFraseVelhaAbertaContinuamDescartando() {
        vezNovaComFraseAberta(10_000)
        falas.novaVez(11_500)
        falas.terminou(listOf("Nice, I slept well."), 13_000)
        assertEquals("", falas.texto)
    }

    @Test
    fun asAlternativasSoComUmaFraseTerminadaENadaAberto() {
        falas.terminou(listOf("Nice, I slept well", "Knife, I slept well"), 1_000)
        assertEquals(listOf("Knife, I slept well"), falas.alternativas())
        falas.pedaco("and", 2_000)
        assertEquals(emptyList<String>(), falas.alternativas())
        falas.terminou(listOf("and you", "and new"), 2_500)
        assertEquals(emptyList<String>(), falas.alternativas())

        falas.novaVez(10_000)
        falas.pedaco("I slept", 10_500)
        falas.fechouSemResultado()
        assertEquals(emptyList<String>(), falas.alternativas())
    }
}
