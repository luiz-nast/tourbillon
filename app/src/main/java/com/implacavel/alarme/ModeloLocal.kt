// A IA da conversa no próprio celular: o Gemma 4 E2B (Google, licença Apache 2.0) rodando na GPU pelo
// LiteRT-LM, sem internet. O arquivo do modelo (2,6 GB) não vai no APK: fica na pasta do app no celular
// (Android/data/com.implacavel.alarme/files/), copiado uma vez pelo cabo (adb push). Direto nela, sem subpasta: uma
// subpasta criada pelo cabo fica do usuário do adb, e o app não entra. Carregar leva uns segundos e
// uns 1,5 GB de memória, então o serviço começa a carregar assim que o alarme toca ([preparar]) e tira da memória
// no fim da conversa ([liberar]). Tudo do modelo roda numa thread só, a dele; as respostas chegam na principal.
package com.implacavel.alarme

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** O modelo: o arquivo do Hugging Face (litert-community/gemma-4-E2B-it-litert-lm), com o tamanho exato dele. */
const val ARQUIVO_DO_MODELO = "gemma-4-E2B-it.litertlm"
const val TAMANHO_DO_MODELO = 2_588_147_712L

/** Quanto dura a volta à CPU: o processo vive dias, e uma falha da GPU pode ser passageira (ou o "cpu" do cabo, esquecido). */
private const val SO_CPU_MS = 3_600_000L

/** Memória livre pra carregar o modelo com folga (carregado, o app fica com ~520 MB: medido no S24 FE) sem o Android matar o app. */
const val MEMORIA_MINIMA = 1_500L * 1024 * 1024

/**
 * Quanto de conversa (instrução, falas e respostas, em tokens) cabe: a instrução (~1000, com as anotações e o que o
 * dono contou de si) e umas 25 trocas de ~100 tokens (uma busca gasta uns 250), os 10 min de conversa pura e quase
 * todo o extra. Medido no S24 FE: com 6144 ou 8192, ler a instrução e responder fica ~40% mais lento (a primeira fala
 * demora o dobro), sem mudar a memória. Cheia, a IA para de responder: faltando [FOLGA_DO_CONTEXTO], a conversa recomeça
 * limpa, com as últimas falas no pedido seguinte ([pedidoDeRecomeco]).
 */
const val CONTEXTO_TOKENS = 4096

/** O que precisa sobrar do contexto pra próxima troca caber: uma com busca gasta uns 510 tokens. */
private const val FOLGA_DO_CONTEXTO = 700

/** Quantas trocas (a fala dele e a resposta) a conversa que recomeça leva da anterior. */
private const val TROCAS_NO_RECOMECO = 3

/**
 * Tamanho máximo de uma resposta, em tokens: duas ou três frases curtas, 30 palavras (uns 45 tokens), com folga; passou,
 * [ateAUltimaFrase] tira a frase pela metade. No S24 FE o modelo escreve uns 17 a 19 tokens por segundo: uma fala cheia
 * leva uns 3 s pra nascer (e uns 11 s pra voz dizer). Era 84 (40 palavras): o dono achou que falava demais.
 */
const val RESPOSTA_MAX_TOKENS = 72 // +8 pro juízo ("[VAGUE]") e a resposta da busca, que agora conclui

/** A amostragem do Gemma 4 (a recomendada pelo Google, com a temperatura um pouco abaixo de 1: varia as falas sem perder o fio). */
private val AMOSTRAGEM = SamplerConfig(topK = 64, topP = 0.95, temperature = 0.9)

// As perguntas de fora (o Chiron): a amostragem e o teto estão no contrato do motor (ContratoDoMotor.kt)

/** Quem anota é mais certinho: temperatura baixa. */
private val AMOSTRAGEM_DAS_ANOTACOES = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3)

/** Uma conversa nova do [Engine] com a [instrucao] do sistema (e o que já foi dito [antes], a pessoa primeiro), [amostragem] e teto de [maxTokens] por resposta, sem o modo "pensar" (só na thread do modelo). */
private fun Engine.conversa(instrucao: String, amostragem: SamplerConfig, maxTokens: Int, antes: List<String> = emptyList()): Conversation = createConversation(
    ConversationConfig(
        systemInstruction = Contents.of(instrucao),
        initialMessages = antes.mapIndexed { i, texto -> if (i % 2 == 0) Message.user(texto) else Message.model(texto) },
        samplerConfig = amostragem,
        prefillPrefaceOnInit = true,
        maxOutputToken = maxTokens,
        thinkingConfig = ThinkingConfig(enableThinking = false),
    ),
)

