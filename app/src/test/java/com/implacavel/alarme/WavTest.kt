package com.implacavel.alarme

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** O leitor das falas gravadas (Wav.kt). */
class WavTest {
    @get:Rule
    val pasta = TemporaryFolder()

    private val amostras = shortArrayOf(0, 1, -1, 258, Short.MAX_VALUE, Short.MIN_VALUE)
    private val som = bytes(amostras.size * 2) { amostras.forEach { a -> putShort(a) } }

    private fun bytes(tamanho: Int, monta: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(tamanho).order(ByteOrder.LITTLE_ENDIAN).apply(monta).array()

    private fun bloco(id: String, corpo: ByteArray, tamanho: Int = corpo.size) =
        bytes(8 + corpo.size) { put(id.toByteArray()).putInt(tamanho).put(corpo) }

    private fun fmt(codigo: Int = 1, canais: Int = 1, bits: Int = 16) = bloco("fmt ", bytes(16) {
        putShort(codigo.toShort()).putShort(canais.toShort()).putInt(TAXA).putInt(TAXA * canais * bits / 8)
        putShort((canais * bits / 8).toShort()).putShort(bits.toShort())
    })

    private fun wav(vararg blocos: ByteArray): ByteArray {
        val corpo = blocos.fold("WAVE".toByteArray()) { junto, bloco -> junto + bloco }
        return bloco("RIFF", corpo)
    }

    private fun ler(arquivo: ByteArray) = lerPcm16(pasta.newFile().apply { writeBytes(arquivo) })

    private fun confere(esperado: ShortArray, arquivo: ByteArray) {
        val (lidas, taxa) = ler(arquivo)!!
        assertArrayEquals(esperado, lidas)
        assertEquals(TAXA, taxa)
    }

    @Test
    fun leOWavDoSintetizador() {
        val arquivo = wav(fmt(), bloco("data", som))
        assertEquals(44 + som.size, arquivo.size)
        confere(amostras, arquivo)
        // O que vem depois do data não é som
        confere(amostras, wav(fmt(), bloco("data", som), bloco("LIST", ByteArray(4) { 7 })))
    }

    @Test
    fun tamanhoEmBrancoValeAteOFim() {
        for (tamanho in listOf(0, -1)) confere(amostras, wav(fmt(), bloco("data", som, tamanho))) // -1 = 0xFFFFFFFF
    }

    @Test
    fun dataCortadoLeSoAsAmostrasInteiras() {
        confere(amostras.copyOf(4), wav(fmt(), bloco("data", som.copyOf(9), som.size)))
    }

    @Test
    fun blocoImparAntesDoData() {
        // O bloco de tamanho ímpar leva um byte de enchimento, fora do tamanho
        confere(amostras, wav(fmt(), bloco("LIST", ByteArray(6) { 7 }, tamanho = 5), bloco("data", som)))
    }

    @Test
    fun outroFormatoDaNull() {
        val data = bloco("data", som)
        val estragados = mapOf(
            "estéreo" to wav(fmt(canais = 2), data),
            "8 bits" to wav(fmt(bits = 8), data),
            "comprimido" to wav(fmt(codigo = 3), data),
            "sem fmt" to wav(data),
            "sem data" to wav(fmt()),
            "não é WAV" to ByteArray(44),
            "vazio" to ByteArray(0),
        )
        for ((nome, arquivo) in estragados) assertNull(nome, ler(arquivo))
    }

    private companion object {
        const val TAXA = 24_000
    }
}
