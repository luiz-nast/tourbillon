// A corrente de atividades: o despertador deixa de ser "câmera + frases" ou "conversa + caminhada" e passa a ser uma lista
// de etapas (câmera, objeto, frases, conversa, caminhada, jogo), cada uma com o seu valor. Aqui só o modelo, sem o Android (fora o
// JSON): a etapa e o JSON dela, a migração dos alarmes antigos, as metas, a duração e a regra de dois alarmes juntos.
// Testado em CorrenteTest.
package com.implacavel.alarme

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** O preparo de uma Walk nova, em minutos: o prazo pra se calçar e sair de casa, com as ondas. */
const val PREPARO_PADRAO = 5

/** O preparo vai até 1 h: nele o alarme não cobra nada. */
val FAIXA_DO_PREPARO = 1..60

/** O prazo pra sair da [etapa] Walk: o preparo dela, ou o curto do teste. */
fun prazoDeSair(etapa: Etapa, teste: Boolean): Long = if (teste) PRAZO_SAIR_TESTE_MS else minutos(etapa.preparo)

/** Olhos abertos acima disto contam como olhando na câmera única: a média do fácil (0.40) e do exigente (0.55) de antes. */
const val LIMIAR_OLHO_ABERTO_CAMERA = 0.475f

/** A troca da caminhada na chuva: o que cada opção pede. */
const val MORTES_NA_CHUVA = 300
const val CAMERA_NA_CHUVA_MIN = 30

/** Estimativa da duração: uma frase dita leva isto. */
const val MS_POR_FRASE = 15_000L

/** Estimativa da duração: um inimigo morto no jogo leva isto (o humano simulado no NORMAL, que só vê o bicho a meio surgir, fecha as 250 mortes em 6,1 min na média dos mapas, 1,5 s por morte, com o andar obrigatório entre bandos; o humano andarilho, 6,9 min; o piloto lento, 9,7 min; o dono, mais devagar, pode levar o dobro). */
const val MS_POR_MORTE = 1_500L

private const val CAMERA_TESTE_MS = 30_000L
private const val FRASES_TESTE = 2L

/** A corrente do botão de teste de quem ainda não montou a sua: uma de cada. */
val CORRENTE_DO_TESTE_PADRAO = listOf(Atividade.CAMERA, Atividade.REPEAT, Atividade.TALK, Atividade.WALK).map { Etapa(it, it.padrao) }

/** O que cada etapa pede: [padrao] e [rotulo] (a interface é em inglês). O valor é minutos, frases ou mortes ([unidade]). */
enum class Atividade(val padrao: Int, val rotulo: String, val unidade: String) {
    CAMERA(20, "Camera", "min"),
    PHOTO(1, "Object", "photo"),
    REPEAT(10, "Repeat", "phrases"),
    TALK(8, "Talk", "min"),
    WALK(8, "Walk", "min"),
    GAME(250, "Game", "kills"),
}

/** A faixa do valor de qualquer etapa: sem teto baixo, 1000 frases vale. */
val FAIXA_DA_ETAPA = 1..9999

/** Uma etapa da corrente: a [atividade] e o [valor] dela, sempre dentro de [FAIXA_DA_ETAPA]. O [preparo] (min, [FAIXA_DO_PREPARO]) só vale na Walk; o [objeto] (o id dele), na etapa Object. */
data class Etapa(val atividade: Atividade, val valor: Int, val preparo: Int = PREPARO_PADRAO, val objeto: String = "") {
    fun paraJson(): JSONObject = JSONObject().put("a", atividade.name).put("v", valor).apply {
        if (atividade == Atividade.WALK) put("p", preparo)
        if (atividade == Atividade.PHOTO) put("o", objeto)
    }

    /** "Camera 20 min", como nas listas; a Object (PHOTO no que se grava) não tem número. */
    fun emTexto() = if (atividade == Atividade.PHOTO) atividade.rotulo else "${atividade.rotulo} $valor ${if (valor == 1) atividade.unidade.removeSuffix("s") else atividade.unidade}"

