package com.implacavel.alarme

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FotoTest {
    @Test fun etapaPhotoIdaEVoltaESoElaGravaOObjeto() {
        val etapa = Etapa(Atividade.PHOTO, 1, objeto = "a1")
        assertEquals(etapa, Etapa.deJson(etapa.paraJson()))
        assertFalse(Etapa(Atividade.REPEAT, 10).paraJson().has("o"))
        assertEquals("", Etapa.deJson(JSONObject("""{"a":"CAMERA","v":20}"""))!!.objeto)
        assertEquals("Photo", etapa.emTexto())
    }

    @Test fun desisteCom5RecusasOu3Minutos() {
        assertFalse(desisteDaFoto(4, PRAZO_DA_FOTO_MS - 1))
        assertTrue(desisteDaFoto(5, 0))
        assertTrue(desisteDaFoto(0, 3 * 60_000L))
        assertEquals(Etapa(Atividade.REPEAT, 30), NO_LUGAR_DA_FOTO)
    }

    @Test fun progressoLembraAsRecusasEOTempo() {
        val p = Progresso(desde = 1, recusas = 3, fotoMs = 90_000)
        assertEquals(p, Progresso.deJson(p.paraJson()))
    }

    @Test fun juncaoFicaComOMaisNovoInclusiveALapide() {
        fun o(id: String, em: Long, apagado: Boolean = false) = Objeto(id, id, em, apagado)
        val meus = listOf(o("igual", 5), o("velho", 1), o("novoAqui", 9))
        val outros = listOf(o("igual", 5), o("velho", 2, apagado = true), o("novoAqui", 3), o("deLa", 1))
        assertEquals(listOf(o("velho", 2, apagado = true), o("deLa", 1)), novidades(meus, outros))
    }

    @Test fun objetosIdaEVoltaELimiar() {
        val o = Objeto("a1", "Mug", 7, vetores = listOf(floatArrayOf(1f, 0f)))
        val lido = objetosDeJson(objetosParaJson(listOf(o))).single()
        assertEquals("Mug", lido.nome)
        assertTrue(lido.parecido(floatArrayOf(1f, 0f)) >= LIMIAR)
        assertTrue(lido.parecido(floatArrayOf(0f, 1f)) < LIMIAR)
    }
}