/** Uma fala da conversa, da IA ([daIa]) ou da pessoa. */
data class Turno(val daIa: Boolean, val texto: String)

/**
 * O "cérebro" da conversa da manhã: o Gemma no celular, sem internet (só a busca que ele pede, [Pesquisa], e as manchetes
 * vão pela rede). Recebe o que a pessoa disse e devolve a próxima fala, só texto; a voz, a vez de cada um, o relógio e o fim
 * são do [AlarmeService]. Sem o modelo no celular, a etapa Talk vira uma Walk com os mesmos minutos. A
 * [instrucao] do treinador ([instrucaoDoTreinador]) vira a instrução do sistema, a [abertura] é o primeiro pedido, e o
 * histórico fica no próprio modelo (não precisa mandar tudo de novo).
 *
 * [aquecer] lê a instrução antes da hora, [abrir] pede a primeira fala, [responder] manda o que a pessoa disse, [retomar]
 * continua depois de uma interrupção. Cada pedido chama o `aoResponder` uma vez só, na thread principal, com a fala pronta
 * pra voz ([limparFala]; se a IA sugerir descansar ou disser que o alarme acabou, [respostaSegura], vem a [FALA_NAO_NEGOCIA]
 * no lugar) ou null (sem resposta). Um pedido novo toma o lugar do que ainda não respondeu; depois de [cancelar] ou
 * [desligar], resposta atrasada não chega em ninguém. Com `aoComecar` (voz nova), [responder] entrega antes a 1ª frase,
 * com a IA ainda escrevendo ([respostaAosPedacos]). [descartar]: a última resposta, que já chegou, não vai ser dita (a
 * pessoa voltou a falar). O construtor e os pedidos voltam na hora: carregar o modelo e gerar a fala é em outra thread. O
 * motor pode demorar ou nem responder: quem corta a espera é o AlarmeService ([RESPOSTA_IA_MAX_MS] por fala, e o prazo da
 * decisão depois do bom dia pra abertura).
 *
 * No meio de um pedido a IA pode pedir uma busca na internet ([consultaDaBusca]): a [troca] busca ([Pesquisa]), avisa
 * [aoProcurar] (a tela mostra "Looking up…") e manda o resultado antes de devolver a fala. No fim da conversa, [anotar]
 * pede a ela as anotações sobre a pessoa pra manhã seguinte ([pedidoDeAnotacoes]; valem um dia, [MEMORIA_VALIDA_MS]).
 *
 * Um pedido cancelado não para o modelo: ele termina de escrever e a resposta é jogada fora. Parar no meio
 * (`cancelProcess`) estraga a conversa pra sempre: medido no S24 FE, todo pedido
 * depois dele falha com "CANCELLED", cancelando escrevendo ou ainda lendo, na hora ou meio segundo depois. E a
 * resposta jogada fora fica na memória da IA: o pedido seguinte avisa que ele não ouviu ([pedidoDepoisDeInterrompida]),
 * ou que ouviu a frase fixa no lugar ([pedidoDepoisDeTrocada]).
 */
class ModeloLocal(ctx: Context, private val instrucao: String, private val abertura: String) {

