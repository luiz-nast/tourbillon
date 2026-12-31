package com.implacavel.alarme

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ObjetoTest {
    @Test fun etapaObjetoIdaEVoltaESoElaGravaOObjeto() {
        val etapa = Etapa(Atividade.PHOTO, 1, objeto = "a1")
        assertEquals(etapa, Etapa.deJson(etapa.paraJson()))
        assertFalse(Etapa(Atividade.REPEAT, 10).paraJson().has("o"))
        assertEquals("", Etapa.deJson(JSONObject("""{"a":"CAMERA","v":20}"""))!!.objeto)
        assertEquals("Object", etapa.emTexto())
        assertEquals("Repeat 1 phrase", Etapa(Atividade.REPEAT, 1).emTexto())
        assertEquals("Game 1 kill", Etapa(Atividade.GAME, 1).emTexto())
    }

    @Test fun desisteCom5RecusasOu3Minutos() {
        assertFalse(desisteDoObjeto(4, PRAZO_DO_OBJETO_MS - 1))
        assertTrue(desisteDoObjeto(5, 0))
        assertTrue(desisteDoObjeto(0, PRAZO_DO_OBJETO_MS))
    }

    @Test fun progressoLembraAsRecusasEOTempo() {
        val p = Progresso(desde = 1, recusas = 3, objetoMs = 90_000)
        assertEquals(p, Progresso.deJson(p.paraJson()))
    }

    @Test fun juncaoFicaComOMaisNovoInclusiveALapide() {
        fun o(id: String, em: Long, apagado: Boolean = false) = Objeto(id, id, em, apagado)
        val meus = listOf(o("igual", 5), o("velho", 1), o("novoAqui", 9))
        val outros = listOf(o("igual", 5), o("velho", 2, apagado = true), o("novoAqui", 3), o("deLa", 1))
        assertEquals(listOf(o("velho", 2, apagado = true), o("deLa", 1)), novidades(meus, outros))
    }

    @Test fun oProviderSoEntregaAListaEAsFotos() {
        assertTrue(listOf("objetos.json", "objeto-a1f-0.jpg").all(NOME_PUBLICO::matches))
        for (nome in listOf("..", "../objetos.json", "objetos.json.bak", "ajustes.xml", "objeto-../x-0.jpg", "objeto-a1-0.jpg/..")) assertFalse(nome, NOME_PUBLICO.matches(nome))
    }

    @Test fun escuroPelaLuzEOCorteDaNota() {
        assertTrue(escuro(intArrayOf(0x101010, 0x202020)))
        assertFalse(escuro(intArrayOf(0x808080)))
        assertTrue(reconhece(LIMIAR))
        assertFalse(reconhece(LIMIAR - 0.001f))
    }

    @Test fun idaEVolta() {
        val volta = objetosDeJson(objetosParaJson(listOf(copo, Objeto("b", "Key", 8, apagado = true))))
        assertEquals(listOf("a" to false, "b" to true), volta.map { it.id to it.apagado })
        assertEquals(7L, volta[0].mudadoEm)
        assertEquals(1, volta[0].fotos[0].lugar)
        assertArrayEquals(copo.fotos[0].vetores[1], volta[0].fotos[0].vetores[1], 0f)
    }

    @Test fun valeOMelhorParDeVistas() {
        assertEquals(0.8f, parecido(copo.fotos, listOf(v(0f, 0f, 1f), v(0.6f, 0.8f))), 1e-6f)
        assertEquals(0f, parecido(emptyList(), listOf(v(1f))))
    }

    @Test fun validaCadaFotoComAsDosOutrosLugares() {
        val bom = v(1f)
        val fora = v(0f, 1f)
        assertEquals(emptyList<Int>(), naoReconhecidas(listOf(foto(1, bom), foto(2, bom), foto(3, bom))))
        // as duas do lugar 3 se parecem entre si, mas nenhuma dos outros lugares as reconhece
        assertEquals(listOf(4, 5), naoReconhecidas(listOf(foto(1, bom), foto(1, bom), foto(2, bom), foto(2, bom), foto(3, fora), foto(3, fora))))
    }

    @Test fun numLugarSoValidaEntreSi() {
        assertEquals(listOf(3), naoReconhecidas(listOf(foto(1, v(1f)), foto(1, v(1f)), foto(1, v(1f)), foto(1, v(0f, 1f)))))
    }

    @Test fun preparaComoOPil() {
        // o mesmo desenho reduzido pelo PIL (BICUBIC) no PC; um nível de folga pelo arredondamento
        val lado = 500
        val pixels = IntArray(lado * lado) { i ->
            val x = i % lado
            val y = i / lado
            0xFF shl 24 or ((x * 7 + y * 3) % 256 shl 16) or ((if ((x / 9 + y / 13) % 2 != 0) 230 else 20) shl 8) or ((x * x + y) % 256)
        }
        val saida = preparar(pixels, lado)
        val media = floatArrayOf(0.485f, 0.456f, 0.406f)
        val desvio = floatArrayOf(0.229f, 0.224f, 0.225f)
        fun nivel(c: Int, x: Int, y: Int) = (saida[c * 224 * 224 + y * 224 + x] * desvio[c] + media[c]) * 255
        val esperado = mapOf((0 to 0) to intArrayOf(7, 20, 2), (37 to 101) to intArrayOf(247, 13, 123), (223 to 223) to intArrayOf(119, 230, 181), (112 to 5) to intArrayOf(152, 172, 41), (200 to 150) to intArrayOf(39, 1, 144))
        for ((p, rgb) in esperado) for (c in 0..2) assertEquals("$p canal $c", rgb[c].toFloat(), nivel(c, p.first, p.second), 1.01f)
    }

    private fun v(x: Float, y: Float = 0f, z: Float = 0f) = sqrt(x * x + y * y + z * z).let { floatArrayOf(x / it, y / it, z / it) }
    private fun foto(lugar: Int, vararg vistas: FloatArray) = Foto(lugar, vistas.toList())
    private val copo = Objeto("a", "Mug", 7, fotos = listOf(foto(1, v(1f), v(0f, 1f))))
}
