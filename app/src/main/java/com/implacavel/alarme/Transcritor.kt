// O ouvido local da Talk: o Parakeet TDT 0.6b v3 (NVIDIA, CC-BY-4.0) pelo sherpa-onnx, sem internet. Escreve inglês e
// português no mesmo modelo, a vez inteira de uma vez, na pausa. Os arquivos (671 MB) não vão no APK: ficam na pasta
// do app, copiados pelo cabo (README, "How to build and install"). Sem eles, a conversa usa só o reconhecedor do Google.
package com.implacavel.alarme

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

/** Os arquivos do modelo na pasta do app, com o tamanho exato de cada um. */
private val ARQUIVOS_DO_OUVIDO = mapOf(
    "parakeet-encoder.int8.onnx" to 653_312_901L,
    "parakeet-decoder.int8.onnx" to 11_845_274L,
    "parakeet-joiner.int8.onnx" to 6_355_277L,
    "parakeet-tokens.txt" to 93_939L,
)

/** O que ele ocupa carregado (medido no S24 FE: 1179 MB de PSS, e a memória livre caiu 1014 MB). */
private const val MEMORIA_DO_OUVIDO = 1_200L * 1024 * 1024

/** Morte com o ouvido aberto pode não ter sido ele (bateria, atualização): passado isso, tenta de novo. */
private const val BLOQUEIO_DO_OUVIDO_MS = 20 * 60 * 60 * 1000L

fun ouvidoBloqueado(abertoEm: Long, agora: Long): Boolean = agora - abertoEm in 0 until BLOQUEIO_DO_OUVIDO_MS

/** Só abre se, com ele, ainda sobrar o que o Gemma pede pra carregar: a Talk nunca vira Walk por causa dele. */
fun ouvidoCabe(livre: Long): Boolean = livre - MEMORIA_DO_OUVIDO >= MEMORIA_MINIMA

/** As respostas de uma palavra em que o Parakeet erra ("Sim" saiu "See.") e o Google acerta. */
private val PALAVRAS_CURTAS = setOf("yes", "no", "stop", "sim", "nao")

/** O texto da vez que vai pra conversa: o [local], salvo se não veio ou se o [google] ouviu uma resposta curta conhecida. */
fun textoDaConversa(google: String, local: String?): String = when {
    local.isNullOrBlank() -> google
    semAcento(google).filter(Char::isLetter) in PALAVRAS_CURTAS && quantasPalavras(local) <= 2 -> google
    else -> local
}

/** As [amostras] em ponto flutuante, com o pico em 0,9: a voz de quem acabou de acordar é baixa. */
fun normalizadas(amostras: ShortArray): FloatArray {
    val pico = amostras.maxOfOrNull { abs(it.toInt()) }?.coerceAtLeast(1) ?: 1
    return FloatArray(amostras.size) { amostras[it] * 0.9f / pico }
}

/** Um reconhecedor só, criado uma vez, num fio próprio. Os avisos chegam na thread principal. */
object Transcritor {
    private val trabalho = Executors.newSingleThreadExecutor { Thread(it, "ouvido").apply { isDaemon = true } }
    private val handler = Handler(Looper.getMainLooper())
    private var reconhecedor: OfflineRecognizer? = null // só no [trabalho]

    private fun pasta(ctx: Context) = ctx.getExternalFilesDir(null)

    fun presente(ctx: Context): Boolean = "arm64-v8a" in Build.SUPPORTED_64_BIT_ABIS &&
        ARQUIVOS_DO_OUVIDO.all { (nome, tamanho) -> File(pasta(ctx), nome).length() == tamanho }

    /**
     * Carrega, se os arquivos estão lá e a memória dá ([ouvidoCabe]). Fica marcado em uso até o [soltar]: se o app morrer
     * com ele aberto, fica fechado por [BLOQUEIO_DO_OUVIDO_MS] (o teste pelo cabo desmarca).
     */
    fun preparar(ctx: Context) {
        val app = ctx.applicationContext
        trabalho.execute {
            if (reconhecedor != null || !presente(app)) return@execute
            val livre = ModeloLocal.memoriaLivre(app)
            val bloqueado = ouvidoBloqueado(Ajustes.ouvidoAbertoEm, System.currentTimeMillis())
            if (bloqueado || !ouvidoCabe(livre)) {
                val motivo = if (bloqueado) "o app morreu com ele aberto" else "memória livre ${livre shr 20} MB"
                Log.i(TAG, "Ouvido: não abre ($motivo)")
                return@execute
            }
            Ajustes.ouvidoAbertoEm = System.currentTimeMillis()
            runCatching {
                val de = { nome: String -> File(pasta(app), nome).path }
                val inicio = SystemClock.elapsedRealtime()
                reconhecedor = OfflineRecognizer(
                    null,
                    OfflineRecognizerConfig(
                        modelConfig = OfflineModelConfig(
                            transducer = OfflineTransducerModelConfig(
                                encoder = de("parakeet-encoder.int8.onnx"),
                                decoder = de("parakeet-decoder.int8.onnx"),
                                joiner = de("parakeet-joiner.int8.onnx"),
                            ),
                            tokens = de("parakeet-tokens.txt"),
                            modelType = "nemo_transducer",
                            numThreads = 4,
                        ),
                    ),
                )
                Log.i(TAG, "Ouvido: carregado em ${SystemClock.elapsedRealtime() - inicio} ms, memória livre ${ModeloLocal.memoriaLivre(app) shr 20} MB")
            }.onFailure {
                Ajustes.ouvidoAbertoEm = 0
                Log.w(TAG, "Ouvido: não carregou (${it.javaClass.simpleName}: ${it.message?.take(120)})")
            }
        }
    }

    /** O texto das [amostras] (16 kHz), ou null sem o reconhecedor ou com falha. Se já não [valeAinda], nem decodifica. */
    fun transcrever(amostras: ShortArray, valeAinda: () -> Boolean = { true }, pronto: (String?) -> Unit) {
        trabalho.execute {
            if (!valeAinda()) return@execute
            val r = reconhecedor
            val inicio = SystemClock.elapsedRealtime()
            val texto = r?.let {
                runCatching {
                    val fluxo = r.createStream()
                    try {
                        fluxo.acceptWaveform(normalizadas(amostras), 16_000)
                        r.decode(fluxo)
                        r.getResult(fluxo).text.trim()
                    } finally {
                        fluxo.release()
                    }
                }.getOrNull()
            }
            if (r != null) Log.i(TAG, "Ouvido: ${amostras.size / 16} ms de som em ${SystemClock.elapsedRealtime() - inicio} ms, ${texto?.length} letras")
            handler.post { pronto(texto) }
        }
    }

    fun soltar() {
        trabalho.execute {
            val r = reconhecedor ?: return@execute
            r.release()
            reconhecedor = null
            Ajustes.ouvidoAbertoEm = 0
        }
    }
}
