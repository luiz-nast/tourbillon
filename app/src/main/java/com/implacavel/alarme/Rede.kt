// A rede que transforma uma foto em vetores (DINOv2-S int8, Apache-2.0, Meta; no ONNX Runtime, no aparelho) e o preparo dela,
// igual ao do Python em que o limiar foi medido (PIL bicúbico, média e desvio da ImageNet).
package com.implacavel.alarme

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** O lado da foto que a rede vê. */
const val LADO_DA_REDE = 224

private val MEDIA = floatArrayOf(0.485f, 0.456f, 0.406f)
private val DESVIO = floatArrayOf(0.229f, 0.224f, 0.225f)

object Rede {
    private var sessao: OrtSession? = null

    /** Carrega a rede (uma vez; fora da thread da tela). */
    @Synchronized
    fun abrir(ctx: Context): OrtSession = sessao ?: OrtEnvironment.getEnvironment()
        .createSession(ctx.assets.open("dinov2s_int8.onnx").use { it.readBytes() }, OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) })
        .also { sessao = it }

    /** Devolve a memória; sem travar a tela se uma foto ainda está sendo conferida. */
    fun soltar() = thread { synchronized(this) { sessao?.close(); sessao = null } }

    /** Um vetor (norma 1) por vista do quadrado [moldura]. Rede que não carrega ou não roda: lança. */
    @Synchronized
    fun vetores(ctx: Context, moldura: Bitmap): List<FloatArray> = VISTAS.map { vista ->
        val lado = (moldura.width * vista).roundToInt()
        val canto = ((moldura.width - lado) / 2f).roundToInt()
        vetor(abrir(ctx), preparar(pixels(Bitmap.createBitmap(moldura, canto, canto, lado, lado)), lado))
    }

    private fun vetor(sessao: OrtSession, entrada: FloatArray): FloatArray {
        val env = OrtEnvironment.getEnvironment()
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(entrada), longArrayOf(1, 3, LADO_DA_REDE.toLong(), LADO_DA_REDE.toLong())).use { tensor ->
            sessao.run(mapOf(sessao.inputNames.first() to tensor)).use { saida ->
                @Suppress("UNCHECKED_CAST")
                val cls = (saida[0].value as Array<Array<FloatArray>>)[0][0] // a linha 0 é o CLS
                val norma = sqrt(cls.fold(0f) { soma, x -> soma + x * x })
                FloatArray(cls.size) { cls[it] / norma }
            }
        }
    }

    fun pixels(foto: Bitmap) = IntArray(foto.width * foto.height).also { foto.getPixels(it, 0, foto.width, 0, 0, foto.width, foto.height) }
}

/** O quadrado ARGB de [lado] vira a entrada da rede: 3x224x224, reduzido como o PIL (bicúbico com antisserrilhado) e normalizado. */
fun preparar(pixels: IntArray, lado: Int): FloatArray {
    // os pesos de cada ponto de saída (os mesmos nas duas direções, que o quadrado é quadrado)
    val escala = lado.toDouble() / LADO_DA_REDE
    val largura = max(escala, 1.0)
    val inicios = IntArray(LADO_DA_REDE)
    val pesos = Array(LADO_DA_REDE) { x ->
        val centro = (x + 0.5) * escala
        val de = max(0, (centro - 2 * largura + 0.5).toInt())
        val ate = min(lado, (centro + 2 * largura + 0.5).toInt())
        inicios[x] = de
        val w = DoubleArray(ate - de) { cubica((de + it - centro + 0.5) / largura) }
        val soma = w.sum()
        DoubleArray(w.size) { w[it] / soma }
    }
    fun passar(x: Int, ponto: (Int) -> Int): Int {
        var soma = 0.0
        pesos[x].forEachIndexed { i, w -> soma += w * ponto(inicios[x] + i) }
        return (soma + 0.5).toInt().coerceIn(0, 255)
    }
    val saida = FloatArray(3 * LADO_DA_REDE * LADO_DA_REDE)
    for (c in 0..2) {
        val desvio = 16 - 8 * c
        val deitado = IntArray(lado * LADO_DA_REDE) { i -> passar(i % LADO_DA_REDE) { x -> pixels[i / LADO_DA_REDE * lado + x] shr desvio and 0xFF } }
        for (i in 0 until LADO_DA_REDE * LADO_DA_REDE) {
            val v = passar(i / LADO_DA_REDE) { y -> deitado[y * LADO_DA_REDE + i % LADO_DA_REDE] }
            saida[c * LADO_DA_REDE * LADO_DA_REDE + i] = (v / 255f - MEDIA[c]) / DESVIO[c]
        }
    }
    return saida
}

/** O núcleo bicúbico do PIL (a = -0,5). */
private fun cubica(t: Double): Double {
    val x = abs(t)
    return when {
        x < 1 -> (1.5 * x - 2.5) * x * x + 1
        x < 2 -> (((x - 5) * x + 8) * x - 4) * -0.5
        else -> 0.0
    }
}