    companion object {
        private val handler = Handler(Looper.getMainLooper())

        // Uma thread só pra tudo do modelo: carregar, conversar e fechar, um de cada vez e na ordem
        private val trabalho = Executors.newSingleThreadExecutor { Thread(it, "gemma").apply { isDaemon = true } }

        @Volatile private var engine: Engine? = null // carregado, pras conversas do mesmo alarme; só mexido na thread do modelo
        @Volatile private var carregando = false // uma carga em curso ([carregado]): a memória que ela ocupa não conta contra

        /** O teste pelo cabo ([TesteDaIa]) está com o modelo dele: um alarme agora não carrega outro (não cabem os dois). */
        @Volatile var emTeste = false

        /** O arquivo do modelo na pasta do app (Android/data/com.implacavel.alarme/files/). */
        fun arquivo(ctx: Context): File? = ctx.getExternalFilesDir(null)?.let { File(it, ARQUIVO_DO_MODELO) }

        /**
         * Dá pra conversar: celular de 64 bits (a biblioteca só tem essa versão), o arquivo inteiro no lugar e
         * memória livre pra carregar ([MEMORIA_MINIMA]). Já carregado, sim.
         */
        fun disponivel(ctx: Context): Boolean {
            if (emTeste) return false
            if (carregando || engine != null) return true // nesta ordem: a carga que acaba entre as duas leituras já deixou o engine
            if ("arm64-v8a" !in Build.SUPPORTED_64_BIT_ABIS) return false
            if (arquivo(ctx)?.length() != TAMANHO_DO_MODELO) return false
            return memoriaLivre(ctx) >= MEMORIA_MINIMA
        }

        fun memoriaLivre(ctx: Context): Long = runCatching {
            ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem
        }.getOrDefault(0L)

        /** Começa a carregar o modelo em segundo plano (pode chamar de novo: não carrega duas vezes). */
        fun preparar(ctx: Context) {
            val app = ctx.applicationContext
            trabalho.execute { runCatching { carregado(app) } }
        }

        /** Tira o modelo da memória, depois do que estiver em curso na thread dele. Quem precisa dele já fora espera o [Future]. */
        fun liberar(): Future<*> = trabalho.submit { fecharModelo() }

        /** Só na thread do modelo. */
        private fun fecharModelo() {
            fecharAvulsa()
            engine?.let {
                Log.i(TAG, "IA do celular: modelo fora da memória")
                runCatching { it.close() }
            }
            engine = null
        }

        /** O modelo pronto, carregando agora se ainda não estava. Só na thread do modelo. Lança erro se não deu. */
        private fun carregado(ctx: Context): Engine {
            engine?.let { return it }
            val caminho = arquivo(ctx)?.path ?: error("sem a pasta do app")
            carregando = true
            try {
                // a GPU primeiro (medido no S24 FE, TesteDaIa na GPU: ler 1678 tokens leva 2,2 s na GPU e 12,9 s
                // na CPU; a 1ª palavra, 2,2 s contra 13 s; escrever fica parecido). Se ela não abrir, a CPU, como antes.
                if (SystemClock.elapsedRealtime() >= soCpuAte) {
                    runCatching { return iniciar(ctx, caminho, Backend.GPU(), "GPU") }.onFailure { soCpuAte = SystemClock.elapsedRealtime() + SO_CPU_MS }
                }
                return iniciar(ctx, caminho, Backend.CPU(), "CPU")
            } finally {
                carregando = false
            }
        }

        /** Até esta hora (elapsedRealtime), as cargas vão direto pra CPU: a GPU não abriu, ou o cabo pediu ([forcarCpu]). */
        @Volatile private var soCpuAte = 0L

        /** Pelo cabo: o modelo sai da memória e a próxima carga vem só na CPU ([cpu], por [SO_CPU_MS]) ou tenta a GPU de novo, mesmo se ela falhou. */
        fun forcarCpu(cpu: Boolean) {
            soCpuAte = if (cpu) SystemClock.elapsedRealtime() + SO_CPU_MS else 0L
            liberar()
        }

        private fun iniciar(ctx: Context, caminho: String, backend: Backend, nome: String): Engine {
            val inicio = SystemClock.elapsedRealtime()
            val novo = Engine(EngineConfig(modelPath = caminho, backend = backend, maxNumTokens = CONTEXTO_TOKENS, cacheDir = ctx.cacheDir.path))
            try {
                novo.initialize()
            } catch (e: Throwable) {
                runCatching { novo.close() }
                Log.w(TAG, "IA do celular: o modelo não carregou na $nome (${e.javaClass.simpleName}: ${e.message?.take(120)})")
                throw e
            }
            Log.i(TAG, "IA do celular: modelo carregado na $nome em ${SystemClock.elapsedRealtime() - inicio} ms")
            engine = novo
            return novo
        }

        // A conversa das perguntas do Chiron (só na thread do modelo). Cada pergunta numa conversa limpa: com várias no
        // histórico ("como exemplos"), uma resposta errada puxava a próxima pro mesmo lado. A API
        // (0.16.1) não clona conversa, então a "reserva": logo depois de cada resposta, a usada fecha e a próxima já nasce
        // lendo a instrução (uns 12 s no S24 FE), enquanto a voz do Chiron fala e a pessoa responde. Uma por vez na memória.
        private var avulsa: Conversation? = null
        private var naAvulsa: NaMemoria? = null
        // O pedido de conversa mais novo: os da fila atrás dele saem sem ler nem gerar
        @Volatile private var vezDaConversa = 0

        /** Fecha a conversa do Chiron (só na thread do modelo). A da manhã nunca divide o modelo com ela ([conversaPronta], [anotar]). */
        private fun fecharAvulsa() {
            avulsa?.let { runCatching { it.close() } }
            avulsa = null
            naAvulsa = null
        }

        /** A conversa de fora, já com o que há em [memoria] lido pelo modelo: a limpa do Chiron ou a do Nismo, com o que já foi dito (só na thread do modelo). */
        private fun abrirAvulsa(app: Context, memoria: NaMemoria, metade: Boolean = false) {
            fecharAvulsa()
            val dito = memoria.conversa
            avulsa = if (dito == null) {
                carregado(app).conversa(memoria.instrucao, AMOSTRAGEM_AVULSA, AVULSA_MAX_TOKENS)
            } else {
                carregado(app).conversa(memoria.instrucao, AMOSTRAGEM_DA_CONVERSA, CONVERSA_MAX_TOKENS, cortaConversa(memoria.instrucao, dito).let { if (metade) metadeRecente(it) else it })
            }
            naAvulsa = memoria
        }

        /**
         * Um pedido com conversa: continua a aberta, se ela tem exatamente isto, ou abre outra; sem [pergunta], só lê.
         * A resposta sai aos pedaços ([aoEscrever] recebe tudo escrito até ali). null = perdeu a vez ([motivo]).
         * No log, só tamanhos e tempos. Só na thread do modelo.
         */
        private fun naConversa(app: Context, memoria: NaMemoria, pergunta: String?, motivo: () -> String?, aoEscrever: (String) -> Unit, metade: Boolean): String? {
            val dito = memoria.conversa.orEmpty()
            var inicio = SystemClock.elapsedRealtime()
            if (avulsa == null || memoria != naAvulsa) {
                abrirAvulsa(app, memoria, metade)
                Log.i(TAG, "IA do celular: conversa lida em ${SystemClock.elapsedRealtime() - inicio} ms (instrução ${memoria.instrucao.length} letras, ${dito.size} falas, ${dito.sumOf { it.length }} letras, ${avulsa!!.getTokenCount()} tokens)")
            }
            if (pergunta == null) return ""
            motivo()?.let {
                Log.i(TAG, "IA do celular: conversa sem resposta ($it)")
                return null
            }
            inicio = SystemClock.elapsedRealtime()
            var primeiro = 0L
            val texto = StringBuilder()
            runBlocking {
                avulsa!!.pedacos(pergunta).collect {
                    if (texto.isEmpty()) primeiro = SystemClock.elapsedRealtime() - inicio
                    texto.append(it)
                    aoEscrever(texto.toString())
                }
            }
            val tokens = avulsa!!.getTokenCount()
            Log.i(TAG, "IA do celular: conversa respondida em ${SystemClock.elapsedRealtime() - inicio} ms, 1º pedaço em $primeiro ms (fala ${pergunta.length} letras, resposta ${texto.length}, $tokens tokens na memória)")
            naAvulsa = memoria.depoisDe(pergunta, texto.toString())
            if (tokens > CONTEXTO_TOKENS - FOLGA_DO_CONTEXTO) fecharAvulsa() // quase cheia: a próxima nasce de novo
            return texto.toString()
        }

        /** Por que uma pergunta de fora com o prazo [ate] não vai pro modelo agora (null = vai): [semVez] com o alarme, o relógio e o backend de agora. */
        fun semVezAgora(ate: Long, velho: Boolean = false): String? =
            semVez(ServicoDeIa.alarmeNaFrente(), ate, System.currentTimeMillis(), naCpu = engine?.let { it.engineConfig.backend is Backend.CPU } ?: (SystemClock.elapsedRealtime() < soCpuAte), velho = velho)

        /**
         * Uma pergunta avulsa de outro app (o Chiron, pelo [ServicoDeIa]), com a [instrucao] dele, a [pergunta] e o prazo
         * [ate] (0 = sem). Na thread do modelo, depois do que estiver na fila (nunca junto com a conversa da manhã, que
         * fecha esta antes de abrir: [conversaDaManha]); a resposta chega na principal (null se não deu). O alarme, o
         * prazo e a CPU são conferidos de novo na vez dela e antes da reserva ([semVezAgora]). Sem [pergunta], só lê (a
         * resposta é "", ou null se não deu). Com [conversa] (o Nismo), a conversa continua aberta ([naConversa]).
         */
        fun perguntaAvulsa(ctx: Context, instrucao: String, pergunta: String?, ate: Long = 0L, conversa: List<String>? = null, aoEscrever: (String) -> Unit = {}, aoResponder: (String?) -> Unit) {
            val app = ctx.applicationContext
            val vez = if (conversa == null) 0 else ++vezDaConversa
            val velho = { conversa != null && vez != vezDaConversa }
            trabalho.execute {
                val inicio = SystemClock.elapsedRealtime()
                val motivo = semVezAgora(ate, velho()) ?: run {
                    runCatching { carregado(app) } // a 1ª carga diz se a GPU abriu (uns segundos): confere de novo depois
                    semVezAgora(ate, velho())
                }
                if (motivo != null) {
                    Log.i(TAG, "IA do celular: pedido de fora sem resposta na vez dele ($motivo)")
                    // Na CPU não atende ninguém: fora da memória, e passada a hora a GPU é tentada de novo. Já, e não na
                    // fila ([liberar]): um alarme que entre nela agora não pode ter o modelo fechado por baixo
                    if (motivo == MODELO_NA_CPU) fecharModelo()
                    handler.post { aoResponder(respostaDaRecusa(motivo, pergunta)) }
                    return@execute
                }
                val texto = runCatching {
                    if (conversa != null) {
                        var escreveu = false
                        fun tentar(metade: Boolean) = naConversa(app, NaMemoria(instrucao, conversa), pergunta, { semVezAgora(ate, velho()) }, {
                            escreveu = true
                            handler.post { aoEscrever(it) }
                        }, metade)
                        return@runCatching runCatching { tentar(metade = false) }.getOrElse {
                            // Falhou antes de escrever (o mais provável: não coube na memória do modelo): abre outra, com menos
                            fecharAvulsa()
                            if (escreveu || conversa.isEmpty() || semVezAgora(ate, velho()) != null) throw it
                            Log.w(TAG, "IA do celular: a conversa falhou (${it.javaClass.simpleName}), vai a metade mais recente")
                            tentar(metade = true)
                        }
                    }
                    if (avulsa == null || naAvulsa != NaMemoria(instrucao, null)) abrirAvulsa(app, NaMemoria(instrucao, null))
                    // Sem pergunta: só aquecer (o Chiron abriu; a primeira pergunta de verdade já sai rápida)
                    if (pergunta == null) return@runCatching ""
                    textoDe(avulsa!!.sendMessage(pergunta))
                }.onFailure {
                    fecharAvulsa() // uma conversa que falhou não é reaproveitada
                    Log.w(TAG, "IA do celular: pergunta de fora sem resposta (${it.javaClass.simpleName}: ${it.message?.take(120)})")
                }.getOrNull()
                val feito = if (pergunta == null) (if (conversa == null) "aquecida pro Chiron" else "conversa aquecida") else if (texto == null) "pergunta de fora sem resposta" else "pergunta de fora respondida"
                Log.i(TAG, "IA do celular: $feito em ${SystemClock.elapsedRealtime() - inicio} ms")
                handler.post { aoResponder(texto) }
                // a pergunta foi pro histórico: a próxima já começa noutra, limpa
                if (conversa == null && pergunta != null && avulsa != null) {
                    // Decisão do dono: com um alarme na frente (ou na CPU), a reserva não lê a instrução; a usada fecha
                    if (semVezAgora(0L) != null) return@execute fecharAvulsa()
                    val r = SystemClock.elapsedRealtime()
                    runCatching { abrirAvulsa(app, NaMemoria(instrucao, null)) }.onFailure { fecharAvulsa() }
                    Log.i(TAG, "IA do celular: conversa reserva do Chiron pronta em ${SystemClock.elapsedRealtime() - r} ms")
                }
            }
        }

        /** O texto de uma resposta do modelo: as partes de texto juntas. */
        internal fun textoDe(resposta: Message): String = resposta.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

        /**
         * A resposta à [mensagem], um pedaço de texto por vez. O fluxo pronto da biblioteca (0.16.1) foi compilado com
         * coroutines mais novas que as do app e derrubava o processo no fim de cada resposta (31/12, no celular).
         */
        private fun Conversation.pedacos(mensagem: String): Flow<String> = callbackFlow {
            sendMessageAsync(mensagem, object : MessageCallback {
                override fun onMessage(message: Message) { trySend(textoDe(message)) }
                override fun onDone() { close() }
                override fun onError(throwable: Throwable) { close(throwable) }
            })
            awaitClose()
        }.buffer(Channel.UNLIMITED) // sem isto, o pedaço que não coubesse se perdia

        /** A conversa da manhã, com a [instrucao] como instrução do sistema (o modelo já lê a instrução ao criar). Só na thread do modelo. */
        internal fun conversaDaManha(engine: Engine, instrucao: String): Conversation = engine.conversa(instrucao, AMOSTRAGEM, RESPOSTA_MAX_TOKENS)

        /** O que uma troca com o modelo devolveu: a [fala] final e, se a IA pediu uma busca no meio, o que ela [buscou]. */
        internal class Troca(val fala: String, val buscou: String?)

        /**
         * Uma troca com o modelo na [conversa] (só na thread do modelo): manda a [mensagem] e, se a IA responder
         * pedindo uma busca ([consultaDaBusca]), busca ([Pesquisa], avisando [aoProcurar]) e manda o resultado
         * ([pedidoComResultado]), até a fala de verdade. Sem [podeBuscar] (já buscou demais nesta conversa), ela
         * responde com o que sabe ([PEDIDO_SEM_BUSCA]); um segundo pedido de busca seguido também. Nunca para no meio:
         * a linha "SEARCH:" fica na memória da IA, e ela precisa ver a resposta pra conversa seguir fazendo sentido.
         * A [pergunta] repetida com o resultado é a fala dele crua, sem o aviso de [pedidoDepoisDeInterrompida].
         */
        internal fun trocar(
            conversa: Conversation,
            mensagem: String,
            podeBuscar: Boolean,
            pergunta: String = mensagem,
            primeiro: (String) -> String = { textoDe(conversa.sendMessage(it)) }, // o 1º envio (voz nova: aos pedaços)
            aoProcurar: (String) -> Unit,
        ): Troca {
            var texto = primeiro(mensagem)
            val consulta = consultaDaBusca(texto) ?: return Troca(texto, null)
            val pedido = if (podeBuscar) {
                aoProcurar(consulta)
                val resultado = Pesquisa.buscar(consulta)
                Log.i(TAG, "IA do celular: pediu busca (\"${consulta.take(60)}\"): ${resultado?.length ?: 0} letras de resultado")
                pedidoComResultado(consulta, resultado, pergunta)
            } else {
                Log.i(TAG, "IA do celular: pediu busca demais, responde sem")
                PEDIDO_SEM_BUSCA
            }
            texto = textoDe(conversa.sendMessage(pedido))
            if (consultaDaBusca(texto) != null) texto = textoDe(conversa.sendMessage(PEDIDO_SEM_BUSCA))
            return Troca(texto, consulta)
        }

        /**
         * As anotações sobre a pessoa, numa conversa à parte com o modelo [engine] (só na thread do modelo), com um teto
         * de tokens maior que o das falas ([ANOTACOES_MAX_TOKENS]): a [transcricao] de hoje e a data de [hoje] vão em
         * [pedidoDeAnotacoes]; volta limpo ([limparAnotacoes]). Só a conversa de hoje: nada se acumula de um dia pro outro.
         */
        internal fun anotarCom(engine: Engine, transcricao: List<Turno>, hoje: LocalDate): String =
            engine.conversa(INSTRUCAO_DAS_ANOTACOES, AMOSTRAGEM_DAS_ANOTACOES, ANOTACOES_MAX_TOKENS)
                .use { c -> limparAnotacoes(textoDe(c.sendMessage(pedidoDeAnotacoes(transcricao, hoje)))) }
    }

