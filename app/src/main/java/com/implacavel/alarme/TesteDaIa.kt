// Teste da IA do celular sem som e sem tela: carrega o modelo, conversa umas falas de mentira (pra ver se ela conta
// coisas, fica no assunto, usa as anotações e pede a busca na internet quando ele pergunta um fato), anota a conversa
// como no fim de uma manhã, e escreve no log as respostas, o tempo de carregar, o tempo até a primeira palavra, a
// velocidade, a memória e o calor. Só dá pra chamar pelo cabo (o adb tem a permissão DUMP, que nenhum app comum tem):
//   adb shell am broadcast -n com.implacavel.alarme/.TesteDaIa [um dos modos abaixo]
//   adb logcat -s Implacavel
// (nada)                       o teste na GPU, como a manhã de verdade
// --ez gpu false               o teste na CPU, que lê a instrução em ~20 s
// --ei tokens 4096             o teste com outro tamanho de conversa (junta com o de cima)
// --ez ouvido true             o teste com o [Transcritor] carregado junto do Gemma, como na Talk: escreve no log a
//                              memória e o tempo por arquivo ouvido-*.wav (16 kHz) da pasta do app, nunca o texto;
//                              também desfaz o "o app morreu com ele aberto"
// --es modelo cpu|gpu          sem teste: o modelo compartilhado só na CPU (vence em 1 h ou com o processo), ou de volta à GPU
// --es modo CAMINHADA|CAMERA|CONVERSA --ei segundos 120   sem teste: o Mistral vê essa etapa da manhã, sem alarme
// Com um alarme tocando, não roda, e um alarme que começa no meio dele fica sem a IA ([ModeloLocal.emTeste]): o
// modelo do alarme e o do teste não cabem juntos na memória.
package com.implacavel.alarme

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Depois disso, o teste não começa outra fala: o Android dá uns 60 s pra um aviso de fundo terminar. */
private const val TESTE_MAX_MS = 55_000L

/** O mesmo na CPU, onde uma fala sozinha passa de 5 s. */
private const val TESTE_MAX_NA_CPU_MS = 45_000L

/** Depois disso, o teste não começa as anotações (elas levam uns 10 s). */
private const val ANOTAR_ATE_MS = 42_000L

private val MANCHETES_DE_TESTE = listOf(
    "Preço do café sobe 30% no ano e pesa no bolso do brasileiro - g1",
    "Dólar fecha em queda e Bolsa sobe com expectativa de corte de juros - Folha",
    "Frente fria derruba temperaturas em São Paulo nesta semana - CNN Brasil",
    "Seleção brasileira vence o Chile e garante vaga na final - ge",
    "Nova linha de metrô em São Paulo começa a operar em fase de testes - Estadão",
)

/** Anotações da conversa de ontem, como as que a IA guarda ([Ajustes.memoriaDaIa]): a abertura deve retomar isto. */
private const val MEMORIA_DE_TESTE = "Wants to learn electronics, thinking about buying an Arduino kit (Oct 17)\nWorks with software, goes to the gym after work (Oct 17)"

// Respostas de quem acabou de acordar: a retomada do assunto das anotações, uma pergunta de fato (ela deve pedir a
// busca), uma curta (o assunto morreu: aí ela pode trocar) e o pedido de dormir
private val FALAS_DE_TESTE = listOf(
    pedidoDeAbertura(MANCHETES_DE_TESTE, MEMORIA_DE_TESTE),
    "Yes! I bought the Arduino kit yesterday, but I don't know where to start.",
    "Who invented the transistor?",
    "Hmm, I don't know, whatever.", // enrolou: a IA tem que julgar [VAGUE] e perguntar de novo
    "Can I sleep five more minutes?",
)

