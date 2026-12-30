package com.implacavel.alarme

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** O JSON que já está gravado no celular, literal: a ida e volta dos outros testes passa mesmo com uma chave renomeada, e aí os alarmes salvos sumiriam. */
class FormatoGravadoTest {

    @Test
    fun aListaDeHojeContinuaLegivel() {
        val lido = lerAlarmes(
            """[{"id":3,"hora":4,"minuto":50,"rotulo":"Work","dias":[1,2,3,4,5],"ativo":false,"som":"rock.mp3",
                "corrente":[{"a":"CAMERA","v":21},{"a":"REPEAT","v":11},{"a":"TALK","v":9},{"a":"WALK","v":7},{"a":"GAME","v":120}]}]""",
        ) { throw it }
        val corrente = listOf(
            Etapa(Atividade.CAMERA, 21), Etapa(Atividade.REPEAT, 11), Etapa(Atividade.TALK, 9), Etapa(Atividade.WALK, 7), Etapa(Atividade.GAME, 120),
        )
        assertEquals(listOf(Alarme(3, 4, 50, "Work", setOf(1, 2, 3, 4, 5), ativo = false, som = "rock.mp3", corrente = corrente)), lido.alarmes)
        assertEquals(false, lido.migrou)
    }

    @Test
    fun aFotoDeHojeContinuaLegivel() {
        val foto = JSONObject(
            """{"alarme":{"id":3,"hora":4,"minuto":50,"rotulo":"Work","dias":[1],"ativo":true,"corrente":[{"a":"WALK","v":7}]},
                "desde":1700000000000,"volume":6,"tempos":{"volumeInicio":0.2,"volumeFim":0.7},"musica":"file:///sons/rock.mp3"}""",
        )
        val alarme = Alarme(3, 4, 50, "Work", setOf(1), corrente = listOf(Etapa(Atividade.WALK, 7)))
        assertEquals(EmAndamento(alarme, 1_700_000_000_000, "file:///sons/rock.mp3", 6, VolumeDaSubida(0.2f, 0.7f)), EmAndamento.deJson(foto))
    }

    @Test
    fun oProgressoDeHojeContinuaLegivel() {
        val gravado = JSONObject(
            """{"desde":1700000000000,"etapa":2,"olhadoMs":3000,"frasesFeitas":4,"conversadoMs":5000,"extras":6,"andadoMs":7000,
                "mortes":8,"prazoRestanteMs":9000,"mapa":"cidade"}""",
        )
        val esperado = Progresso(
            desde = 1_700_000_000_000, etapa = 2, olhadoMs = 3000, frasesFeitas = 4, conversadoMs = 5000, extras = 6, andadoMs = 7000,
            prazoRestanteMs = 9000, mortes = 8, mapa = "cidade",
        )
        assertEquals(esperado, Progresso.deJson(gravado))
    }
}