    private val app = ctx.applicationContext
    @Volatile private var conversa: Conversation? = null // criada no primeiro pedido, com a instrução, na thread do modelo
    @Volatile private var pedidos = 0 // muda a cada pedido e cancelamento: resposta de um pedido velho não chega
    @Volatile private var naoOuvida: String? = null // o modelo respondeu este pedido, e a pessoa não ouviu a resposta (está na memória dele)
    @Volatile private var trocada = false // a última resposta foi barrada ([respostaSegura]): ele ouviu a [FALA_NAO_NEGOCIA] no lugar
    @Volatile private var recomecou = false // a conversa encheu e é outra: o próximo pedido leva as [ultimas] trocas
    @Volatile private var ultimas = emptyList<List<Turno>>() // o que os dois disseram em cada uma das últimas trocas, como ele ouviu
    @Volatile private var ultimaFala = "" // a do último pedido
    @Volatile private var respondido = -1 // o último pedido que o modelo terminou de responder (thread do modelo)
    private var entregue = -1 // o último pedido cuja resposta chegou no serviço (thread principal)
    @Volatile private var desligado = false
    @Volatile private var semFluxo = false // escrever aos pedaços já falhou nesta conversa: os pedidos voltam a ser inteiros
    private var buscas = 0 // buscas feitas nesta conversa (thread do modelo), até [BUSCAS_MAX]

