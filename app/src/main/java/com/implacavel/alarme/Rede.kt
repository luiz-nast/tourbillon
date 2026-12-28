// A rede que transforma uma foto num vetor (MobileNetV3-Small do MediaPipe image embedder, no LiteRT, no aparelho).
package com.implacavel.alarme

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/** O lado da foto que a rede vê. */
const val LADO_DA_REDE = 224

object Rede {
    private var rede: Interpreter? = null

    private fun abrir(ctx: Context) = rede ?: ctx.assets.openFd("mnv3_small.tflite").use { fd ->
        Interpreter(fd.createInputStream().channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength))
    }.also { rede = it }

    /** O vetor (norma 1) do recorte [foto], de [LADO_DA_REDE] de lado. Rede que não carrega ou não roda: lança. */
    @Synchronized
    fun vetor(ctx: Context, foto: Bitmap): FloatArray {
        val rede = abrir(ctx)
        val pixels = pixels(foto)
        val entrada = ByteBuffer.allocateDirect(pixels.size * 3 * 4).order(ByteOrder.nativeOrder())
        for (p in pixels) for (desvio in intArrayOf(16, 8, 0)) entrada.putFloat((p shr desvio and 0xFF) / 255f)
        val saida = Array(1) { FloatArray(rede.getOutputTensor(0).numElements()) }
        rede.run(entrada.apply { rewind() }, saida)
        val norma = sqrt(saida[0].fold(0f) { soma, x -> soma + x * x })
        return FloatArray(saida[0].size) { saida[0][it] / norma }
    }

    fun pixels(foto: Bitmap) = IntArray(foto.width * foto.height).also { foto.getPixels(it, 0, foto.width, 0, 0, foto.width, foto.height) }
}
