package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Test

/** O volume da música dos despertadores que o dono ajusta (VolumeDaSubida.kt) e a fala de sair (Saudacao.kt). */
class VolumeDaSubidaTest {

    @Test
    fun deComecoSaoOsDeSempre() {
        assertEquals(Subida(0.10f, 0.40f, 30_000), VOLUME_DA_SUBIDA_PADRAO.subida)
        assertEquals(VOLUME_DA_SUBIDA_PADRAO, VOLUME_DA_SUBIDA_PADRAO.ajustado())
    }

    @Test
    fun gravacaoTortaEntraNasFaixas() {
        val certo = VolumeDaSubida(volumeInicio = 0.9f, volumeFim = 0.3f).ajustado()
        assertEquals(0.9f, certo.volumeInicio)
        assertEquals(0.9f, certo.volumeFim) // o fim nunca abaixo do início
        assertEquals(VOLUME_DA_MUSICA.start, VolumeDaSubida(volumeInicio = 0f).ajustado().volumeInicio)
    }

    @Test
    fun naNVoltaProPadrao() {
        assertEquals(VOLUME_DA_SUBIDA_PADRAO, VolumeDaSubida(volumeInicio = Float.NaN, volumeFim = Float.NaN).ajustado())
        assertEquals(VOLUME_DA_SUBIDA_PADRAO.copy(volumeFim = 0.65f), VolumeDaSubida(volumeInicio = Float.NaN, volumeFim = 0.65f).ajustado())
        assertEquals(VolumeDaSubida(volumeInicio = 0.9f, volumeFim = 0.9f), VolumeDaSubida(volumeInicio = 0.9f, volumeFim = Float.NaN).ajustado()) // o fim padrão também não fica abaixo do início
    }

    @Test
    fun jsonIdaEVoltaEOQueFaltaVemDoPadrao() {
        val t = VolumeDaSubida(volumeInicio = 0.15f, volumeFim = 0.65f)
        assertEquals(t, VolumeDaSubida.deJson(t.paraJson()))
        assertEquals(VOLUME_DA_SUBIDA_PADRAO, VolumeDaSubida.deJson(org.json.JSONObject("{}")))
        assertEquals(VOLUME_DA_SUBIDA_PADRAO.copy(volumeFim = 0.5f), VolumeDaSubida.deJson(org.json.JSONObject("""{"volumeFim":0.5}""")))
    }

    @Test
    fun deJsonLeAsPrefsComoElasVem() {
        // SharedPreferences.getAll() devolve Float e Int, e mais as chaves que não são do volume (as antigas também)
        val prefs = mapOf("volumeInicio" to 0.15f, "volumeFim" to 0.65f, "caminhadaMin" to 30, "frases" to 99, "sobreMim" to "oi")
        assertEquals(VolumeDaSubida(volumeInicio = 0.15f, volumeFim = 0.65f), VolumeDaSubida.deJson(org.json.JSONObject(prefs)))
    }

    @Test
    fun aFalaDeSairDizOPrazo() {
        assertEquals("Time to move, sir. Get dressed and go outside: you have 4 minutes to start walking.", falaDeSair(minutos(4)))
        assertEquals("Time to move, sir. Get dressed and go outside: you have one minute to start walking.", falaDeSair(minutos(1)))
        assertEquals("Time to move, sir. Get dressed and go outside: you have half a minute to start walking.", falaDeSair(PRAZO_SAIR_TESTE_MS))
        assertEquals("Time to move, sir. Get dressed and go outside.", falaDeSair(0))
    }
}