    /** A IA pediu uma busca e o motor está procurando isto: chamado na thread principal, antes da fala desse pedido. */
    var aoProcurar: ((consulta: String) -> Unit)? = null

    /**
     * Lê a instrução já (uns 9 s no S24 FE, com as anotações e as manchetes: ~1200 tokens), ainda durante a música, pra
     * abertura sair em uns 3 s no fim do bom dia. Pode chamar de novo: não lê duas vezes.
     */
    fun aquecer() {
        trabalho.execute { if (!desligado) runCatching { conversaPronta() }.onFailure { Log.w(TAG, "IA do celular: não leu a instrução antes (${it.javaClass.simpleName})") } }
    }

    fun abrir(aoResponder: (String?) -> Unit) = perguntar(abertura, aoResponder)

    fun responder(fala: String, aoResponder: (String?) -> Unit, aoComecar: ((String) -> Unit)? = null) = perguntar(fala, aoResponder, aoComecar)

    fun retomar(aoResponder: (String?) -> Unit) = perguntar(if (conversa == null && !recomecou) abertura else PEDIDO_DE_RETOMADA, aoResponder)

    /** O pedido em curso fica sem resposta (o modelo termina de escrever, e a resposta vai fora). A conversa fica. */
    fun cancelar() {
        synchronized(this) {
            // Já respondido e ainda não entregue: a resposta está na memória dele, e a pessoa não vai ouvir
            if (respondido == pedidos && entregue != pedidos) naoOuvida = ultimaFala
            pedidos++
        }
    }

