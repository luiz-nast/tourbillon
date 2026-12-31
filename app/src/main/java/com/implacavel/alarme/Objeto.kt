// O objeto da etapa Object, igual ao do Chiron (o mesmo JSON, a mesma regra e o mesmo limiar): sem Android. O que grava
// está em Objetos.kt, a rede em Rede.kt.
package com.implacavel.alarme

import org.json.JSONArray
import org.json.JSONObject

/** A semelhança (cosseno) a partir da qual a foto é do objeto. Medida no PC em fotos do dono; falta conferir no celular (a nota vai pro log). */
const val LIMIAR = 0.65f

/** A luminância média (0 a 255) abaixo da qual a foto é escura demais para conferir. */
private const val LUZ_MINIMA = 40

/** As vistas de cada foto: o quadrado da moldura inteiro e o meio dele. */
val VISTAS = listOf(1f, 0.75f, 0.55f)

/** O ensino: [LUGARES] lugares com [FOTOS_POR_LUGAR] em cada, até [MAXIMO_DE_LUGARES] se a validação pedir; ou um lugar só, com [FOTOS_NUM_LUGAR_SO]. */
const val LUGARES = 3
const val MAXIMO_DE_LUGARES = 5
const val FOTOS_POR_LUGAR = 2
const val FOTOS_NUM_LUGAR_SO = 4

/** Uma foto ensinada: o [lugar] em que foi tirada e um vetor por vista. */
class Foto(val lugar: Int, val vetores: List<FloatArray>)

/** Um objeto ensinado. [mudadoEm] e [apagado] (lápide) são para juntar com o Chiron. */
data class Objeto(val id: String, val nome: String, val mudadoEm: Long, val apagado: Boolean = false, val fotos: List<Foto> = emptyList())

/** A maior semelhança entre as vistas novas e as ensinadas em [fotos] (os vetores têm norma 1: o produto é o cosseno). */
fun parecido(fotos: List<Foto>, vistas: List<FloatArray>): Float =
    fotos.maxOfOrNull { f -> f.vetores.maxOf { v -> vistas.maxOf { n -> v.indices.fold(0f) { soma, i -> soma + v[i] * n[i] } } } } ?: 0f

/** A nota da foto basta para ser o objeto? */
fun reconhece(nota: Float) = nota >= LIMIAR

/** A validação do ensino: as fotos que as dos OUTROS lugares não reconhecem (num lugar só, as outras fotos). */
fun naoReconhecidas(fotos: List<Foto>): List<Int> {
    val umLugar = fotos.all { it.lugar == fotos[0].lugar }
    return fotos.indices.filter { i -> parecido(fotos.filterIndexed { j, f -> if (umLugar) j != i else f.lugar != fotos[i].lugar }, fotos[i].vetores).let { !reconhece(it) } }
}

fun objetosParaJson(objetos: List<Objeto>): String = JSONArray(
    objetos.map { o ->
        JSONObject().put("id", o.id).put("nome", o.nome).put("mudadoEm", o.mudadoEm).put("apagado", o.apagado).put(
            "fotos",
            JSONArray(o.fotos.map { f -> JSONObject().put("lugar", f.lugar).put("vetores", JSONArray(f.vetores.map { v -> JSONArray(v.map { it.toDouble() }) })) }),
        )
    },
).toString()

fun objetosDeJson(json: String): List<Objeto> = JSONArray(json).objetos().map { j ->
    val fotos = j.getJSONArray("fotos").objetos().map { f ->
        val vetores = f.getJSONArray("vetores")
        Foto(f.getInt("lugar"), List(vetores.length()) { i -> vetores.getJSONArray(i).let { v -> FloatArray(v.length()) { v.getDouble(it).toFloat() } } })
    }
    Objeto(j.getString("id"), j.getString("nome"), j.getLong("mudadoEm"), j.getBoolean("apagado"), fotos)
}

/** O que a junção com o outro app traz para cá: os [outros] que não temos ou que mudaram depois (a lápide também). */
fun novidades(meus: List<Objeto>, outros: List<Objeto>): List<Objeto> =
    outros.filter { o -> meus.none { it.id == o.id && it.mudadoEm >= o.mudadoEm } }

/** [pixels] ARGB: escura demais? */
fun escuro(pixels: IntArray): Boolean =
    pixels.sumOf { p -> (299L * (p shr 16 and 0xFF) + 587L * (p shr 8 and 0xFF) + 114L * (p and 0xFF)) / 1000 } < LUZ_MINIMA.toLong() * pixels.size

private fun JSONArray.objetos() = List(length()) { getJSONObject(it) }