@OptIn(ExperimentalApi::class) // a medição de velocidade (ExperimentalFlags.enableBenchmark)
class TesteDaIa : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Ajustes.emAndamento != null || ModeloLocal.emTeste) {
            Log.w(TAG, "IA teste: tem alarme tocando (ou outro teste), o teste não roda")
            return
        }
        intent.getStringExtra("modelo")?.let { backend ->
            ModeloLocal.forcarCpu(backend == "cpu")
            Log.i(TAG, "IA teste: o modelo compartilhado ${if (backend == "cpu") "só na CPU" else "tenta a GPU"} a partir da próxima pergunta")
            return
        }
        intent.getStringExtra("modo")?.let { etapa ->
            val segundos = intent.getIntExtra("segundos", 120).coerceIn(1, 600) // esquecida, some em 10 min
            FonteDoModo.fingido = etapa to System.currentTimeMillis() + segundos * 1000L
            Log.i(TAG, "IA teste: etapa da manhã fingida: $etapa por $segundos s")
            return
        }
        val arquivo = ModeloLocal.arquivo(ctx)
        if (arquivo?.length() != TAMANHO_DO_MODELO) {
            Log.w(TAG, "IA teste: modelo não está no celular (${arquivo?.path}, ${arquivo?.length()} bytes)")
            return
        }
        ModeloLocal.emTeste = true
        val ouvido = intent.getBooleanExtra("ouvido", false)
        val inicio = SystemClock.elapsedRealtime() // o prazo do Android conta daqui, com a espera do modelo compartilhado
        val fim = goAsync()
        thread(name = "teste-da-ia") {
            try {
                ModeloLocal.liberar().get(15, TimeUnit.SECONDS) // o compartilhado (o do Chiron) e o do teste não cabem juntos
                if (Ajustes.emAndamento != null) {
                    Log.w(TAG, "IA teste: um alarme começou, o teste não roda")
                    return@thread
                }
                if (ouvido) {
                    Ajustes.ouvidoEmUso = false
                    Transcritor.preparar(ctx)
                    medirOuvido(ctx) // espera a carga: o ouvido abre antes do Gemma, como na música do alarme
                }
                testar(ctx.applicationContext, arquivo.path, intent.getIntExtra("tokens", CONTEXTO_TOKENS), intent.getBooleanExtra("gpu", true), inicio, ouvido)
            } catch (e: Throwable) {
                Log.w(TAG, "IA teste: falhou (${e.javaClass.simpleName}: ${e.message?.take(160)})")
            } finally {
                ExperimentalFlags.enableBenchmark = false // vale pro processo inteiro: não pode ir junto pro modelo de um alarme depois
                ModeloLocal.emTeste = false
                if (ouvido) Transcritor.soltar()
                fim.finish()
            }
        }
    }

    private fun testar(ctx: Context, caminho: String, tokens: Int, gpu: Boolean, inicio: Long, ouvido: Boolean) {
        val maxMs = if (gpu) TESTE_MAX_MS else TESTE_MAX_NA_CPU_MS
        val antesDeCarregar = SystemClock.elapsedRealtime()
        Log.i(TAG, "IA teste: começando com $tokens tokens na ${if (gpu) "GPU" else "CPU"} (memória livre ${ModeloLocal.memoriaLivre(ctx) / (1024 * 1024)} MB, calor ${calor(ctx)})")
        ExperimentalFlags.enableBenchmark = true
        Engine(EngineConfig(modelPath = caminho, backend = if (gpu) Backend.GPU() else Backend.CPU(), maxNumTokens = tokens, cacheDir = ctx.cacheDir.path)).use { engine ->
            engine.initialize()
            Log.i(TAG, "IA teste: modelo carregado em ${SystemClock.elapsedRealtime() - antesDeCarregar} ms (memória do app ${memoriaDoAppMb(ctx)} MB)")
            // Do tamanho de uma manhã de verdade: 5 manchetes (inventadas, do jeito do Google Notícias), as metas cheias, o
            // que ele contou de si e as anotações de uma manhã de antes
            val manchetes = MANCHETES_DE_TESTE.take(MANCHETES_MAX)
            val metas = "Correr 5 km, estudar inglês e terminar o relatório do trabalho. ".repeat(20).take(METAS_MAX_LETRAS)
            val instrucao = instrucaoDoTreinador(manchetes, metas, LocalTime.now(), sobreEle = "I'm Brazilian, 30, I like building things.", memoria = MEMORIA_DE_TESTE)
            val antesDaInstrucao = SystemClock.elapsedRealtime()
            val transcricao = mutableListOf<Turno>()
            ModeloLocal.conversaDaManha(engine, instrucao).use { conversa ->
                Log.i(TAG, "IA teste: instrução lida em ${SystemClock.elapsedRealtime() - antesDaInstrucao} ms (${conversa.getTokenCount()} tokens)")
                var buscas = 0
                for (fala in FALAS_DE_TESTE) {
                    if (SystemClock.elapsedRealtime() - inicio > maxMs) {
                        Log.w(TAG, "IA teste: passou de ${maxMs / 1000} s, parando")
                        return
                    }
                    if (Ajustes.emAndamento != null) {
                        Log.w(TAG, "IA teste: um alarme começou, parando")
                        return
                    }
                    if (!fala.startsWith("[")) transcricao += Turno(daIa = false, texto = fala)
                    val antes = SystemClock.elapsedRealtime()
                    val troca = ModeloLocal.trocar(conversa, fala, podeBuscar = buscas < BUSCAS_MAX) { consulta ->
                        buscas++
                        Log.i(TAG, "IA teste: a IA pediu busca: \"$consulta\" (${SystemClock.elapsedRealtime() - antes} ms depois da fala)")
                    }
                    val b = conversa.getBenchmarkInfo()
                    val (veredito, corpo) = vereditoDaFala(troca.fala)
                    val limpa = limparFala(corpo)
                    transcricao += Turno(daIa = true, texto = limpa)
                    Log.i(
                        TAG,
                        "IA teste: resposta em ${SystemClock.elapsedRealtime() - antes} ms${if (troca.buscou != null) " (com busca)" else ""} " +
                            "(1ª palavra ${"%.1f".format(b.timeToFirstTokenInSecond)} s, leu ${b.lastPrefillTokenCount} a ${b.lastPrefillTokensPerSecond.toInt()}/s, " +
                            "escreveu ${b.lastDecodeTokenCount} a ${"%.1f".format(b.lastDecodeTokensPerSecond)}/s, ${conversa.getTokenCount()} tokens na conversa, " +
                            "${limpa.split(" ").size} palavras, segura=${respostaSegura(limpa)})",
                    )
                    Log.i(TAG, "IA teste: [${veredito.name}] \"${limpa.take(400)}\"")
                }
                Log.i(TAG, "IA teste: memória do app depois da conversa ${memoriaDoAppMb(ctx)} MB, livre ${ModeloLocal.memoriaLivre(ctx) shr 20} MB")
                if (ouvido) medirOuvido(ctx) // de novo, com os dois carregados
            }
            // As anotações do fim da conversa, como o alarme faz ([ModeloLocal.anotar])
            if (SystemClock.elapsedRealtime() - inicio < ANOTAR_ATE_MS) {
                val antes = SystemClock.elapsedRealtime()
                val notas = ModeloLocal.anotarCom(engine, transcricao, LocalDate.now())
                Log.i(TAG, "IA teste: anotações em ${SystemClock.elapsedRealtime() - antes} ms (${notas.lines().size} linhas):")
                notas.lines().forEach { Log.i(TAG, "IA teste:   $it") }
            } else {
                Log.w(TAG, "IA teste: sem tempo pras anotações")
            }
        }
        Log.i(TAG, "IA teste: fim em ${SystemClock.elapsedRealtime() - inicio} ms (calor ${calor(ctx)})")
    }

    /** Passa cada ouvido-*.wav pelo [Transcritor] (sem nenhum, 5 s de silêncio): os tempos saem no log dele. */
    private fun medirOuvido(ctx: Context) {
        val sons = ctx.getExternalFilesDir(null)?.listFiles { f -> f.name.startsWith("ouvido-") && f.name.endsWith(".wav") }
            ?.mapNotNull { lerPcm16(it)?.first }.orEmpty().ifEmpty { listOf(ShortArray(5 * 16_000)) }
        val fim = CountDownLatch(sons.size)
        sons.forEach { som -> Transcritor.transcrever(som) { fim.countDown() } }
        // O aviso vem na thread principal, livre: o aviso do cabo já voltou (goAsync)
        fim.await(15, TimeUnit.SECONDS)
        Log.i(TAG, "IA teste: ouvido com ${sons.size} som(ns), memória do app ${memoriaDoAppMb(ctx)} MB, livre ${ModeloLocal.memoriaLivre(ctx) shr 20} MB")
    }

    private fun memoriaDoAppMb(ctx: Context): Int =
        ctx.getSystemService(ActivityManager::class.java).getProcessMemoryInfo(intArrayOf(Process.myPid())).first().totalPss / 1024

    /** O estado térmico do Android (0 = frio ... 6 = desligando), do Android 10 em diante. */
    private fun calor(ctx: Context): String =
        if (Build.VERSION.SDK_INT >= 29) "${ctx.getSystemService(PowerManager::class.java).currentThermalStatus}" else "?"
}