    /** A resposta que já chegou não vai ser dita: ela está na memória da IA, e o próximo pedido avisa que ele não ouviu. */
    fun descartar() = synchronized(this) {
        naoOuvida = ultimaFala
        ultimas = ultimas.dropLast(1)
        cancelar()
    }

    /** Fim desta conversa: nenhum pedido sai nem responde mais. O modelo fica carregado até o [liberar]. */
    fun desligar() {
        if (desligado) return
        desligado = true
        cancelar()
        trabalho.execute {
            conversa?.let { runCatching { it.close() } }
            conversa = null
        }
    }

    /**
     * Fim da conversa: a IA escreve as anotações pra manhã seguinte a partir da [transcricao] de hoje (só de hoje: nada se
     * acumula); [aoTerminar] recebe as notas, limpas ([limparAnotacoes]), ou null se não deu, na thread principal. Roda
     * depois do que estiver em curso na thread do modelo (uma resposta jogada fora termina de escrever antes). A conversa
     * da manhã fecha antes de anotar: as duas não ficam na memória juntas, e depois disto ela não responde mais (vale como [desligar]).
     */
    fun anotar(transcricao: List<Turno>, aoTerminar: (String?) -> Unit) {
        if (desligado) return aoTerminar(null)
        desligado = true
        cancelar()
        trabalho.execute {
            val inicio = SystemClock.elapsedRealtime()
            conversa?.let { runCatching { it.close() } }
            conversa = null
            fecharAvulsa()
            val novas = runCatching { anotarCom(carregado(app), transcricao, LocalDate.now()) }
                .onFailure { Log.w(TAG, "IA do celular: não anotou (${it.javaClass.simpleName}: ${it.message?.take(120)})") }
                .getOrNull()
            if (novas != null) Log.i(TAG, "IA do celular: anotações da conversa (${novas.lines().size} linhas) em ${SystemClock.elapsedRealtime() - inicio} ms")
            handler.post { aoTerminar(novas) }
        }
    }