    companion object {
        /** De um JSON gravado; nome desconhecido dá null (a etapa é ignorada) e valor fora da faixa é ajustado. */
        fun deJson(o: JSONObject): Etapa? {
            val atividade = Atividade.entries.firstOrNull { it.name == o.optString("a") } ?: return null
            return Etapa(atividade, o.optInt("v", atividade.padrao).coerceIn(FAIXA_DA_ETAPA), o.optInt("p", PREPARO_PADRAO).coerceIn(FAIXA_DO_PREPARO), o.optString("o"))
        }
    }
}

/** A etapa Object desiste com tantas recusas ou tanto tempo na etapa: o alarme nunca fica preso num objeto. */
const val RECUSAS_DO_OBJETO = 5
const val PRAZO_DO_OBJETO_MS = 3 * 60_000L

/** O que toma o lugar da etapa Object que desistiu, quebrou ou perdeu o objeto. */
val NO_LUGAR_DO_OBJETO = Etapa(Atividade.REPEAT, 30)

fun desisteDoObjeto(recusas: Int, naEtapaMs: Long) = recusas >= RECUSAS_DO_OBJETO || naEtapaMs >= PRAZO_DO_OBJETO_MS

/** Estimativa da duração: achar o objeto e acertar a foto leva isto. */
const val MS_DO_OBJETO = 60_000L

/** A Walk de [valor] min que toma o lugar da etapa [indice] (a Talk sem a IA, o Game que caiu): o preparo é o da Walk seguinte, que não terá outro. */
fun walkNoLugar(corrente: List<Etapa>, indice: Int, valor: Int) =
    Etapa(Atividade.WALK, valor, corrente.getOrNull(indice + 1)?.takeIf { it.atividade == Atividade.WALK }?.preparo ?: PREPARO_PADRAO)

fun List<Etapa>.paraJson(): JSONArray = JSONArray(map { it.paraJson() })

/** A corrente de um JSONArray gravado, sem as etapas que não se entendem. */
fun correnteDeJson(a: JSONArray?): List<Etapa> =
    if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Etapa::deJson) }

/** O lembrete de remédio de um alarme antigo: não vira corrente, a tela avisa o dono. */
data class AvisoDeRemedio(val hora: Int, val minuto: Int, val dias: Set<Int>, val rotulo: String) {
    fun paraJson(): JSONObject = JSONObject().put("hora", hora).put("minuto", minuto).put("dias", JSONArray(dias.sorted())).put("rotulo", rotulo)

    companion object {
        fun deJson(o: JSONObject) = AvisoDeRemedio(o.getInt("hora"), o.getInt("minuto"), diasDeJson(o.optJSONArray("dias")), o.optString("rotulo"))
    }
}

/** Os dias gravados num JSON (DayOfWeek.value, 1 = segunda … 7 = domingo); sem eles, nenhum. Fora da faixa fica de fora: [Alarme.proximoDisparo] o procuraria pra sempre. */
fun diasDeJson(a: JSONArray?): Set<Int> = if (a == null) emptySet() else (0 until a.length()).map { a.getInt(it) }.filter { it in 1..7 }.toSet()

/** O que sobra de um alarme antigo: a [corrente] nova, ou (corrente vazia) o [aviso] de remédio. */
data class Migrado(val corrente: List<Etapa>, val aviso: AvisoDeRemedio? = null)

/**
 * Migra o [alarme] antigo (JSON com missao, remedio, caminhada) pros [tempos] antigos gravados (as chaves de antes dos
 * ajustes, como as prefs as guardavam; null = os de começo). Só aqui as chaves antigas são lidas. Sem missão é remédio.
 */
fun migrar(alarme: JSONObject, tempos: JSONObject?): Migrado {
    if (!alarme.optBoolean("missao", true)) {
        return Migrado(emptyList(), AvisoDeRemedio(alarme.optInt("hora"), alarme.optInt("minuto"), diasDeJson(alarme.optJSONArray("dias")), alarme.optString("rotulo")))
    }
    fun antigo(chave: String, padrao: Int) = (tempos?.optInt(chave, padrao) ?: padrao).coerceIn(FAIXA_DA_ETAPA)
    val corrente = if (alarme.optBoolean("caminhada", false)) {
        listOf(Etapa(Atividade.TALK, antigo("conversaMin", 10)), Etapa(Atividade.WALK, antigo("caminhadaMin", 10)))
    } else {
        listOfNotNull(
            Etapa(Atividade.CAMERA, antigo("cameraFacilMin", 20)),
            (tempos?.optInt("frases", 5) ?: 5).takeIf { it > 0 }?.let { Etapa(Atividade.REPEAT, it.coerceIn(FAIXA_DA_ETAPA)) },
            Etapa(Atividade.CAMERA, antigo("cameraDificilMin", 20)),
        )
    }
    return Migrado(corrente)
}

