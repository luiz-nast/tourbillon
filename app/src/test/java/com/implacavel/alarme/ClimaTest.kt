package com.implacavel.alarme

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quando a chuva molha o bastante pra oferecer a troca, e o que entra no lugar (Clima.kt, Corrente.kt). */
class ClimaTest {
    @Test fun secoOuFracaSegueNaRua() {
        assertFalse(chuvaQueMolha(0.0, 0))
        assertFalse(chuvaQueMolha(0.1, 3)) // nublado, garoa de nada
        assertFalse(chuvaQueMolha(0.6, null)) // abaixo de 2,5 mm/h
        assertFalse(chuvaQueMolha(null, 61)) // chuva fraca (WMO)
        assertFalse(chuvaQueMolha(null, 51)) // garoa
        assertFalse(chuvaQueMolha(null, 80)) // pancada fraca
    }

    @Test fun chuvaQueMolhaOfereceATroca() {
        assertTrue(chuvaQueMolha(0.7, null))
        assertTrue(chuvaQueMolha(null, 63)) // moderada
        assertTrue(chuvaQueMolha(null, 81)) // pancada
        assertTrue(chuvaQueMolha(null, 65)) // chuva forte (WMO)
        assertTrue(chuvaQueMolha(null, 95)) // tempestade
        assertTrue(chuvaQueMolha(10.0, 61)) // o mm ganha do código fraco
        assertTrue(chuvaQueMolha(3.0, 65))
    }

    @Test fun asTrocasEOGameQueCaiNaChuva() {
        assertEquals(listOf(Etapa(Atividade.GAME, 300), Etapa(Atividade.CAMERA, 30)), trocasDaChuva(camera = true))
        assertEquals(listOf(Etapa(Atividade.GAME, 300)), trocasDaChuva(camera = false))
        assertEquals(Etapa(Atividade.CAMERA, 30), noLugarDoJogo(emptyList(), 0, chuva = true, camera = true, mortes = 100))
        assertEquals(Etapa(Atividade.WALK, 3), noLugarDoJogo(emptyList(), 0, chuva = true, camera = false, mortes = 100))
        assertEquals(Etapa(Atividade.WALK, 8), noLugarDoJogo(emptyList(), 0, chuva = false, camera = true, mortes = 300))
        assertTrue(Progresso.deJson(org.json.JSONObject(Progresso(1, pelaChuva = true).paraJson().toString())).pelaChuva)
    }

    @Test fun semDadoSegueNaRua() {
        assertFalse(chuvaQueMolha(null, null))
    }

    @Test fun respostaQuebradaLancaPraQuemChamaRegistrar() {
        assertThrows(JSONException::class.java) { chuvaNoOpenMeteo("não é json") }
        assertThrows(JSONException::class.java) { chuvaNoOpenMeteo("""{"outra":1}""") }
        assertThrows(JSONException::class.java) { chuvaNoOpenMeteo("""{"current":{}}""") } // não apaga a chuva já vista
    }

    @Test fun leOResponderDoOpenMeteo() {
        assertFalse(chuvaNoOpenMeteo("""{"current":{"precipitation":0.0,"weather_code":2}}"""))
        assertFalse(chuvaNoOpenMeteo("""{"current":{"precipitation":0.5,"weather_code":61}}"""))
        assertTrue(chuvaNoOpenMeteo("""{"current":{"precipitation":4.2,"weather_code":65}}"""))
    }

    @Test fun oEnderecoUsaPontoDecimalEDuasCasas() {
        val url = enderecoDoClima(-15.793, -47.882)
        assertTrue(url, url.contains("latitude=-15.79") && url.contains("longitude=-47.88"))
        assertTrue(url, url.contains("current=precipitation,weather_code"))
    }
}