    private fun perguntar(fala: String, aoResponder: (String?) -> Unit, aoComecar: ((String) -> Unit)? = null) {
        if (desligado) return
        cancelar() // um pedido por vez
        ultimaFala = fala
        val numero = pedidos
        val inicio = SystemClock.elapsedRealtime()
        trabalho.execute {
            if (numero != pedidos || desligado) return@execute // cancelado antes de chegar a vez dele
            val resposta = try {
                val c = conversaPronta()
                if (numero != pedidos || desligado) return@execute // cancelado enquanto carregava ou lia a instrução
                val mensagem = mensagemPara(fala)
                val primeiro: (String) -> String =
                    if (aoComecar == null || semFluxo) { m -> textoDe(c.sendMessage(m)) } else { m -> aosPedacos(c, m, numero, aoComecar) }
                val troca = trocar(c, mensagem, podeBuscar = buscas < BUSCAS_MAX, pergunta = fala, primeiro = primeiro) { consulta ->
                    buscas++
                    handler.post { if (numero == pedidos && !desligado) aoProcurar?.invoke(consulta) }
                }
                synchronized(this) {
                    respondido = numero
                    if (numero != pedidos) naoOuvida = fala // cancelado enquanto escrevia
                }
                troca.fala
            } catch (e: Throwable) {
                if (numero == pedidos) Log.w(TAG, "IA do celular: sem resposta (${e.javaClass.simpleName}: ${e.message?.take(120)})")
                null
            }
            handler.post { entregar(numero, resposta, SystemClock.elapsedRealtime() - inicio, aoResponder) }
            // Depois de entregar: a voz desta resposta dá o tempo de reler a instrução. Cancelado, não: o próximo pedido já
            // espera, com o prazo correndo, e ainda cabe na folga
            if (numero == pedidos) recomecarSeEncheu()
        }
    }

