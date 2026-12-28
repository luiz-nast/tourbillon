// O objeto da etapa Photo, igual ao do Chiron (o mesmo JSON e o mesmo limiar): sem Android. O que grava está em
// Objetos.kt, a rede em Rede.kt.
package com.implacavel.alarme

import org.json.JSONArray
import org.json.JSONObject

/** A semelhança (cosseno) a partir da qual a foto é do objeto. Medida no PC (CORe50); falta calibrar no celular. */
const val LIMIAR = 0.59f

/** A luminância média (0 a 255) abaixo da qual a foto é escura demais para conferir. */
private const val LUZ_MINIMA = 40

const val MINIMO_DE_FOTOS = 3
const val MAXIMO_DE_FOTOS = 7

/** Um objeto ensinado: um vetor por foto. [mudadoEm] e [apagado] (lápide) servem para juntar com o Chiron. */
data class Objeto(val id: String, val nome: String, val mudadoEm: Long, val apagado: Boolean = false, val vetores: List<FloatArray> = emptyList()) {
    /** A foto de [vetor] contra a mais parecida das ensinadas (os vetores têm norma 1: o produto é o cosseno). */
    fun parecido(vetor: FloatArray): Float = vetores.maxOfOrNull { v -> v.indices.fold(0f) { soma, i -> soma + v[i] * vetor[i] } } ?: 0f
}

fun objetosParaJson(objetos: List<Objeto>): String = JSONArray(
    objetos.map { o ->
        JSONObject().put("id", o.id).put("nome", o.nome).put("mudadoEm", o.mudadoEm).put("apagado", o.apagado)
            .put("vetores", JSONArray(o.vetores.map { v -> JSONArray(v.map { it.toDouble() }) }))
    },
).toString()

fun objetosDeJson(json: String): List<Objeto> = JSONArray(json).let { a ->
    List(a.length()) { n ->
        val j = a.getJSONObject(n)
        val vetores = j.getJSONArray("vetores")
        Objeto(
            j.getString("id"), j.getString("nome"), j.getLong("mudadoEm"), j.getBoolean("apagado"),
            List(vetores.length()) { i -> vetores.getJSONArray(i).let { v -> FloatArray(v.length()) { v.getDouble(it).toFloat() } } },
        )
    }
}

/** O que a junção com o outro app traz para cá: os [outros] que não temos ou que mudaram depois (a lápide também). */
fun novidades(meus: List<Objeto>, outros: List<Objeto>): List<Objeto> =
    outros.filter { o -> meus.none { it.id == o.id && it.mudadoEm >= o.mudadoEm } }

/** [pixels] ARGB: escura demais? */
fun escuro(pixels: IntArray): Boolean =
    pixels.sumOf { p -> (299L * (p shr 16 and 0xFF) + 587L * (p shr 8 and 0xFF) + 114L * (p and 0xFF)) / 1000 } < LUZ_MINIMA.toLong() * pixels.size