/** O que a [etapa] pede: ms em CAMERA/TALK/WALK, contagem em REPEAT/GAME. No [teste], valores curtos fixos (menos o Game, que vale o que o dono pôs). */
fun meta(etapa: Etapa, teste: Boolean): Long = when (etapa.atividade) {
    Atividade.CAMERA -> if (teste) CAMERA_TESTE_MS else minutos(etapa.valor)
    Atividade.REPEAT -> if (teste) FRASES_TESTE else etapa.valor.toLong()
    Atividade.TALK -> if (teste) CONVERSA_TESTE_MS else minutos(etapa.valor)
    Atividade.WALK -> if (teste) CAMINHADA_TESTE_MS else minutos(etapa.valor)
    Atividade.PHOTO -> 1L
    Atividade.GAME -> etapa.valor.toLong() // no teste também: o dono joga de verdade, o "Cancel test" encerra
}

/** As etapas que podem tomar o lugar da Walk na chuva; a Camera só com a permissão dela ([camera]), pra troca nunca prender. */
fun trocasDaChuva(camera: Boolean): List<Etapa> =
    listOfNotNull(Etapa(Atividade.GAME, MORTES_NA_CHUVA), Etapa(Atividade.CAMERA, CAMERA_NA_CHUVA_MIN).takeIf { camera })

/** O que entra no lugar do Game que quebrou: na chuva a Camera (se liberada); senão uma Walk de tempo parecido com as [mortes] que faltavam. */
fun noLugarDoJogo(corrente: List<Etapa>, indice: Int, chuva: Boolean, camera: Boolean, mortes: Long): Etapa =
    trocasDaChuva(camera).firstOrNull { chuva && it.atividade == Atividade.CAMERA }
        ?: walkNoLugar(corrente, indice, ((mortes.coerceAtLeast(1) * MS_POR_MORTE + 59_999) / 60_000).toInt())

/** Duração estimada da corrente inteira, em ms (a caminhada leva também o preparo, um só pras Walks seguidas: ele já saiu de casa). */
fun duracaoEstimadaMs(etapas: List<Etapa>): Long = etapas.withIndex().sumOf { (i, etapa) ->
    when (etapa.atividade) {
        Atividade.CAMERA, Atividade.TALK -> minutos(etapa.valor)
        Atividade.WALK -> minutos(etapa.valor) + if (etapas.getOrNull(i - 1)?.atividade == Atividade.WALK) 0L else minutos(etapa.preparo)
        Atividade.PHOTO -> MS_DO_OBJETO
        Atividade.REPEAT -> etapa.valor * MS_POR_FRASE
        Atividade.GAME -> etapa.valor * MS_POR_MORTE
    }
}

/**
 * As frases da etapa [indice] da [corrente] (uma Repeat): as que as Repeat de antes não pegaram, em sequência, do sorteio do [dia].
 * [teste] pede o tanto curto do teste.
 */
fun frasesDaEtapa(corrente: List<Etapa>, indice: Int, teste: Boolean, dia: LocalDate): List<String> {
    val antes = corrente.take(indice).filter { it.atividade == Atividade.REPEAT }.sumOf { meta(it, teste).toInt() }
    return frasesDoDia(dia, antes + meta(corrente[indice], teste).toInt()).drop(antes)
}

/** Dois alarmes juntos: troca pra [outra] (do começo) só se ela pede mais que o [restanteAtualMs]; empate fica a atual. */
fun deveTrocar(restanteAtualMs: Long, outra: List<Etapa>): Boolean = duracaoEstimadaMs(outra) > restanteAtualMs