    /** O envio escrevendo aos pedaços, com a 1ª frase avisada na thread principal. Só na thread do modelo. */
    private fun aosPedacos(conversa: Conversation, mensagem: String, numero: Int, aoComecar: (String) -> Unit): String = try {
        val vale = { numero == pedidos && !desligado }
        respostaAosPedacos(conversa.pedacos(mensagem), vale) { frase -> handler.post { if (vale()) aoComecar(frase) } }
    } catch (e: Throwable) {
        semFluxo = true
        throw e
    }

    /** O que vai pro modelo com a [fala]: ela e, antes, o que a memória dele tem de diferente do que a pessoa ouviu. Só na thread do modelo. */
    private fun mensagemPara(fala: String): String = synchronized(this) {
        val antes = naoOuvida
        val mensagem = when {
            recomecou -> pedidoDeRecomeco(ultimas.flatten(), fala)
            antes != null -> pedidoDepoisDeInterrompida(antes, fala)
            trocada -> pedidoDepoisDeTrocada(fala)
            else -> fala
        }
        recomecou = false
        naoOuvida = null
        trocada = false
        mensagem
    }

    /** Perto de encher ([FOLGA_DO_CONTEXTO]), troca a conversa por uma limpa; se não deu, o próximo pedido cria. Só na thread do modelo. */
    private fun recomecarSeEncheu() {
        runCatching {
            val cheia = conversa?.takeIf { !desligado && it.getTokenCount() > CONTEXTO_TOKENS - FOLGA_DO_CONTEXTO } ?: return
            Log.i(TAG, "IA do celular: a memória da conversa encheu, recomeça com as últimas falas")
            recomecou = true // antes de soltar a conversa: o [retomar] não pode achar que é a abertura
            conversa = null
            runCatching { cheia.close() }
            conversaPronta()
        }.onFailure { Log.w(TAG, "IA do celular: não recomeçou a conversa (${it.javaClass.simpleName}: ${it.message?.take(120)})") }
    }

    /** A conversa com a instrução do treinador, criada no primeiro pedido (já lendo a instrução). Só na thread do modelo. */
    private fun conversaPronta(): Conversation = conversa ?: run {
        fecharAvulsa() // a do Chiron nunca divide o modelo com a da manhã
        conversaDaManha(carregado(app), instrucao).also { conversa = it }
    }

    private fun entregar(numero: Int, resposta: String?, demora: Long, aoResponder: (String?) -> Unit) {
        if (numero != pedidos || desligado) return // cancelado, ou já tem um pedido mais novo
        entregue = numero
        // O juízo ([vereditoDaFala]) sai antes da limpeza, que apagaria os colchetes, e volta na frente pro serviço
        val (veredito, corpo) = resposta?.let(::vereditoDaFala) ?: (Veredito.BOM to "")
        val limpa = limparFala(corpo).ifEmpty { null }
        val segura = limpa == null || respostaSegura(limpa)
        if (!segura) {
            trocada = true
            Log.i(TAG, "Conversa: a IA sugeriu descansar ou parar, vai a frase fixa no lugar")
        }
        val texto = if (segura) limpa?.let { comVeredito(veredito, it) } else FALA_NAO_NEGOCIA
        if (limpa != null) {
            // Os pedidos do app ("[...]") e as linhas depois da fala ([falaComAlternativas]) não são dele
            val dele = Turno(daIa = false, texto = ultimaFala.lineSequence().first()).takeUnless { ultimaFala.startsWith("[") }
            val dela = Turno(daIa = true, texto = if (segura) limpa else FALA_NAO_NEGOCIA)
            ultimas = ultimas.plusElement(listOfNotNull(dele, dela)).takeLast(TROCAS_NO_RECOMECO)
        }
        Log.i(TAG, "Conversa: ${if (texto != null) "IA respondeu (${texto.length} letras)" else "IA sem resposta"} em $demora ms")
        aoResponder(texto)
    }
}
