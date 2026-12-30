package com.implacavel.alarme

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.implacavel.alarme.jogo.tela.MapaSorteado
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** O que a tela da etapa Object conta ao serviço. */
enum class ResultadoDaFoto { RECONHECEU, RECUSOU, DEFEITO }

/** O "Got it" fica tanto tempo na tela. */
private const val TEMPO_DO_RECONHECIDO_MS = 2_000L

/** A etapa da corrente que roda agora: a [etapa] e o [indice] dela na corrente do alarme (as telas leem isto). */
data class EtapaAtual(val indice: Int, val etapa: Etapa)

/** Um passo da etapa Repeat: a [frase] da vez ([numero] de [total]; vazia na fala de abertura), se é a [suaVez] de repetir e o que o reconhecedor do serviço já [ouvido]. */
data class Repeticao(val frase: String, val numero: Int, val total: Int, val suaVez: Boolean, val ouvido: String = "")

/**
 * A conversa da manhã com a IA: a [falaDaIa] mostrada, se é a [suaVez] de a pessoa falar, o que ela disse nesta vez
 * ([ouvido]), se o app está [pensando] (esperando a IA ou a voz gravar), o que a IA está procurando na internet
 * ([procurando], vazio fora de uma busca), o tempo de conversa pura ([conversadoMs]) e a meta, e se a pergunta agora
 * é se ela quer continuar ([perguntandoSeContinua]).
 */
data class Conversa(
    val falaDaIa: String,
    val suaVez: Boolean,
    val pensando: Boolean,
    val conversadoMs: Long,
    val metaMs: Long,
    val perguntandoSeContinua: Boolean = false,
    val ouvido: String = "",
    val procurando: String = "",
)

/**
 * A caminhada da manhã: o tempo já [andadoMs] (somado pelo serviço, [ContadorDaCaminhada]), a meta e o fim do prazo pra sair de casa ([prazoAte], SystemClock.elapsedRealtime).
 */
data class Caminhada(val andadoMs: Long, val metaMs: Long, val prazoAte: Long)

/** A etapa Game de agora: as [mortes] já contadas (ficam no serviço: a tela nova continua daqui), a [meta] e o id do [mapa] (o serviço o guarda: a mesma partida volta nele). */
data class Partida(val mortes: Int, val meta: Int, val etapa: Int, val mapa: String)

/** Um pedido pra IA: chama o motor com o [aoResponder] (que recebe a fala ou null). Guardado pra pedir de novo numa falha. */
private typealias PedidoDaIa = (aoResponder: (String?) -> Unit) -> Unit

/**
 * Serviço em primeiro plano que toca o alarme em andamento ([Ajustes.emAndamento], gravado pelo [AlarmeReceiver])
 * até a corrente dele ser cumprida (a música, o STOP, o bom dia, cada [Etapa] em ordem e a comemoração), ou até o
 * DESLIGAR, num alarme liberado por defeito: esse é o único fim do alarme ([concluir]). Controla a [Sirene] e a
 * notificação que abre a [AlarmeActivity] em tela cheia, e não deixa ninguém fugir (o que cada etapa faz está no
 * README). A cada [RENOVAR_MS] empurra a retomada no AlarmManager: se o app cair, o alarme volta sozinho; com
 * [LIMITE_QUEDAS] quedas é defeito, não truque, e ele é liberado ([liberado]): volta com o DESLIGAR.
 *
 * Só o teste com o "Ring first" desligado ([Alarme.pulaToque]) pula a música e o bom dia: vai direto à atividade, pelo mesmo caminho do STOP.
 *
 * Comandos pela action do Intent, cada um com uma função no companion: tocar, encerrar sem missão (defeito ou cabo),
 * desligar, tela, silenciar, volume, dar tempo, ondas, etapa (os botões do teste), cancelar teste, a foto do Object e trocar na chuva; o
 * reexibir vem da notificação arrastada pro lado. A conversa (a [Escuta]), o GPS e os passos ([SentidosDaCaminhada],
 * [ContadorDaCaminhada]) são daqui, e seguem com a tela fechada.
 */
class AlarmeService : Service() {

    companion object {
        private const val ACAO_TOCAR = "tocar"
        private const val ACAO_ENCERRAR_SEM_MISSAO = "encerrar_sem_missao"
        private const val ACAO_DESLIGAR = "desligar"
        private const val ACAO_REEXIBIR = "reexibir"
        private const val ACAO_TELA = "tela"
        private const val ACAO_SILENCIAR = "silenciar"
        private const val ACAO_VOLUME = "volume"
        private const val ACAO_DAR_TEMPO = "dar_tempo"
        private const val ACAO_ONDAS = "ondas"
        private const val ACAO_ETAPA = "etapa"
        private const val ACAO_CANCELAR_TESTE = "cancelar_teste"
        private const val ACAO_TROCAR_NA_CHUVA = "trocar_na_chuva"
        private const val ACAO_JOGAR = "jogar"
        private const val ACAO_FOTO = "foto"
        private const val EXTRA_RESULTADO = "resultado"
        private const val ACAO_JOGO_FALHOU = "jogo_falhou"
        private const val EXTRA_VOLUME = "volume"
        private const val EXTRA_ABERTA = "aberta"
        private const val EXTRA_LIGADAS = "ligadas"
        private const val EXTRA_ETAPA = "etapa"
        private const val EXTRA_ATIVIDADE = "atividade"
        private const val EXTRA_MORTES = "mortes"
        private const val EXTRA_MAPA = "mapa"
        private const val EXTRA_ANDANDO = "andando"

        /**
         * Tela do alarme fechada no meio: tempo até a música voltar e a tela reabrir. O Android ainda leva
         * de 0,5 a 3 s pra mostrar a tela cheia; com 1 s aqui, o total fica abaixo de 5 s.
         */
        private const val TELA_FECHADA_MS = 1_000L

        /** De quanto em quanto tempo a retomada é empurrada pra frente ([Agendador.RETOMADA_MS]). */
        private const val RENOVAR_MS = 5_000L

        /** Tempo sem a tela do alarme voltar, pra desbloquear o celular ou liberar a câmera. A música continua. */
        private const val TEMPO_FORA_MS = 60_000L

        /** De quanto em quanto tempo o serviço relê a permissão de localização da caminhada (liberada no meio, os sentidos ligam). */
        private const val RELER_LOCALIZACAO_MS = 1_000L

        /** Entre dois pedidos dos tipos do serviço ([atualizarTipos]): o Android recusou, não adianta pedir a cada segundo. */
        private const val REPEDIR_TIPOS_MS = 15_000L

        /** Câmera aberta sem entregar leitura por este tempo: fecha e abre de novo ([tiqueDaCamera]). */
        private const val CAMERA_MUDA_MS = 10_000L

        private const val LIMITE_QUEDAS = 2

        /** Entre a saudação falada e o "Activity starting now". */
        private const val PAUSA_DEPOIS_DA_SAUDACAO_MS = 1_500L

        /** Entre o "Let's verify..." e a primeira frase da Repeat. */
        private const val PAUSA_ANTES_DAS_FRASES_MS = 1_000L

        /** Se os sons do fim travarem, o alarme termina assim mesmo depois disso. */
        private const val COMEMORACAO_MAX_MS = 20_000L

        /** Se a voz travar, a câmera começa assim mesmo depois disso. */
        internal const val SAUDACAO_MAX_MS = 20_000L

        /**
         * Etapa Talk com a IA já preparada durante a música: o máximo de espera pela abertura dela depois do bom dia (as
         * notícias vêm antes). Sem a abertura até lá, a etapa vira caminhada.
         */
        private const val PREPARO_MAX_MS = 20_000L

        /** Na conversa, se a voz travar gravando a fala da IA, ela vai só na tela depois disso e a vez passa pra pessoa. */
        private const val VOZ_DA_IA_MAX_MS = 10_000L

        /** Voz nova: o prazo pra IA escrever só uma pergunta; passou, vai a de reserva, já gravada. */
        private const val TROCA_MAX_MS = 3_000L

        /** Etapa Talk sem a IA preparada (no meio da corrente, ou "Back" no teste): carrega o modelo, lê a instrução e abre, mesmo com as anotações ainda em curso. */
        private const val VOLTA_MAX_MS = 60_000L

        /** De quanto em quanto tempo a escada de bipes confere o que a pessoa faz ([tiqueDaEscada]). */
        private const val TIQUE_DA_ESCADA_MS = 250L

        /** Um bipe demora isso pra começar a sair (o MediaPlayer): na conversa, a escuta fica surda também. */
        private const val ATRASO_DO_BIPE_MS = 300L

        /** O reconhecedor fecha a frase até isso depois de a IA começar a pensar, às vezes com uma palavra a mais: não é fala nova. */
        private const val FRASE_ATRASADA_MS = 1_000L

        /** Falas fixas, gravadas assim que a voz fica pronta: o início e o fim, e o aviso das frases. */
        private const val FALA_DO_INICIO = "inicio"
        private const val FALA_DO_FIM = "fim"
        private const val FALA_DE_REPETIR = "verificar" // o id nomeia o wav já gravado (fala_verificar.wav): fica
        private val FALAS_FIXAS = mapOf(FALA_DO_INICIO to FALA_INICIO, FALA_DO_FIM to FALA_FIM, FALA_DE_REPETIR to FALA_REPETIR)

        /** As frases da Repeat gravadas já com as falas fixas (as outras, de uma Repeat grande, gravam na vez delas). */
        private const val FRASES_GRAVADAS = 10

        /** As falas fixas da conversa e da caminhada: gravadas só se a corrente tem Talk ou Walk. */
        private const val FALA_DE_CONTINUAR = "continuar"
        private const val FALA_DE_SAIR = "sair"
        private const val FALA_DE_NAO_NEGOCIAR = "nao_negocia"
        private const val FALA_DE_PROCURAR = "procurar"
        private const val FALA_DE_NAO_ENTENDER = "nao_entendi"

        /** O id da gravação da [frase]: pelo texto, que vale em qualquer corrente. */
        private fun idDaFrase(frase: String) = "frase_${frase.hashCode()}"

        private val _tocando = MutableStateFlow<Alarme?>(null)

        /** Alarme tocando agora (null = nenhum). A AlarmeActivity e a tela principal observam isso. */
        val tocando: StateFlow<Alarme?> = _tocando.asStateFlow()

        private val _silenciado = MutableStateFlow(false)

        /** true = a pessoa já disse "stop" e a música está calada: a tela do alarme mostra a etapa de agora. */
        val silenciado: StateFlow<Boolean> = _silenciado.asStateFlow()

        private val _liberado = MutableStateFlow(false)

        /** O alarme foi liberado por defeito (o app caiu [LIMITE_QUEDAS] vezes): sem STOP nem etapas, só o DESLIGAR. */
        val liberado: StateFlow<Boolean> = _liberado.asStateFlow()

        private val _etapa = MutableStateFlow<EtapaAtual?>(null)

        /**
         * A etapa da corrente em que o alarme está (null = a corrente acabou, ou é vazia): fica na mesma durante a música, o
         * STOP e o bom dia (as telas só a mostram depois deles). Não muda sozinha com a música de volta: a etapa e o progresso dela ficam.
         */
        val etapa: StateFlow<EtapaAtual?> = _etapa.asStateFlow()

        private val _saudando = MutableStateFlow(false)

        /** true = acabou de dizer "stop" e a voz está dando bom dia: a tela mostra a saudação, ainda sem câmera. */
        val saudando: StateFlow<Boolean> = _saudando.asStateFlow()

        private val _comemorando = MutableStateFlow(false)

        /** true = a missão foi cumprida e o app comemora (bipe leve, parabéns e o estouro) antes de fechar. */
        val comemorando: StateFlow<Boolean> = _comemorando.asStateFlow()

        private val _duracaoMs = MutableStateFlow(0L)

        /** Quanto durou o alarme cumprido, do toque ao fim da corrente (o "Total time" da comemoração); 0 até lá. */
        val duracaoMs: StateFlow<Long> = _duracaoMs.asStateFlow()

        private val _repeticao = MutableStateFlow<Repeticao?>(null)

        /** A etapa Repeat em andamento (null = fora dela): a tela mostra a frase e, na vez da pessoa, o que o reconhecedor do serviço ouve. */
        val repeticao: StateFlow<Repeticao?> = _repeticao.asStateFlow()

        private val _avisoDaEscada = MutableStateFlow<AvisoDaEscada?>(null)

        /** O pop-up da escada de bipes, o mesmo em todas as atividades ([avisoDoDegrau]); null fora de uma atividade ou no degrau 0. */
        val avisoDaEscada: StateFlow<AvisoDaEscada?> = _avisoDaEscada.asStateFlow()

        private val _partida = MutableStateFlow<Partida?>(null)

        /** O jogo da etapa Game de agora (a tela do jogo desenha por ele); null fora da etapa. */
        val partida: StateFlow<Partida?> = _partida.asStateFlow()

        private val _olhado = MutableStateFlow(0L)

        /**
         * Tempo de olhos abertos já somado no anel da etapa Camera de agora, em ms. Só sobe com a música calada e nunca
         * desce (só zera no fim da etapa). Sair da tela traz a música de volta, mas o anel fica: depois do "stop", a câmera
         * continua daqui, e a tela recriada no meio também.
         */
        val olhado: StateFlow<Long> = _olhado.asStateFlow()

        private val _conversa = MutableStateFlow<Conversa?>(null)

        /** A conversa da manhã com a IA em andamento (null = fora dela): a tela mostra a fala da IA e, na vez da pessoa, o que a [Escuta] do serviço ouviu. */
        val conversa: StateFlow<Conversa?> = _conversa.asStateFlow()

        private val _ultimaFala = MutableStateFlow(0L)

        /** Na conversa: quando (SystemClock.elapsedRealtime) começou a vez da pessoa ou ela falou por último. A pergunta "quer continuar?" conta o silêncio daqui. */
        val ultimaFala: StateFlow<Long> = _ultimaFala.asStateFlow()

        private val _caminhada = MutableStateFlow<Caminhada?>(null)

        /** A caminhada da manhã em andamento, com o prazo pra sair de casa (null = fora dela): o [ContadorDaCaminhada] do serviço soma o tempo andando; a tela só mostra. */
        val caminhada: StateFlow<Caminhada?> = _caminhada.asStateFlow()

        private val _ondasMudas = MutableStateFlow(false)

        /** As ondas do prazo pra sair estão mudas (o botão na tela da caminhada). Toda manhã começa ligada: o dono desliga se quiser. */
        val ondasMudas: StateFlow<Boolean> = _ondasMudas.asStateFlow()

        private val _chovendo = MutableStateFlow(false)

        /** A chuva de agora molha no lugar da pessoa (o [Clima], na Walk): a tela da caminhada oferece a troca. Começa falsa (sem dado = segue na rua). */
        val chovendo: StateFlow<Boolean> = _chovendo.asStateFlow()

        private val _camera = MutableStateFlow<CameraDaMissao?>(null)

        /** A câmera frontal da missão, do serviço (aberta na etapa Camera; null fora dela): a tela liga o visor nela. */
        val camera: StateFlow<CameraDaMissao?> = _camera.asStateFlow()

        private val _leituraDaCamera = MutableStateFlow(LeituraDaCamera(Leitura.SEM_ROSTO, null, 0L))

        /** O que a câmera do serviço viu por último: a tela mostra o aviso com isto. */
        val leituraDaCamera: StateFlow<LeituraDaCamera> = _leituraDaCamera.asStateFlow()

        private val _sentidos = MutableStateFlow<SentidosDaCaminhada?>(null)

        /**
         * O GPS, os satélites e o acelerômetro das etapas Talk e Walk, do serviço (ligados no STOP, se uma delas abre a corrente, pra o GPS acertar a
         * mira durante a conversa; null fora delas): a tela da caminhada desenha a leitura e a trilha daqui. No serviço, e
         * não na tela, pra caminhada seguir com a tela fechada ou o celular no bolso (serviço com o tipo "location").
         */
        val sentidos: StateFlow<SentidosDaCaminhada?> = _sentidos.asStateFlow()

        /** A atividade da etapa que a tela do alarme mostra agora ([modoDaManha]); null na música, no bom dia e na comemoração. */
        fun atividadeAgora(): Atividade? = if (!silenciado.value || saudando.value || comemorando.value) null else etapa.value?.etapa?.atividade

        private val _fotoAceita = MutableStateFlow(false)

        /** A foto da etapa Object foi reconhecida: a tela mostra o "Got it" até a próxima etapa. */
        val fotoAceita: StateFlow<Boolean> = _fotoAceita.asStateFlow()

        /** A tela da etapa Object de índice [etapa] conta o que deu a foto, ou o defeito. */
        fun foto(ctx: Context, etapa: Int, resultado: ResultadoDaFoto) {
            ctx.startService(comando(ctx, ACAO_FOTO).putExtra(EXTRA_ETAPA, etapa).putExtra(EXTRA_RESULTADO, resultado.name))
        }

        /** Toca o alarme em andamento (ou atualiza o que já toca). */
        fun tocar(ctx: Context) {
            // O wakelock do AlarmManager acaba com o onReceive: este segura o processador até o onStartCommand
            runCatching {
                ctx.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlarmeImplacavel:partida").acquire(10_000)
            }.onFailure { Log.w(TAG, "Serviço: sem o wakelock da partida", it) }
            // Falha se o Android não deixa iniciar serviço em segundo plano: o disparo sem alarme exato (Android 12 sem a
            // permissão), ou a volta direto do [App] sem o app fora da economia de bateria (aí vale a retomada, logo depois)
            runCatching { ContextCompat.startForegroundService(ctx, comando(ctx, ACAO_TOCAR)) }
                .onFailure { Log.e(TAG, "Serviço: o Android não deixou começar a tocar", it) }
        }

        /**
         * Defeito da câmera, ou a saída de emergência pelo cabo: fim do alarme, sem comemoração. O anel completo e a
         * caminhada completa terminam aqui dentro mesmo ([concluir]), sem passar por este comando.
         */
        fun encerrarSemMissao(ctx: Context) { ctx.startService(comando(ctx, ACAO_ENCERRAR_SEM_MISSAO)) }

        /** Botão DESLIGAR (alarme liberado por defeito, [liberado]) ou "Done" da comemoração: só vale nesses dois casos. */
        fun desligar(ctx: Context) { ctx.startService(comando(ctx, ACAO_DESLIGAR)) }

        /** A tela do alarme apareceu ou sumiu (a AlarmeActivity avisa em onStart e onStop). */
        fun tela(ctx: Context, aberta: Boolean) {
            if (_tocando.value != null) ctx.startService(comando(ctx, ACAO_TELA).putExtra(EXTRA_ABERTA, aberta))
        }

        /** A pessoa disse "stop": cala a música sem encerrar o alarme e a corrente começa. Sem alarme, nada (pelo cabo, o Android recusaria o startService em segundo plano). */
        fun silenciar(ctx: Context) {
            if (_tocando.value != null) ctx.startService(comando(ctx, ACAO_SILENCIAR))
        }

        /** Volume da música, de 0 a 1, relativo ao volume de alarme. */
        fun volume(ctx: Context, fator: Float) { ctx.startService(comando(ctx, ACAO_VOLUME).putExtra(EXTRA_VOLUME, fator)) }

        /** A pessoa vai desbloquear o celular ou liberar a câmera: por [TEMPO_FORA_MS] a tela do alarme não reabre. */
        fun darTempo(ctx: Context) { ctx.startService(comando(ctx, ACAO_DAR_TEMPO)) }

        /** O botão das ondas na tela da caminhada: [ligadas] ou mudas, nesta manhã. */
        fun ondas(ctx: Context, ligadas: Boolean) { ctx.startService(comando(ctx, ACAO_ONDAS).putExtra(EXTRA_LIGADAS, ligadas)) }

        /** Os botões "Back" e "Next" de um alarme de teste: a corrente pula pra etapa [indice] (a que passa da última acaba o teste). Num alarme de verdade, nada. */
        fun irPraEtapa(ctx: Context, indice: Int) { ctx.startService(comando(ctx, ACAO_ETAPA).putExtra(EXTRA_ETAPA, indice)) }

        /** A escolha da chuva na tela da caminhada: a etapa Walk vira [atividade] (uma de [trocasDaChuva]). */
        fun trocarNaChuva(ctx: Context, atividade: Atividade) { ctx.startService(comando(ctx, ACAO_TROCAR_NA_CHUVA).putExtra(EXTRA_ATIVIDADE, atividade.name)) }

        /** O botão "Cancel test" (depois da confirmação): o alarme de teste acaba agora, sem comemoração. Num alarme de verdade, nada. */
        fun cancelarTeste(ctx: Context) { ctx.startService(comando(ctx, ACAO_CANCELAR_TESTE)) }

        /** A tela do jogo da [etapa] avisa, a cada mudança: as [mortes] de toda a etapa e se o jogador [andando] (o que cala a escada de bipes). */
        fun jogou(ctx: Context, etapa: Int, mortes: Int, andando: Boolean) {
            ctx.startService(comando(ctx, ACAO_JOGAR).putExtra(EXTRA_ETAPA, etapa).putExtra(EXTRA_MORTES, mortes).putExtra(EXTRA_ANDANDO, andando))
        }

        /** A tela do jogo da [etapa] quebrou (o mapa não abriu, o motor lançou): outro mapa e, na segunda vez, a etapa vira Walk, ou Camera na chuva. */
        fun jogoFalhou(ctx: Context, etapa: Int, mapa: String) { ctx.startService(comando(ctx, ACAO_JOGO_FALHOU).putExtra(EXTRA_ETAPA, etapa).putExtra(EXTRA_MAPA, mapa)) }

        private fun comando(ctx: Context, acao: String) = Intent(ctx, AlarmeService::class.java).setAction(acao)
    }

    private lateinit var sirene: Sirene
    private var voz: Voz? = null // só depois do primeiro desbloqueio ([prepararVoz])
    private var rodadas = 0 // saudações pedidas: cada uma grava num arquivo seu
    private var esperaDesbloqueio: BroadcastReceiver? = null
    private lateinit var processador: PowerManager.WakeLock
    private var telaAberta = true
    private var nasceuMuda = false // o serviço nasceu de um teste direto: a ID_TOCANDO nunca alertou, e um update com tela cheia viraria pop-up sobre a tela do STOP
    private var foraAte = 0L // SystemClock.elapsedRealtime
    private var escada = Escada.desde(0) // a escada de bipes da atividade de agora ([iniciarEscada])
    private var descida: Pair<Int, Long>? = null // a última descida do sacudir: o degrau de onde veio e até quando o pop-up a mostra
    private var fez = false // a pessoa fez a atividade desde o último tique da escada (a Camera olhando, a Repeat falando, a Walk andando; o jogo liga aqui)
    private var cumprido = false // depois disso, só a comemoração: nada traz a música de volta
    private var posicao = 0 // o índice da etapa de agora na corrente do alarme ([etapa] a publica)
    private var frases = emptyList<String>() // as frases da etapa Repeat de agora
    private var frasesFeitas = 0 // das [frases], as já repetidas
    private var vezComecou = 0L // SystemClock.elapsedRealtime em que começou a vez da pessoa na frase atual
    private var rodadaRepeticao = 0 // muda ao começar ou cancelar: sons atrasados de uma rodada velha não avançam a nova
    private var volumeAoFim: Int? = null // o volume de antes do alarme cumprido, devolvido ao fechar
    private val handler = Handler(Looper.getMainLooper())

    // As etapas Talk e Walk. A posição na corrente e o progresso ficam quando a música volta, como o anel da câmera; só um
    // alarme novo começa do zero ([esquecerManha])
    private var talkComecou = false // a conversa da etapa Talk já abriu (a música voltou depois disso: a IA retoma, com o histórico)
    private var aberturaPedida = false // a abertura da IA desta etapa Talk já foi pedida ([pedirAbertura])
    private var esperandoAbertura = false // a etapa Talk já começou e espera a abertura chegar
    private var motor: ModeloLocal? = null // a IA da conversa, com o histórico
    private var iaBloqueada = false // o app já caiu neste alarme: a IA do celular (que pesa) fica de fora
    private var abertura: String? = null // a primeira fala da IA (null = não veio)
    private var aberturaChegou = false
    private var rodadaConversa = 0 // muda ao pausar ou acabar: notícias, IA e voz atrasados não avançam a etapa
    private var conversadoMs = 0L // tempo de conversa pura
    private var extras = 0 // vezes que a pessoa quis conversar mais (só uma)
    private var falhas = 0 // vezes seguidas sem resposta da IA
    private var esperaDesde = 0L // SystemClock.elapsedRealtime em que começou a espera pela fala da IA desta vez
    private var ultimoPedido: PedidoDaIa? = null // pra pedir de novo numa falha
    private var pedidosDaIa = 0 // muda a cada pedido e quando ele responde ou vence o prazo: o segundo dos dois não vale
    private var respostaSemRetorno = "" // a fala da pessoa que veio antes do "quer continuar?"
    private var iaFalando = false // a voz da IA está tocando: o relógio da conversa anda
    private var vezDaConversa = 0L // SystemClock.elapsedRealtime em que começou a vez da pessoa
    private var ouvidoEm = 0L // a última fala ouvida na vez da pessoa
    private var escuta: Escuta? = null // o microfone e o reconhecedor da conversa, do começo ao fim dela; só nasce no Android 13+ ([abrirConversa]), e as chamadas a ela levam a checagem de versão pro lint
    private var textoDaVez = "" // o que a pessoa disse desde a última fala da IA (a [escuta] manda tudo junto)
    private var textoLocal: String? = null // o que o [Transcritor] escreveu da vez, se ela não fez mais som depois
    @Volatile private var pedidoAoOuvido = 0 // muda a cada som: o texto de antes não vale
    private var fazendoSom = false // ela está fazendo som agora (o detector da [escuta]), e o som é dela ([somDaPessoa])
    private var nivelDaPessoa: Float? = null // o volume da voz dela (dB), dos sons que viraram palavra ([nivelDaVoz])
    private var provisoria: Provisoria? = null // a resposta da IA pro que ela disse, antes de a voz começar
    private var vezDaIa = 0 // muda a cada resposta jogada fora: a voz dela, se ainda estiver gravando, não toca
    private var falasDaIa = 0 // cada fala da IA grava num arquivo seu
    private var ultimoTique = 0L
    private var andado = 0L // tempo andando na etapa Walk
    private var passosAndados = 0 // os passos e os metros do andado: sobrevivem aos sentidos, que a música voltando desliga
    private var metrosAndados = 0.0
    private var mortes = 0 // mortes do jogo na etapa Game
    private var recusas = 0 // fotos recusadas na etapa Object
    private var objetoMs = 0L // tempo na etapa Object
    private var mapa: String? = null // o mapa da etapa Game (null = ainda não escolhido)
    private var pelaChuva = false // a etapa de agora foi escolhida na chuva ([trocarNaChuva])
    private var jogoJaCaiu = false // o jogo da etapa Game já quebrou uma vez ([jogoFalhou]); zera a cada etapa
    private var andandoNoJogo = false // o jogador anda no mapa ([jogou]): é o "fazendo" do Game
    private var prazoAte = 0L // fim do prazo pra sair de casa (SystemClock.elapsedRealtime; 0 = ainda não começou)
    private var ouvinteDaFrase: Ouvinte? = null // o reconhecedor da Repeat, na vez da pessoa
    private var ultimoTiqueDaCamera = 0L // do relógio da câmera ([tiqueDaCamera])
    private var olhavaAntes = false
    private var contador: ContadorDaCaminhada? = null // o relógio da caminhada, sobre os sentidos do serviço
    private var ultimoTextoDaNotificacao = "" // só manda a notificação de novo quando o texto muda
    private var tiposDoServico = 0 // os tipos do serviço que o Android deu ([mostrarNotificacao])
    private var tiposPedidos = 0 // os do último pedido ao Android, e quando foi ([atualizarTipos]: o mesmo pedido, recusado, espera)
    private var tiposPedidosEm = 0L
    private var naoEntendidos = 0 // falas seguidas da pessoa que a IA não entendeu (ruído, algo que não deu pra entender)
    private var respostasVagas = 0 // respostas enroladas dele seguidas ([Veredito.VAGO]), até o bipe ([VAGAS_ATE_O_BIPE])
    private var bipeAntesDe: String? = null // a fala da IA que toca depois do bipe do juízo, quando tocar de verdade
    private var ultimaFalaEntendida = "" // a última fala de verdade da IA: a que ela repete depois do bipe do não entendi
    private var vozNova = false // a chave "New voice", lida uma vez por alarme ([onCreate])
    private var roteiro: Roteiro? = null // o da voz nova, um por motor (null = a conversa de antes)
    private var soPergunta = false // o pedido em curso só quer a pergunta ([Lance.soPergunta])
    private var adiantada = false // voz nova: a 1ª parte da fala está gravando ou tocando, e a vez ainda não passa
    private var naFila: String? = null // a pergunta que chegou com a 1ª parte ainda tocando
    private var dita: String? = null // voz nova: a 1ª frase já na voz, de uma resposta que a IA ainda escreve
    private var calouEm = 0L // quando ele parou de fazer som, pro log dos tempos (sem texto)
    private var primeiroSomMs = 0L // de [calouEm] até a voz da IA
    private val transcricao = mutableListOf<Turno>() // a conversa de hoje, pras anotações da IA no fim ([ModeloLocal.anotar])

    private fun corrente(): List<Etapa> = _tocando.value?.corrente.orEmpty()

    private fun deTeste() = _tocando.value?.deTeste == true

    private fun atividade(): Atividade? = _etapa.value?.etapa?.atividade

    /** Publica a etapa da [posicao] (null passada a última). */
    private fun publicarEtapa() {
        _etapa.value = corrente().getOrNull(posicao)?.let { EtapaAtual(posicao, it) }
    }

    /** O motor da IA e o modelo fora da memória (a manhã não vai mais ter conversa). */
    private fun soltarIa() {
        roteiro?.let { Log.i(TAG, "Conversa: ${it.resumo()}") }
        roteiro = null
        motor?.desligar()
        motor = null
        ModeloLocal.liberar()
        Transcritor.soltar()
    }

    /**
     * Enquanto toca: empurra a retomada pra frente (se o app morrer, ela dispara e o alarme volta), avisa o Chiron que a
     * missão está viva (só daqui, com o serviço tocando: avisar antes calaria o relógio com o celular mudo) e
     * mantém o processador acordado (quem acende a tela é a AlarmeActivity).
     */
    private val renovar = object : Runnable {
        override fun run() {
            Agendador.agendarRetomada(this@AlarmeService)
            // Chamado a cada 5 s; o limite de um aviso a cada 30 s fica no AvisoAoChiron
            if (!deTeste()) Ajustes.emAndamento?.let {
                AvisoAoChiron.missaoViva(this@AlarmeService, System.currentTimeMillis(), it.desde, fora = atividadeAgora() == Atividade.WALK)
            }
            processador.acquire(RENOVAR_MS * 12)
            salvarProgresso()
            atualizarNotificacao()
            atualizarTipos()
            handler.postDelayed(this, RENOVAR_MS)
        }
    }

    /** Até quando o diagnóstico já foi gravado no arquivo (epoch, ms): o próximo serviço começa daí ([gravarDiagnostico]). */
    private var ultimaGravacao = 0L

    /** O último [Progresso] gravado: só grava de novo quando muda. */
    private var progressoGravado: Progresso? = null

    /** Grava onde a corrente está ([Ajustes.progresso]): se o app morrer ou o celular desligar, o alarme volta daqui. */
    private fun salvarProgresso() {
        val em = Ajustes.emAndamento ?: return
        val p = Progresso(
            desde = em.desde,
            etapa = posicao,
            olhadoMs = _olhado.value,
            frasesFeitas = frasesFeitas,
            conversadoMs = conversadoMs,
            extras = extras,
            andadoMs = andado,
            prazoRestanteMs = if (prazoAte == 0L) null else (prazoAte - SystemClock.elapsedRealtime()).coerceAtLeast(0),
            mortes = mortes,
            mapa = mapa,
            pelaChuva = pelaChuva,
            recusas = recusas,
            objetoMs = objetoMs,
        )
        if (p != progressoGravado) {
            Ajustes.progresso = p
            progressoGravado = p
        }
    }

    /**
     * O app voltou no meio deste alarme (morreu, ou o celular desligou): a corrente continua de onde estava, depois do
     * STOP de novo. A conversa com a IA não volta (o modelo pode ter sido o motivo): a etapa Talk vira uma caminhada.
     */
    private fun retomarProgresso(p: Progresso) {
        Log.i(TAG, "Serviço: continuando de onde parou (etapa ${p.etapa + 1}, anel ${p.olhadoMs / 1000} s, ${p.frasesFeitas} frases, ${p.conversadoMs / 1000} s de conversa, ${p.andadoMs / 1000} s andados, ${p.mortes} mortes)")
        posicao = p.etapa.coerceAtMost(corrente().size)
        publicarEtapa()
        _olhado.value = p.olhadoMs
        frasesFeitas = p.frasesFeitas
        conversadoMs = p.conversadoMs
        extras = p.extras
        andado = p.andadoMs
        mortes = p.mortes
        mapa = p.mapa
        pelaChuva = p.pelaChuva
        recusas = p.recusas
        objetoMs = p.objetoMs
        prazoAte = p.prazoRestanteMs?.let { SystemClock.elapsedRealtime() + it } ?: 0L
        progressoGravado = p
    }

    /**
     * A tela do alarme sumiu e não voltou: música de volta e tela reaberta por uma nova notificação em
     * tela cheia. A etapa e o progresso dela ficam onde estavam (com 40 min de câmera, uma ligação custaria tudo).
     */
    private val chamarDeVolta = Runnable {
        if (emSegundoPlano()) return@Runnable // o bom dia acabou durante a espera: a etapa já segue com a tela fechada
        val alarme = _tocando.value ?: return@Runnable
        Log.i(TAG, "Tela do alarme fechada: música volta e a tela reabre (anel guardado em ${_olhado.value / 1000} s)")
        religarMusica()
        notificacoes().notify(Notificacoes.ID_CHAMADA, criarNotificacao(alarme))
    }

    /** O log do app gravado num arquivo enquanto o serviço vive ([gravarDiagnostico]). */
    private var gravadorDoLog: Process? = null

    override fun onCreate() {
        super.onCreate()
        sirene = Sirene(this)
        vozNova = Ajustes.vozNova.value
        prepararVoz()
        processador = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlarmeImplacavel:tocando")
            .apply { setReferenceCounted(false) }
    }

    /**
     * A voz (falas do alarme) abre só com o celular desbloqueado desde que ligou: antes disso o
     * sintetizador não abre e os arquivos não podem ser gravados. Alarme tocando antes do primeiro
     * desbloqueio: a voz abre no desbloqueio, que a missão pede antes do STOP (EtapaDesbloquear).
     */
    private fun prepararVoz() {
        if (getSystemService(UserManager::class.java).isUserUnlocked) {
            voz = Voz(this, falasFixas())
            return
        }
        esperaDesbloqueio = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                unregisterReceiver(this)
                esperaDesbloqueio = null
                if (voz == null) voz = Voz(this@AlarmeService, falasFixas())
                // A pasta do app só existe depois do desbloqueio: o diagnóstico começa agora, com o que já houve
                if (_tocando.value != null) gravarDiagnostico()
            }
        }.also { ContextCompat.registerReceiver(this, it, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    /**
     * As falas fixas mais as primeiras frases de hoje das etapas Repeat; se a corrente tem Talk ou Walk, também as da
     * conversa e da caminhada. Se outro alarme tomar o lugar, as falas dele que faltam não estão gravadas: vão só na tela.
     */
    private fun falasFixas(): Map<String, String> {
        val alarme = Ajustes.emAndamento?.alarme
        val corrente = alarme?.corrente.orEmpty()
        val teste = alarme?.deTeste == true
        val daConversa = if (corrente.any { it.atividade == Atividade.TALK || it.atividade == Atividade.WALK }) {
            mapOf(
                FALA_DE_CONTINUAR to FALA_CONTINUAR,
                FALA_DE_NAO_NEGOCIAR to FALA_NAO_NEGOCIA,
                FALA_DE_PROCURAR to FALA_PROCURAR,
                FALA_DE_NAO_ENTENDER to FALA_NAO_ENTENDI,
            ) + corrente.map { prazoDeSair(it, teste) } // de todas: a Talk sem a IA e o Game que cai viram Walk
                .associate { FALA_DE_SAIR + it to falaDeSair(it) }
        } else {
            emptyMap()
        }
        val quantasFrases = corrente.filter { it.atividade == Atividade.REPEAT }.sumOf { meta(it, teste).toInt() }.coerceAtMost(FRASES_GRAVADAS)
        val daVozNova = if (vozNova && daConversa.isNotEmpty()) FALAS_DA_VOZ_NOVA.associateBy { idDaFrase(it) } else emptyMap()
        return FALAS_FIXAS + daConversa + daVozNova + frasesDoDia(LocalDate.now(), quantasFrases).associateBy { idDaFrase(it) }
    }

    /**
     * Enquanto um alarme toca, o log do app (a tag [TAG] e a pilha de uma queda) também vai pra um arquivo na pasta do app
     * (Android/data/com.implacavel.alarme/files/diagnostico.log, mais os antigos .1 a .4, de 1 MB cada). O log do
     * Android some quando o celular reinicia; o arquivo fica, e dá pra ler depois pelo cabo (veja o README). Começa
     * com o que o app logou desde [ultimaGravacao] (no primeiro, o último minuto), pra não repetir linhas. Antes do
     * primeiro desbloqueio a pasta não existe: começa no desbloqueio ([prepararVoz]). Sem as falas da conversa nem
     * coordenadas: o log nunca teve isso.
     */
    private fun gravarDiagnostico() {
        if (gravadorDoLog?.isAlive == true) return
        val pasta = getExternalFilesDir(null) ?: return
        val desde = maxOf(ultimaGravacao, System.currentTimeMillis() - 60_000)
        val inicio = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date(desde))
        gravadorDoLog = runCatching {
            ProcessBuilder("logcat", "-v", "time", "-s", "$TAG:V", "AndroidRuntime:E", "-T", inicio, "-f", File(pasta, "diagnostico.log").path, "-r", "1024", "-n", "4").start()
        }.onFailure { Log.w(TAG, "Serviço: não deu pra gravar o diagnóstico", it) }.getOrNull()
        ultimaGravacao = System.currentTimeMillis()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val acao = intent?.action
        if (acao in setOf(ACAO_TOCAR, ACAO_ENCERRAR_SEM_MISSAO, ACAO_DESLIGAR, ACAO_SILENCIAR, ACAO_DAR_TEMPO)) Log.i(TAG, "Serviço: comando $acao")
        val alarme = _tocando.value
        when {
            acao == ACAO_TOCAR -> iniciar()
            // Comando atrasado, de quando o alarme já tinha parado: só fecha o serviço. Com o startId: se um TOCAR veio
            // logo atrás (o App voltando um alarme interrompido), o serviço fica pra ele
            alarme == null -> pararServico(startId)
            acao == ACAO_ENCERRAR_SEM_MISSAO -> concluir(comemorar = false)
            // Nem repetindo o DESLIGAR de outro alarme (a notificação sempre traz o mesmo) dá pra fugir da corrente
            acao == ACAO_DESLIGAR -> if (_liberado.value) concluir() else if (cumprido) encerrar()
            // Desde o Android 14 dá pra arrastar a notificação pro lado; ela volta enquanto o alarme durar
            acao == ACAO_REEXIBIR -> mostrarNotificacao(alarme)
            acao == ACAO_TELA -> telaMudou(intent.getBooleanExtra(EXTRA_ABERTA, true))
            acao == ACAO_SILENCIAR -> silenciarMusica()
            // Com a tela fechada não há janela de escuta: a música fica no volume cheio
            acao == ACAO_VOLUME -> if (telaAberta) sirene.volume(intent.getFloatExtra(EXTRA_VOLUME, 1f))
            acao == ACAO_DAR_TEMPO -> foraAte = SystemClock.elapsedRealtime() + TEMPO_FORA_MS
            acao == ACAO_ONDAS -> ondas(intent.getBooleanExtra(EXTRA_LIGADAS, true))
            acao == ACAO_TROCAR_NA_CHUVA -> trocarNaChuva(intent.getStringExtra(EXTRA_ATIVIDADE))
            acao == ACAO_JOGO_FALHOU -> jogoFalhou(intent.getIntExtra(EXTRA_ETAPA, -1), intent.getStringExtra(EXTRA_MAPA))
            acao == ACAO_FOTO -> fotoTirada(intent.getIntExtra(EXTRA_ETAPA, -1), ResultadoDaFoto.valueOf(intent.getStringExtra(EXTRA_RESULTADO)!!))
            acao == ACAO_JOGAR -> jogou(intent.getIntExtra(EXTRA_ETAPA, -1), intent.getIntExtra(EXTRA_MORTES, 0), intent.getBooleanExtra(EXTRA_ANDANDO, false))
            // Os botões de etapa e de cancelar só existem na tela de um alarme de teste; um comando atrasado não mexe num alarme de verdade
            acao == ACAO_ETAPA -> if (alarme.deTeste) irPraEtapa(intent.getIntExtra(EXTRA_ETAPA, -1))
            acao == ACAO_CANCELAR_TESTE -> if (alarme.deTeste && !cumprido) {
                Log.i(TAG, "Teste: cancelado pelo botão")
                concluir(comemorar = false)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Sem a missão cumprida, a retomada continua armada no AlarmManager e o alarme volta
        Log.i(TAG, "Serviço: parou")
        handler.removeCallbacksAndMessages(null)
        notificacoes().cancel(Notificacoes.ID_CHAMADA)
        // Fechado no meio da comemoração (ex.: o Android encerrou o serviço): o volume de antes volta igual
        sirene.desligar(volumeAntes = volumeAoFim.takeIf { cumprido })
        if (cumprido) Ajustes.volumeParaDevolver = null
        esperaDesbloqueio?.let { unregisterReceiver(it) }
        voz?.desligar()
        rodadaConversa++ // notícias e IA atrasadas não chegam em ninguém
        pararEscuta()
        desligarSentidos()
        desligarCamera()
        Clima.cancelar() // um callback atrasado do clima não seta o flag depois do fim
        pararOuvinteDaFrase()
        soltarIa()
        _silenciado.value = false
        _saudando.value = false
        _comemorando.value = false
        _fotoAceita.value = false
        _duracaoMs.value = 0
        _repeticao.value = null
        _olhado.value = 0
        _conversa.value = null
        _caminhada.value = null
        _partida.value = null
        _tocando.value = null
        _etapa.value = null
        _liberado.value = false
        _chovendo.value = false
        _avisoDaEscada.value = null
        if (processador.isHeld) processador.release()
        // Um instante pras últimas linhas chegarem no arquivo
        gravadorDoLog?.let { p -> Handler(Looper.getMainLooper()).postDelayed({ p.destroy() }, 1_000) }
        super.onDestroy()
    }

    private fun iniciar() {
        val em = Ajustes.emAndamento
        // Comemorando um alarme cumprido: um comando atrasado ou outro alarme que disparou agora não
        // corta a comemoração; o outro alarme toca logo depois dela ([encerrar])
        if (cumprido) {
            mostrarNotificacao(_tocando.value ?: Alarme.teste(emptyList()))
            return
        }
        if (em == null) {
            // Missão cumprida enquanto o comando chegava. Depois de startForegroundService o Android
            // exige mostrar a notificação, mesmo pra parar em seguida
            mostrarNotificacao(Alarme.teste(emptyList()))
            pararServico()
            return
        }
        val quedas = quedasDesde(em.desde)
        val alarme = em.alarme
        _liberado.value = quedas >= LIMITE_QUEDAS
        val jaTocava = _tocando.value != null
        // Outro alarme tomou o lugar no meio ([EmAndamento.juntar]): a corrente dele começa do começo
        val trocou = jaTocava && _tocando.value?.id != alarme.id
        _tocando.value = alarme
        // Na retomada depois de uma queda a tela não está viva: a notificação leva a tela cheia
        if (!jaTocava) nasceuMuda = alarme.pulaToque && Ajustes.progresso?.desde != em.desde
        if (trocou && atividade() == Atividade.TALK && talkComecou) anotarConversa() // a conversa da corrente velha não segue: as anotações saem agora
        if (!jaTocava || trocou) esquecerManha()
        mostrarNotificacao(alarme)
        sirene.preparar(em, comeco = !jaTocava)
        // Retomada à toa, ou outro alarme disparou no meio (a foto já juntou os dois): segue de onde está
        if (jaTocava) {
            if (trocou) {
                Log.i(TAG, "Serviço: a corrente de \"${alarme.nome}\" tomou o lugar da que tocava, a música volta e ela começa do começo")
                religarMusica()
                passosAndados = 0 // o religarMusica copia os sentidos da corrente velha de volta
                metrosAndados = 0.0
                Ajustes.progresso = null
                progressoGravado = null
                prepararIa(em)
            }
            return
        }
        gravarDiagnostico()
        Log.i(TAG, "Serviço: tocando \"${alarme.nome}\" (${alarme.corrente.size} etapas, liberado=${_liberado.value}, quedas=$quedas)")
        telaAberta = !alarme.pulaToque // o teste direto não tem tela cheia: a tela conta quando a AlarmeActivity avisa (onStart)
        _silenciado.value = false
        _saudando.value = false
        _repeticao.value = null
        _conversa.value = null
        _caminhada.value = null
        _partida.value = null
        // Voltando no meio deste mesmo alarme: de onde parou, a etapa e o progresso por cima dos zeros de cima. Alarme novo: progresso nenhum
        val salvo = Ajustes.progresso
        if (salvo?.desde == em.desde) retomarProgresso(salvo) else if (salvo != null) Ajustes.progresso = null
        // O modelo começa a carregar já, com a música, pra estar pronto no fim do bom dia (se a etapa de agora é a Talk). Se o app
        // já saiu sozinho neste alarme (queda, travamento ou falta de memória), pode ter sido ele: a Talk vira caminhada
        iaBloqueada = saiuSozinhoDesde(em.desde) || Ajustes.iaTentadaEm == em.desde
        prepararIa(em)
        // Teste com "Ring first" desligado: o STOP já vem dito, sem música (só [Alarme.pulaToque]; alarme de verdade toca sempre)
        if (alarme.pulaToque) { sirene.pedirFoco(); silenciarMusica() } else sirene.tocar()
        handler.post(renovar)
    }

    /**
     * Começa a carregar o modelo da IA (se a etapa de agora é a Talk e a IA não está bloqueada) e grava que ela foi
     * tentada neste alarme ([Ajustes.iaTentadaEm]). Já carregado ou carregando, não faz nada de novo. Ainda com a música,
     * também busca as notícias e deixa a IA lendo a instrução ([ModeloLocal.aquecer], uns 9 s): no fim do bom dia, só
     * falta a abertura (uns 3 s). Sem o motor pronto no STOP, [pedirAbertura] faz tudo de novo.
     */
    private fun prepararIa(em: EmAndamento) {
        if (atividade() != Atividade.TALK || iaBloqueada || !ModeloLocal.disponivel(this)) return
        Ajustes.iaTentadaEm = em.desde
        ModeloLocal.preparar(this)
        Transcritor.preparar(this) // antes de o Gemma ocupar a memória: a regra do [ouvidoCabe] guarda a parte dele
        if (motor != null) return
        val rodada = rodadaConversa
        Noticias.buscar { manchetes, metas ->
            if (rodada != rodadaConversa || motor != null || cumprido || _silenciado.value) return@buscar
            criarMotor(manchetes, metas)?.aquecer()
        }
    }

    /**
     * O app saiu sozinho desde [desde]: as quedas de [quedasDesde] ou o Android matando por falta de memória (o
     * modelo da IA usa uns 1,5 GB). Do Android 11 em diante.
     */
    private fun saiuSozinhoDesde(desde: Long): Boolean = saidasDesde(desde, faltaDeMemoria = true) > 0

    /** Quedas do app (erro, erro nativo ou travamento) desde [desde]. O Android só conta isso do 11 em diante. */
    private fun quedasDesde(desde: Long): Int = saidasDesde(desde, faltaDeMemoria = false)

    /** Saídas do app desde [desde] por queda (erro, erro nativo, travamento) e, com [faltaDeMemoria], também por ela. */
    private fun saidasDesde(desde: Long, faltaDeMemoria: Boolean): Int {
        if (Build.VERSION.SDK_INT < 30) return 0
        val quedas = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR)
        val motivos = if (faltaDeMemoria) quedas + ApplicationExitInfo.REASON_LOW_MEMORY else quedas
        return getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(packageName, 0, 0)
            .count { it.processName == packageName && it.timestamp > desde && it.reason in motivos } // o processo isolado do WebView também vem na lista
    }

    private fun telaMudou(aberta: Boolean) {
        if (cumprido) return
        Log.i(TAG, "Tela do alarme: ${if (aberta) "aberta" else "fechada"}")
        telaAberta = aberta
        handler.removeCallbacks(chamarDeVolta)
        if (aberta) {
            notificacoes().cancel(Notificacoes.ID_CHAMADA)
            atualizarTipos() // uma permissão dada nas Configurações, com a tela de volta na frente
        } else if (emSegundoPlano()) {
            // A conversa e a caminhada são do serviço (microfone, GPS e passos): seguem com a tela fechada, e a
            // pessoa pode usar outro app. A notificação mostra onde está e traz a tela de volta num toque
            Log.i(TAG, "Tela do alarme fechada: a ${if (_conversa.value != null) "conversa" else if (_caminhada.value != null) "caminhada" else "câmera"} segue em segundo plano")
            atualizarNotificacao()
        } else {
            sirene.volume(1f)
            // Quem foi desbloquear o celular ou liberar a câmera ganha um tempo (a música não para por isso)
            val espera = maxOf(TELA_FECHADA_MS, foraAte - SystemClock.elapsedRealtime())
            handler.postDelayed(chamarDeVolta, espera)
        }
    }

    /**
     * A etapa de agora vive no serviço e segue com a tela fechada: depois do bom dia, a câmera, as frases, a conversa e a
     * caminhada. A música e o bom dia ainda chamam a tela.
     */
    private fun emSegundoPlano(): Boolean = _silenciado.value && !_saudando.value && !cumprido

    /**
     * A pessoa disse "stop": a música para e a voz dá bom dia ([textoDaSaudacao]); [PAUSA_DEPOIS_DA_SAUDACAO_MS]
     * depois que ela termina, [anunciarInicio] e a etapa de agora ([comecarEtapa]). Sem voz, só a pausa e o bipe. Se a
     * etapa é a Talk, enquanto a voz fala chegam as notícias e a abertura da IA ([pedirAbertura]); se é a Talk ou a
     * Walk, o GPS já acerta a mira. No teste direto ([Alarme.pulaToque]) não há música nem bom dia: a etapa começa já.
     */
    private fun silenciarMusica() {
        if (cumprido) return
        if (_silenciado.value) return // toque repetido no botão, ou o mesmo STOP chegando de novo
        sirene.calar()
        _silenciado.value = true
        _saudando.value = true
        val atividade = atividade()
        if (atividade == Atividade.TALK) pedirAbertura()
        if (atividade == Atividade.TALK || atividade == Atividade.WALK) ligarSentidos()
        // Com a tela do alarme na frente, o serviço ganha os tipos "location" e "microphone": é agora que o Android
        // deixa, e com eles a conversa e a caminhada seguem com a tela fechada
        _tocando.value?.let { mostrarNotificacao(it) }
        // Do bom dia ao fim da conversa, o alto-falante não dorme: a fala depois de um silêncio começaria baixinha
        if (atividade == Atividade.TALK) sirene.manterAcordado(true)
        if (_tocando.value?.pulaToque == true) { // sem bom dia: a etapa começa já
            handler.post(comecarAtividade)
            return
        }
        handler.postDelayed(comecarAtividade, SAUDACAO_MAX_MS)
        val falar: (File?) -> Unit = { arquivo ->
            if (_saudando.value) sirene.falar(arquivo) { handler.postDelayed(anunciarInicio, PAUSA_DEPOIS_DA_SAUDACAO_MS) }
        }
        voz?.gravar("saudacao_${++rodadas}", textoDaSaudacao(LocalTime.now()), falar) ?: falar(null)
    }

    /** A saudação acabou (ou foi cortada): nem o prazo dela nem o anúncio do começo valem mais. */
    private fun fimDaSaudacao() {
        handler.removeCallbacks(comecarAtividade)
        handler.removeCallbacks(anunciarInicio)
        _saudando.value = false
    }

    /** Fim da pausa depois do bom dia: se a etapa é a Camera, "Activity starting now" e o bipe positivo; senão, a etapa começa já. */
    private val anunciarInicio: Runnable = Runnable {
        if (!_saudando.value) return@Runnable
        if (atividade() != Atividade.CAMERA) return@Runnable comecarAtividade.run()
        sirene.falar(voz?.fixa(FALA_DO_INICIO)) {
            if (_saudando.value) sirene.positivo { comecarAtividade.run() }
        }
    }

    /** Fim da saudação: a tela passa pra etapa de agora. Também é o prazo ([SAUDACAO_MAX_MS]) se a voz travar. */
    private val comecarAtividade: Runnable = Runnable {
        if (!_saudando.value) return@Runnable
        Log.i(TAG, "Corrente: saudação feita, começa a etapa ${posicao + 1} de ${corrente().size}")
        fimDaSaudacao()
        comecarEtapa()
    }

    /** Começa a etapa de agora ([etapa]); passada a última (ou numa corrente vazia), a comemoração. */
    private fun comecarEtapa() {
        val atual = _etapa.value ?: return concluir(comemorar = true)
        Log.i(TAG, "Corrente: etapa ${atual.indice + 1} de ${corrente().size}, ${atual.etapa.atividade} ${atual.etapa.valor}")
        if (atual.etapa.atividade != Atividade.WALK) sirene.manterAcordado(atual.etapa.atividade == Atividade.TALK)
        iniciarEscada()
        when (atual.etapa.atividade) {
            Atividade.CAMERA -> comecarCamera()
            Atividade.PHOTO -> comecarObjeto(atual.etapa)
            Atividade.REPEAT -> iniciarRepeticao()
            Atividade.TALK -> iniciarTalk()
            Atividade.WALK -> irPraCaminhada()
            Atividade.GAME -> comecarJogo()
        }
    }

    /** Sem o objeto, sem a permissão, ou se o app já caiu ou foi morto sem memória neste alarme (a rede é nativa e pesada), nem começa. */
    private fun comecarObjeto(etapa: Etapa) {
        val em = Ajustes.emAndamento
        if (Objetos.achar(etapa.objeto) == null || !Poder.CAMERA.liberado(this) || em != null && saiuSozinhoDesde(em.desde)) return desistirDoObjeto()
        handler.reagendar(tiqueDoObjeto, 1_000)
    }

    private val tiqueDoObjeto = object : Runnable {
        override fun run() {
            objetoMs += 1_000
            if (desisteDoObjeto(recusas, objetoMs)) desistirDoObjeto() else handler.postDelayed(this, 1_000)
        }
    }

    private val depoisDoObjeto = Runnable { proximaEtapa() }

    private fun fotoTirada(etapa: Int, resultado: ResultadoDaFoto) {
        // um aviso atrasado (outra etapa, a música de volta) não vale
        if (atividade() != Atividade.PHOTO || etapa != posicao || !_silenciado.value || _saudando.value || _fotoAceita.value) return
        fez = true
        when (resultado) {
            ResultadoDaFoto.RECONHECEU -> {
                Log.i(TAG, "Object: reconhecida")
                handler.removeCallbacks(tiqueDoObjeto)
                _fotoAceita.value = true
                handler.postDelayed(depoisDoObjeto, TEMPO_DO_RECONHECIDO_MS)
            }
            ResultadoDaFoto.RECUSOU -> if (desisteDoObjeto(++recusas, objetoMs)) desistirDoObjeto() else salvarProgresso()
            ResultadoDaFoto.DEFEITO -> desistirDoObjeto()
        }
    }

    /** A etapa Object não vai sair: viram frases, e o alarme nunca fica preso nela. */
    private fun desistirDoObjeto() {
        Log.w(TAG, "Object: $recusas recusas, ${objetoMs / 1000} s; vira ${NO_LUGAR_DO_OBJETO.valor} frases")
        handler.removeCallbacks(tiqueDoObjeto)
        substituirEtapa(NO_LUGAR_DO_OBJETO)
        comecarEtapa()
    }

    /** A etapa de agora está cumprida: ela para e a próxima começa do zero. */
    private fun proximaEtapa() {
        if (cumprido) return
        // O GPS segue ligado se vem outra Talk ou Walk (a mira já está acertada)
        val proxima = corrente().getOrNull(posicao + 1)?.atividade
        pausarEtapa(desligarGps = proxima != Atividade.TALK && proxima != Atividade.WALK)
        // Walk atrás de Walk, ou de uma Talk que pode virar Walk (sem a IA, [semIa]): ele já saiu de casa, o prazo e a fala de sair não se repetem
        val prazo = prazoAte.takeIf { _etapa.value?.etapa?.atividade == Atividade.WALK && (proxima == Atividade.WALK || proxima == Atividade.TALK) } ?: 0L
        posicao++
        zerarProgresso()
        prazoAte = prazo
        publicarEtapa()
        salvarProgresso()
        comecarEtapa()
    }

    /**
     * A etapa de agora vira [nova] (a Talk sem a IA, ou a Walk que a chuva trocou, o Game que caiu): a corrente do alarme em andamento muda,
     * também na foto gravada, e o progresso da etapa zera.
     */
    private fun substituirEtapa(nova: Etapa) {
        val alarme = _tocando.value ?: return
        val novo = alarme.copy(corrente = alarme.corrente.toMutableList().also { it[posicao] = nova })
        Ajustes.emAndamento = Ajustes.emAndamento?.copy(alarme = novo)
        _tocando.value = novo
        zerarProgresso()
        publicarEtapa()
        salvarProgresso() // persiste a troca já: se o app morrer, a retomada volta na etapa nova
    }

    /**
     * O relógio da etapa Camera, a cada [PASSO_DA_CAMERA_MS], com a música calada: vale o quadro atual da câmera do serviço
     * ([leituraDaCamera]; um quadro velho, câmera travada, é sem rosto); o anel ([olhado]) sobe só olhando;
     * olhando é fazer a atividade ([fez]), o que zera a escada de bipes; com a meta, a etapa acaba.
     */
    private val tiqueDaCamera = object : Runnable {
        override fun run() {
            handler.postDelayed(this, PASSO_DA_CAMERA_MS)
            val etapa = _etapa.value ?: return
            val agora = SystemClock.elapsedRealtime()
            val passo = agora - ultimoTiqueDaCamera
            ultimoTiqueDaCamera = agora
            if (!_silenciado.value || _saudando.value || etapa.etapa.atividade != Atividade.CAMERA || cumprido) return
            val l = _leituraDaCamera.value
            // SEM_CAMERA é defeito e fica: reabrir tiraria da tela o botão de desligar
            if (_camera.value != null && l.leitura != Leitura.SEM_CAMERA && agora - l.quando > CAMERA_MUDA_MS) {
                Log.w(TAG, "Câmera: aberta e sem leitura há mais de ${CAMERA_MUDA_MS / 1000} s, abre de novo")
                desligarCamera()
                comecarCamera()
                return
            }
            val velha = agora - l.quando > QUADRO_VELHO_MS
            val leitura = if (velha) Leitura.SEM_ROSTO else l.leitura
            // Vale o quadro atual: tirou o rosto ou fechou os olhos, o anel para na hora
            val olhando = leitura == Leitura.OLHANDO
            if (olhando) fez = true
            val meta = meta(etapa.etapa, deTeste())
            val antes = _olhado.value
            if (olhando != olhavaAntes) {
                val olho = if (velha) "" else l.olhoAberto?.let { ", olho ${porcento(it)}%" }.orEmpty()
                Log.i(TAG, "Câmera: ${if (olhando) "olhando" else "parou de olhar ($leitura)"}$olho, anel ${antes * 100 / meta}%")
            }
            val depois = minOf(avancarOlhar(antes, olhando, passo), maxOf(meta, antes))
            _olhado.value = depois
            // A cada 10 min completos, a voz avisa ("10 minutes passed")
            marcoCompletado(antes, depois, meta)?.let { minutos ->
                Log.i(TAG, "Câmera: $minutos min")
                voz?.gravar("minutos_${++rodadas}", falaDosMinutos(minutos)) { sirene.falarDepoisDeAcordar(it) }
            }
            olhavaAntes = olhando
            if (depois >= meta) {
                Log.i(TAG, "Câmera: anel completo, etapa cumprida")
                proximaEtapa()
            }
        }
    }

    /** A câmera da etapa e o relógio dela começam. */
    private fun comecarCamera() {
        handler.removeCallbacks(tiqueDaCamera)
        ultimoTiqueDaCamera = SystemClock.elapsedRealtime()
        olhavaAntes = false
        handler.post(tiqueDaCamera)
        ligarCamera()
    }

    /**
     * Abre a câmera do serviço, se a permissão está dada; sem ela, tenta de novo a cada segundo (a tela pede). Dada no
     * meio, o tipo "camera" do serviço vem primeiro ([atualizarTipos]); com a tela fechada e sem ele, espera a tela.
     */
    private fun ligarCamera() {
        if (_camera.value != null || cumprido) return
        handler.removeCallbacks(relerCamera)
        if (Poder.CAMERA.liberado(this)) atualizarTipos()
        if (!Poder.CAMERA.liberado(this) || !telaAberta && !cameraComTelaFechada()) {
            handler.postDelayed(relerCamera, RELER_LOCALIZACAO_MS)
            return
        }
        val c = CameraDaMissao(this) { leitura, aberto ->
            _leituraDaCamera.value = LeituraDaCamera(leitura, aberto, SystemClock.elapsedRealtime())
        }
        _leituraDaCamera.value = LeituraDaCamera(Leitura.SEM_ROSTO, null, SystemClock.elapsedRealtime()) // o prazo da câmera muda conta da abertura
        _camera.value = c
        c.ligar()
    }

    private val relerCamera = Runnable { if (_silenciado.value && atividade() == Atividade.CAMERA) ligarCamera() }

    /** Fecha a câmera do serviço e para o relógio dela (a música voltou, a etapa acabou, ou o alarme acabou). */
    private fun desligarCamera() {
        handler.removeCallbacks(relerCamera)
        handler.removeCallbacks(tiqueDaCamera)
        _camera.value?.desligar()
        _camera.value = null
        _leituraDaCamera.value = LeituraDaCamera(Leitura.SEM_ROSTO, null, 0L)
    }

    /** O reconhecedor das frases, se estava ouvindo, para. */
    private fun pararOuvinteDaFrase() {
        handler.removeCallbacks(comecarVez)
        ouvinteDaFrase?.parar()
        ouvinteDaFrase = null
    }

    /** A vez da pessoa repetir a frase: do microfone aberto, do primeiro texto ouvido ou, no máximo, de [ESPERA_DO_MICROFONE_MS]. */
    private val comecarVez = Runnable {
        val v = _repeticao.value?.takeIf { !it.suaVez && ouvinteDaFrase != null } ?: return@Runnable
        _repeticao.value = v.copy(suaVez = true)
        vezComecou = SystemClock.elapsedRealtime()
    }

    /**
     * Começa a etapa Repeat: o bipe leve, a voz diz [FALA_REPETIR] e, [PAUSA_ANTES_DAS_FRASES_MS] depois, começam as
     * frases (as que as Repeat de antes não pegaram, [frasesDaEtapa]). Voltando depois da música, continua da frase em
     * que parou ([frasesFeitas]), sem o aviso.
     */
    private fun iniciarRepeticao() {
        val atual = _etapa.value ?: return
        frases = frasesDaEtapa(corrente(), atual.indice, deTeste(), LocalDate.now())
        Log.i(TAG, "Frases: ${frases.size}, a partir da ${frasesFeitas + 1}")
        val rodada = ++rodadaRepeticao
        if (frasesFeitas >= frases.size) return proximaEtapa()
        _repeticao.value = Repeticao(frase = "", numero = frasesFeitas, total = frases.size, suaVez = false)
        if (frasesFeitas > 0) return falarFrase(frasesFeitas)
        sirene.leve {
            sirene.falar(voz?.fixa(FALA_DE_REPETIR)) {
                if (rodada == rodadaRepeticao) handler.postDelayed({ if (rodada == rodadaRepeticao) falarFrase(0) }, PAUSA_ANTES_DAS_FRASES_MS)
            }
        }
    }

    /** A voz fala a frase [i] (a tela também mostra); quando termina, o microfone abre pra pessoa repetir. */
    private fun falarFrase(i: Int) {
        val rodada = rodadaRepeticao
        val frase = frases[i]
        _repeticao.value = Repeticao(frase, numero = i + 1, total = frases.size, suaVez = false)
        val dita: (File?) -> Unit = { arquivo ->
            if (rodada == rodadaRepeticao) {
                sirene.falar(arquivo) {
                    if (rodada == rodadaRepeticao) ouvirFrase(frase, rodada)
                }
            }
        }
        // As primeiras já estão gravadas; as de uma Repeat grande gravam na vez delas
        voz?.fixa(idDaFrase(frase))?.let(dita) ?: voz?.gravar("${idDaFrase(frase)}_${++rodadas}", frase, dita) ?: dita(null)
    }

    /**
     * A pessoa repete a [frase]: o reconhecedor do serviço escuta em inglês até ela repetir ([repetiu]), e a vez dela
     * ([comecarVez]) começa com o microfone aberto; a tela mostra o que ele ouve ([Repeticao.ouvido]). Falar (mesmo sem acertar a frase) é o "fazendo" da Repeat: zera a escada de
     * bipes até o prazo da frase. Sem reconhecimento de voz (ex.: inglês sem internet), a etapa é pulada. Mora no serviço pra Repeat
     * seguir com a tela fechada.
     */
    private fun ouvirFrase(frase: String, rodada: Int) {
        pararOuvinteDaFrase()
        // As falas se juntam: uma pausa no meio da frase não perde as palavras já ditas
        val ouvinte = Ouvinte(
            this, "frase", aceita = { repetiu(frase, it) },
            onOuviu = { ouvido ->
                if (rodada != rodadaRepeticao) return@Ouvinte
                comecarVez.run() // sem a vez, a frase aceita seria ignorada em [repetiuFrase] e a etapa não acabaria
                _repeticao.value = _repeticao.value?.copy(ouvido = ouvido)
                // Falar na vez dele é fazer a Repeat, até o prazo da frase; o balanço não é fala
                if (_repeticao.value?.suaVez == true && !sirene.balancando && SystemClock.elapsedRealtime() - vezComecou < PRAZO_FRASE_MS) fez = true
            },
            onAceito = { if (rodada == rodadaRepeticao) repetiuFrase() },
            onIndisponivel = {
                if (rodada == rodadaRepeticao && _repeticao.value != null && !cumprido) {
                    Log.w(TAG, "Frases: sem reconhecimento de voz, a etapa é pulada")
                    pararOuvinteDaFrase()
                    proximaEtapa()
                }
            },
            idioma = "en-US", juntar = true, onPronto = comecarVez::run,
        )
        // Antes de começar: ele pode avisar na hora que não há reconhecimento, e o [pararOuvinteDaFrase] desfaz os dois
        ouvinteDaFrase = ouvinte
        handler.reagendar(comecarVez, ESPERA_DO_MICROFONE_MS)
        ouvinte.comecar()
    }

    /** A pessoa repetiu a frase da vez: o "plim" e a próxima frase, ou o fim da etapa depois da última. */
    private fun repetiuFrase() {
        val v = _repeticao.value?.takeIf { it.suaVez } ?: return
        Log.i(TAG, "Frases: ${v.numero} de ${frases.size} repetida")
        pararOuvinteDaFrase()
        frasesFeitas = v.numero
        _repeticao.value = v.copy(suaVez = false)
        val rodada = rodadaRepeticao
        sirene.acerto {
            if (rodada != rodadaRepeticao) return@acerto
            if (v.numero < frases.size) falarFrase(v.numero) else proximaEtapa()
        }
    }

    /** Música de volta no volume cheio; se estava calada, a corrente volta pra tela do STOP. A etapa e o progresso dela não mudam aqui. */
    private fun religarMusica() {
        if (cumprido) return
        // No meio da saudação: ela para (a música cala a fala) e a etapa não começa
        fimDaSaudacao()
        // A etapa para; a posição e o progresso ficam pra depois do STOP. Antes dele não há etapa, só a IA se preparando, que segue
        if (_silenciado.value) pausarEtapa()
        sirene.manterAcordado(false)
        if (_silenciado.value) {
            _silenciado.value = false
            sirene.tocar()
        } else {
            sirene.volume(1f)
        }
        // Com a tela fechada (a etapa seguia em segundo plano), a música de volta pede a tela: só nela se diz STOP
        if (!telaAberta) _tocando.value?.let { notificacoes().notify(Notificacoes.ID_CHAMADA, criarNotificacao(it)) }
    }

    // ---------------------------------------------------------------------------------------------------------
    // As etapas Talk e Walk: a conversa com a IA (o valor da Talk em minutos de conversa pura) e a caminhada (o prazo pra
    // sair, o preparo dela, e o valor da Walk em minutos andando), só a chuva oferece trocar a caminhada. Tudo pelos relógios daqui: a IA só
    // produz o texto das falas e nunca encurta, pausa ou acaba nada.

    /**
     * No STOP (ou, no meio da corrente, na hora): pede a abertura da IA (o motor já pronto desde a música, [prepararIa], ou,
     * sem ele, busca as notícias e as metas e cria um). Sem a IA ([ModeloLocal.disponivel]), não busca nada: a etapa Talk
     * vira caminhada ([decidirTalk]). Com a conversa já aberta (a música voltou no meio), também não.
     */
    private fun pedirAbertura() {
        if (talkComecou || aberturaPedida) return
        aberturaPedida = true
        abertura = null
        aberturaChegou = false
        if (iaBloqueada || !ModeloLocal.disponivel(this)) {
            Log.i(TAG, "Conversa: ${if (iaBloqueada) "o app já caiu neste alarme" else "sem a IA no celular"}, a etapa vira caminhada")
            soltarIa()
            aberturaChegou = true // sem abertura: o [decidirTalk] escolhe a caminhada
            return
        }
        Ajustes.emAndamento?.let { Ajustes.iaTentadaEm = it.desde }
        val rodada = rodadaConversa
        val pedir = { ia: ModeloLocal ->
            ia.abrir { fala ->
                if (rodada == rodadaConversa) {
                    abertura = fala
                    aberturaChegou = true
                    if (esperandoAbertura) decidirTalk()
                }
            }
        }
        motor?.let { return pedir(it) }
        ModeloLocal.preparar(this)
        Noticias.buscar { manchetes, metas ->
            if (rodada != rodadaConversa) return@buscar
            val ia = criarMotor(manchetes, metas)
            if (ia == null) { // o motor não abriu: sem abertura, só a caminhada
                aberturaChegou = true
                if (esperandoAbertura) decidirTalk()
                return@buscar
            }
            pedir(ia)
        }
    }

    /**
     * O motor da IA desta manhã, com a instrução feita das [manchetes], das [metas], do que o dono contou de si e das
     * anotações da última conversa, se ainda valem ([Ajustes.memoriaDaIaValida]); null sem o modelo. Quando ela pede uma busca, a tela
     * mostra o que ela procura e a voz avisa ([FALA_PROCURAR]), pra espera não parecer travada.
     */
    private fun criarMotor(manchetes: List<String>, metas: String): ModeloLocal? {
        if (!ModeloLocal.disponivel(this)) return null
        val memoria = Ajustes.memoriaDaIaValida() // só a última conversa, e só por um dia
        roteiro = if (vozNova) Roteiro(memoria.lines() + metas.lines() + manchetes) else null
        val palavras = listaDePalavras(Ajustes.palavras.value)
        val instrucao = if (vozNova) instrucaoNova(LocalTime.now(), Ajustes.sobreMim.value, palavras)
            else instrucaoDoTreinador(manchetes, metas, LocalTime.now(), Ajustes.sobreMim.value, memoria, palavras)
        val ia = ModeloLocal(this, instrucao, if (vozNova) aberturaNova(metas, memoria) else pedidoDeAbertura(manchetes, memoria))
        // O mesmo motor segue depois de a música voltar (a rodada muda): basta a conversa estar esperando a IA
        ia.aoProcurar = { consulta ->
            val c = _conversa.value
            // Com a 1ª frase já na voz, ou numa troca (a voz ainda fala), a fala da busca a cortaria
            if (motor === ia && c != null && c.pensando && dita == null && !soPergunta) {
                Log.i(TAG, "Conversa: a IA está procurando na internet")
                _conversa.value = c.copy(procurando = consulta)
                falarNaConversa(voz?.fixa(FALA_DE_PROCURAR)) {}
            }
        }
        motor = ia
        return ia
    }

    /**
     * Começa a etapa Talk (depois do bom dia): a conversa já aberta (a música voltou no meio) retoma; senão a tela mostra "Thinking…"
     * até a abertura da IA chegar, o máximo de [PREPARO_MAX_MS] com o motor preparado, ou [VOLTA_MAX_MS] sem ele (carrega o
     * modelo agora). Sem a abertura até lá, a etapa vira caminhada.
     */
    private fun iniciarTalk() {
        if (talkComecou) return abrirConversa(null)
        pedirAbertura()
        _conversa.value = Conversa(falaDaIa = "", suaVez = false, pensando = true, conversadoMs = conversadoMs, metaMs = metaDaConversa())
        if (aberturaChegou) return decidirTalk()
        esperandoAbertura = true
        handler.postDelayed(esperaDaDecisao, if (motor == null) VOLTA_MAX_MS else PREPARO_MAX_MS)
    }

    /** A abertura da IA não chegou a tempo: a etapa vira caminhada. */
    private val esperaDaDecisao = Runnable {
        if (!esperandoAbertura) return@Runnable
        Log.w(TAG, "Conversa: a abertura da IA não chegou a tempo")
        rodadaConversa++ // o que chegar atrasado não vale mais
        aberturaChegou = true
        abertura = null
        decidirTalk()
    }

    /** A etapa Talk começou e a abertura da IA está na mão (ou a certeza de que ela não vem): a conversa abre, ou a etapa vira caminhada. */
    private fun decidirTalk() {
        handler.removeCallbacks(esperaDaDecisao)
        esperandoAbertura = false
        val primeira = abertura ?: return semIa()
        talkComecou = true
        abrirConversa(primeira)
    }

    /** Sem a IA (não abriu, não chegou a tempo, o app caiu): a etapa Talk vira uma Walk com os mesmos minutos. */
    private fun semIa() {
        val atual = _etapa.value ?: return
        Log.i(TAG, "Conversa: sem a IA, a Talk de ${atual.etapa.valor} min vira Walk")
        rodadaConversa++
        soltarIa()
        _conversa.value = null
        val prazo = prazoAte // o da Walk de antes, se a Talk veio atrás de uma ([proximaEtapa]); senão 0
        substituirEtapa(walkNoLugar(corrente(), posicao, atual.etapa.valor))
        prazoAte = prazo
        comecarEtapa()
    }

    /** Quanto de conversa a etapa Talk pede agora: a meta dela, mais o tempo extra se a pessoa quis continuar. */
    private fun metaDaConversa() = (_etapa.value?.let { meta(it.etapa, deTeste()) } ?: 0L) + extras * extraDaConversa(deTeste())

    /**
     * A conversa começa com a [primeira] fala da IA ou, sem ela, volta depois da música, com a IA retomando
     * ([ModeloLocal.retomar]). A [escuta] liga já, e fica ligada até a conversa acabar ou a música voltar.
     */
    private fun abrirConversa(primeira: String?) {
        Log.i(TAG, "Conversa: ${if (primeira != null) "começa" else "volta"}, ${conversadoMs / 1000} s de ${metaDaConversa() / 1000}")
        falhas = 0
        largarAdiantada()
        _conversa.value = Conversa(falaDaIa = "", suaVez = false, pensando = true, conversadoMs = conversadoMs, metaMs = metaDaConversa())
        if (Build.VERSION.SDK_INT < 33) return terminarConversa("o reconhecimento de voz da conversa pede o Android 13")
        val rodada = rodadaConversa
        escuta?.parar()
        escuta = Escuta(
            this,
            onSom = { comecou, db ->
                if (rodada == rodadaConversa) {
                    somNaConversa(comecou, db)
                    transcreverAVez(parou = !comecou)
                }
            },
            onTexto = { if (rodada == rodadaConversa) textoNaConversa(it) },
            onIndisponivel = { if (rodada == rodadaConversa) terminarConversa("sem reconhecimento de voz") },
            palavras = listaDePalavras(Ajustes.palavras.value),
        ).also { if (!it.comecar()) return }
        Transcritor.preparar(this)
        ultimoTique = SystemClock.elapsedRealtime()
        handler.reagendar(tiqueDaConversa, TIQUE_CONVERSA_MS)
        if (primeira != null) {
            val abertura = vereditoDaFala(primeira).second // a abertura não julga ninguém
            // No 3º "não entendi" seguido, é ela que volta (a pergunta de abertura), e não outro "não entendi"
            ultimaFalaEntendida = abertura
            naoEntendidos = 0
            respostasVagas = 0
            return if (roteiro == null) falarDaIa(abertura) else iaRespondeu(abertura) // a voz nova confere até a 1ª pergunta
        }
        val ia = motor ?: return terminarConversa("sem a IA")
        pedirAIa { ia.retomar(it) }
    }

    /**
     * O relógio da conversa, a cada [TIQUE_CONVERSA_MS]: soma o tempo de conversa pura ([conversaAnda]: a voz da
     * IA tocando, ou a pessoa falando), sem zerar nada nem trazer a música. Na pergunta "quer continuar?", sem
     * relógio: calado por [SILENCIO_CONVERSA_MS], vale como não.
     */
    private val tiqueDaConversa = object : Runnable {
        override fun run() {
            val c = _conversa.value ?: return
            val agora = SystemClock.elapsedRealtime()
            val passo = agora - ultimoTique
            ultimoTique = agora
            handler.postDelayed(this, TIQUE_CONVERSA_MS)
            val calado = agora - _ultimaFala.value
            if (c.perguntandoSeContinua) {
                if (c.suaVez && calado >= SILENCIO_CONVERSA_MS) terminarConversa("${SILENCIO_CONVERSA_MS / 1000} s sem responder se quer continuar")
                return
            }
            conversadoMs = avancarConversa(conversadoMs, conversaAnda(iaFalando, c.suaVez, agora - vezDaConversa, agora - ouvidoEm), passo)
            if (conversadoMs != c.conversadoMs) _conversa.value = c.copy(conversadoMs = conversadoMs)
        }
    }

    /** Pede a próxima fala da IA ([pedido] chama o motor); enquanto ela não vem, a tela mostra "pensando" e o relógio para. */
    private fun pedirAIa(prazoMs: Long = RESPOSTA_IA_MAX_MS, pedido: PedidoDaIa) {
        if (falhas == 0) esperaDesde = SystemClock.elapsedRealtime() // fala nova: a espera conta daqui (pedir de novo não recomeça)
        ultimoPedido = pedido
        // Com a resposta segurada (ele fez um som), pedir de novo não tira a vez dele. A busca da fala anterior não vale mais
        if (provisoria?.segurada != true) _conversa.value = _conversa.value?.copy(suaVez = false, pensando = true, procurando = "")
        val rodada = rodadaConversa
        val este = ++pedidosDaIa
        val vale = { rodada == rodadaConversa && este == pedidosDaIa } // só a primeira de resposta e prazo conta
        dita = null
        // O motor promete responder em [RESPOSTA_IA_MAX_MS]; se não cumprir, o serviço não fica preso em "Pensando…"
        limitarEspera(prazoMs)
        pedido { fala ->
            if (vale()) {
                pedidosDaIa++
                iaRespondeu(fala)
            }
        }
    }

    /** O pedido em curso sem resposta em [prazoMs] fica pra trás. */
    private fun limitarEspera(prazoMs: Long) {
        val rodada = rodadaConversa
        val este = pedidosDaIa
        handler.postDelayed({
            if (rodada == rodadaConversa && este == pedidosDaIa) {
                pedidosDaIa++
                motor?.cancelar()
                iaRespondeu(null)
            }
        }, prazoMs)
    }

    /** A pessoa disse [texto]: vai pra IA. */
    private fun responderNaIa(texto: String) {
        val ia = motor ?: return terminarConversa("sem a IA")
        pedirAIa { ia.responder(texto, it) }
    }

    /**
     * A resposta da IA: a [fala] vai pra voz. Sem ela (o motor pode já ter tentado de novo), pede o mesmo outra
     * vez; na [FALHAS_DA_IA_ATE_DESISTIR]ª seguida, ou com [RESPOSTA_IA_MAX_MS] de espera por esta fala (somando
     * os pedidos de novo), a conversa acaba antes e a manhã segue.
     */
    private fun iaRespondeu(fala: String?) {
        val r = roteiro
        val jaDita = dita
        dita = null
        // Com a 1ª frase já dita, falha ou demora não pede tudo de novo: vem a pergunta de reserva
        if (r != null && (soPergunta || jaDita != null && fala == null)) {
            soPergunta = false
            falhas = 0
            return jogar(r.daResposta(fala))
        }
        if (fala != null) {
            falhas = 0
            val (veredito, corpo) = vereditoDaFala(fala)
            if (jaDita == null && naoEntendeu(corpo)) return naoEntendido()
            naoEntendidos = 0
            ultimaFalaEntendida = corpo
            if (jaDita != null) provisoria?.chegou = true
            if (r != null && (corpo != FALA_NAO_NEGOCIA || jaDita != null)) {
                return jogar(if (corpo == FALA_NAO_NEGOCIA) Lance(corpo) else r.conferir(veredito, corpo, jaDita.orEmpty()))
            }
            // O juízo da IA sobre a resposta dele ([bipeDoJuizo]): enrolou duas vezes seguidas, ou respondeu algo péssimo,
            // e a fala dela (já com o xingamento) vem depois de um bipe leve pra médio, quando ela for tocar de verdade
            val (bipa, vagas) = bipeDoJuizo(veredito, respostasVagas)
            respostasVagas = vagas
            if (veredito != Veredito.BOM) Log.i(TAG, "Conversa: a IA julgou a resposta dele ${veredito.name.lowercase()}${if (bipa) ", com bipe" else ""}")
            bipeAntesDe = if (bipa) corpo else null
            return falarDaIa(corpo)
        }
        falhas++
        val esperou = SystemClock.elapsedRealtime() - esperaDesde
        if (falhas >= FALHAS_DA_IA_ATE_DESISTIR || esperou >= RESPOSTA_IA_MAX_MS) {
            return terminarConversa("a IA não respondeu ($falhas vezes seguidas, ${esperou / 1000} s)")
        }
        Log.w(TAG, "Conversa: a IA não respondeu ($falhas de $FALHAS_DA_IA_ATE_DESISTIR), pede de novo")
        ultimoPedido?.let { pedirAIa(pedido = it) }
    }

    /**
     * A IA não entendeu o que a pessoa disse ([naoEntendeu]: ruído, português, o reconhecedor errou feio): sai a frase
     * fixa [FALA_NAO_ENTENDI], e a fala dela some das anotações. Na [NAO_ENTENDIDOS_ATE_O_BIPE]ª seguida, um bipe leve
     * pra médio ([BIPE_DO_NAO_ENTENDI]) pra acordar, e a IA repete a última fala que ela entendeu: a pergunta volta.
     */
    private fun naoEntendido() {
        naoEntendidos++
        if (transcricao.lastOrNull()?.daIa == false) transcricao.removeAt(transcricao.lastIndex)
        if (naoEntendidos < NAO_ENTENDIDOS_ATE_O_BIPE) {
            Log.i(TAG, "Conversa: a IA não entendeu ($naoEntendidos de $NAO_ENTENDIDOS_ATE_O_BIPE)")
            return falarDaIa(FALA_NAO_ENTENDI)
        }
        Log.i(TAG, "Conversa: $naoEntendidos falas sem entender, bipe e a IA repete a última pergunta")
        naoEntendidos = 0
        val repete = roteiro?.pergunta?.ifEmpty { null } ?: ultimaFalaEntendida.ifEmpty { FALA_NAO_ENTENDI }
        val rodada = rodadaConversa
        val vez = vezDaIa // ele falou de novo durante o bipe ([descartarResposta]): a pergunta velha não toca no meio da vez dele
        val bipe = sirene.bipe(BIPE_DO_NAO_ENTENDI)
        if (Build.VERSION.SDK_INT >= 33) escuta?.surdoPor(bipe + ATRASO_DO_BIPE_MS)
        handler.postDelayed({ if (rodada == rodadaConversa && vez == vezDaIa && _conversa.value != null) falarDaIa(repete) }, bipe + ATRASO_DO_BIPE_MS)
    }

    /** Voz nova: faz o [lance] do [Roteiro]: fala já o que dá e pede à IA o que falta. */
    private fun jogar(lance: Lance) {
        val fala = lance.fala
        if (lance.bipe) bipeAntesDe = fala
        val pedido = lance.pedido
        if (pedido != null) {
            val ia = motor ?: return terminarConversa("sem a IA")
            soPergunta = lance.soPergunta
            if (soPergunta) Log.i(TAG, "Conversa: pede à IA só a pergunta")
            val rodada = rodadaConversa
            // A 1ª frase toca já, com a IA ainda escrevendo o resto
            val comecar = if (soPergunta || roteiro?.curta == true) null else { frase: String ->
                if (rodada == rodadaConversa) {
                    dita = frase
                    adiantada = true
                    falarDaIa(frase)
                }
            }
            pedirAIa(if (soPergunta) TROCA_MAX_MS else RESPOSTA_IA_MAX_MS) { ia.responder(pedido, it, comecar) }
        }
        if (fala == null) return
        if (adiantada) {
            // Falta a troca: o resto da afirmação fica de fora, senão a vez passava pra ele antes da pergunta
            if (pedido != null) return
            naFila = fala
            // Grava com a 1ª parte ainda tocando, pra pergunta sair colada nela
            if (voz?.fixa(idDaFrase(fala)) == null) voz?.gravar(idDaFrase(fala), fala) {}
            return
        }
        adiantada = pedido != null
        falarDaIa(fala)
    }

    /** A 1ª parte acabou de tocar: vem a pergunta, ou a tela espera por ela. */
    private fun depoisDaAdiantada() {
        adiantada = false
        val pergunta = naFila
        naFila = null
        if (pergunta != null) return falarDaIa(pergunta)
        _conversa.value = _conversa.value?.copy(pensando = true)
        if (dita != null) limitarEspera(TROCA_MAX_MS) // o prazo longo deixaria a vez calada
    }

    private fun largarAdiantada() {
        soPergunta = false
        adiantada = false
        naFila = null
        dita = null
    }

    /**
     * A resposta da IA pro que a pessoa disse ([texto]), antes de a voz começar: ainda pode ir fora. Um som dela sem
     * palavra a [segurada] (a voz espera); se ela só fez barulho, a mesma resposta vale na próxima pausa, já pronta.
     */
    private class Provisoria(val texto: String) {
        val desde = SystemClock.elapsedRealtime()
        var segurada = false
        var daIa = true // false: fala já pronta do app, a memória da IA não muda se ela for fora
        var chegou = false // a IA já respondeu (a resposta está na memória dela)
        var gravada = false // a voz da resposta está pronta ([fala], [arquivo]; sem arquivo, só na tela)
        var fala = ""
        var arquivo: File? = null
    }

    /**
     * A voz fala o [texto] da IA (gravado agora, num arquivo novo; o [FALA_NAO_NEGOCIA] já está gravado) e a
     * tela mostra; o relógio anda enquanto ela toca. Quando acaba, é a vez da pessoa. Se a voz travar gravando,
     * em [VOZ_DA_IA_MAX_MS] a fala vai só na tela e a vez passa pra pessoa assim mesmo. Uma resposta jogada fora
     * enquanto a voz gravava ([descartarResposta]) não toca; uma [Provisoria.segurada] espera a próxima pausa.
     */
    private fun falarDaIa(texto: String) {
        val rodada = rodadaConversa
        val esta = vezDaIa
        var foi = false // a gravação e o prazo dela chegando os dois: só o primeiro vale
        val pronta: (File?) -> Unit = pronta@{ arquivo ->
            if (rodada != rodadaConversa || esta != vezDaIa || foi) return@pronta
            foi = true
            val p = provisoria ?: return@pronta tocarFalaDaIa(texto, arquivo)
            p.gravada = true
            p.fala = texto
            p.arquivo = arquivo
            // Se ele fizer som na espera, a resposta fica segurada como antes
            handler.postDelayed({
                if (rodada == rodadaConversa && esta == vezDaIa && provisoria === p && !p.segurada) tocarFalaDaIa(texto, arquivo)
            }, if (p.daIa) esperaDaVoz(p.desde, SystemClock.elapsedRealtime()) else 0) // a fala pronta já contou no roteiro: não vai fora
        }
        if (!adiantada) provisoria?.chegou = true // na 1ª parte, a IA ainda escreve
        if (texto == FALA_NAO_NEGOCIA) return pronta(voz?.fixa(FALA_DE_NAO_NEGOCIAR))
        if (texto == FALA_NAO_ENTENDI) return pronta(voz?.fixa(FALA_DE_NAO_ENTENDER))
        val v = voz ?: return pronta(null)
        v.fixa(idDaFrase(texto))?.let { return pronta(it) } // as da voz nova já estão gravadas
        handler.postDelayed({
            if (!foi && rodada == rodadaConversa && esta == vezDaIa) {
                Log.w(TAG, "Conversa: a voz não gravou a fala da IA em ${VOZ_DA_IA_MAX_MS / 1000} s, vai só na tela")
                pronta(null)
            }
        }, VOZ_DA_IA_MAX_MS)
        v.gravar("ia_${++falasDaIa}", texto, pronta)
    }

    /**
     * Daqui em diante a vez é da IA: a voz vai até o fim, e depois é a vez da pessoa. Se o juízo pediu bipe pra esta fala
     * ([bipeAntesDe]), ele toca antes: só aqui, porque uma resposta jogada fora antes de tocar não bipa ninguém.
     */
    private fun tocarFalaDaIa(texto: String, arquivo: File?) {
        val rodada = rodadaConversa
        provisoria = null
        val bipar = texto == bipeAntesDe
        bipeAntesDe = null
        roteiro?.ouviu(texto)
        if (calouEm > 0 && primeiroSomMs == 0L) primeiroSomMs = SystemClock.elapsedRealtime() - calouEm
        if (texto != FALA_NAO_ENTENDI) transcricao += Turno(daIa = true, texto = texto)
        _conversa.value = _conversa.value?.copy(falaDaIa = texto, suaVez = false, pensando = false, procurando = "")
        iaFalando = arquivo != null
        val falar = {
            falarNaConversa(arquivo) {
                if (rodada == rodadaConversa) {
                    iaFalando = false
                    if (adiantada) depoisDaAdiantada() else suaVezNaConversa()
                }
            }
        }
        if (!bipar) return falar()
        val bipe = sirene.bipe(BIPE_DO_NAO_ENTENDI)
        if (Build.VERSION.SDK_INT >= 33) escuta?.surdoPor(bipe + ATRASO_DO_BIPE_MS)
        handler.postDelayed({ if (rodada == rodadaConversa) falar() }, bipe + ATRASO_DO_BIPE_MS)
    }

    /** Uma fala da voz na conversa: enquanto ela toca, a [escuta] não ouve (o eco da voz não é a pessoa). */
    private fun falarNaConversa(arquivo: File?, depois: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33) escuta?.surdo(true)
        sirene.falar(arquivo) {
            if (Build.VERSION.SDK_INT >= 33) escuta?.surdo(false)
            depois()
        }
    }

    /** A voz da IA acabou: é a vez da pessoa falar. O silêncio conta daqui, e o que ela disse antes não vale mais. */
    private fun suaVezNaConversa() {
        val c = _conversa.value ?: return
        val agora = SystemClock.elapsedRealtime()
        if (primeiroSomMs > 0) Log.i(TAG, "Conversa: 1º som em $primeiroSomMs ms, vez dele em ${agora - calouEm} ms")
        primeiroSomMs = 0
        calouEm = 0
        vezDaConversa = agora
        textoDaVez = ""
        provisoria = null
        if (Build.VERSION.SDK_INT >= 33) escuta?.novaVez()
        transcreverAVez(parou = false)
        handler.removeCallbacks(fimDaVez)
        _ultimaFala.value = agora
        _conversa.value = c.copy(suaVez = true, pensando = false, ouvido = "")
    }

    /**
     * O detector da [escuta]: a pessoa começou ([comecou], com o volume [db]) ou parou de fazer som. Um som bem mais
     * baixo que a voz dela é de longe e não conta ([somDaPessoa]): nem segura a IA, nem atrasa a vez dela. Começou:
     * se a IA já pensava na resposta, a voz espera ([Provisoria.segurada]). Parou: conta a pausa ([agendarFimDaVez]).
     */
    private fun somNaConversa(comecou: Boolean, db: Float) {
        if (!comecou) {
            if (!fazendoSom) return // o fim de um som de longe
            fazendoSom = false
            calouEm = SystemClock.elapsedRealtime()
            return agendarFimDaVez()
        }
        if (!somDaPessoa(db, nivelDaPessoa)) return
        fazendoSom = true
        val p = provisoria
        if (p != null) {
            if (!p.segurada) Log.i(TAG, "Conversa: um som dele (${db.toInt()} dB) antes da voz, a resposta da IA espera")
            p.segurada = true
            _conversa.value = _conversa.value?.copy(suaVez = true, pensando = false)
        }
        vozDaPessoa()
    }

    /** O texto local de antes não vale mais; com o som parado, o ouvido escreve a vez inteira durante a pausa. */
    private fun transcreverAVez(parou: Boolean) {
        textoLocal = null
        val este = ++pedidoAoOuvido
        if (!parou || Build.VERSION.SDK_INT < 33) return
        val som = escuta?.somDaVez() ?: return
        Transcritor.transcrever(som, { este == pedidoAoOuvido }) { if (este == pedidoAoOuvido) textoLocal = it }
    }

    /**
     * O reconhecedor escreveu mais do que a pessoa disse nesta vez ([texto], tudo junto): a tela mostra, e vale como
     * fala dela. Com a IA já pensando, a resposta vai fora: ela não tinha acabado.
     */
    private fun textoNaConversa(texto: String) {
        val c = _conversa.value ?: return
        if (texto == textoDaVez || (!c.suaVez && provisoria == null)) return
        textoDaVez = texto
        if (Build.VERSION.SDK_INT >= 33) escuta?.let { nivelDaPessoa = nivelDaVoz(nivelDaPessoa, it.nivelDoUltimoSom()) }
        _conversa.value = c.copy(ouvido = texto)
        // Palavra escrita com o som ainda no ar: é ele falando, mesmo que o começo baixo tenha parecido de longe
        if (Build.VERSION.SDK_INT >= 33 && escuta?.soando == true) fazendoSom = true
        // Mais palavras com a IA já pensando: ele continuou falando, e a resposta vai fora. Menos de 1 s depois do
        // pedido e sem som novo dele, é só o reconhecedor fechando a frase (às vezes com uma palavra a mais)
        val p = provisoria
        val continuou = p != null && quantasPalavras(texto) > quantasPalavras(p.texto) &&
            (p.segurada || SystemClock.elapsedRealtime() - p.desde > FRASE_ATRASADA_MS)
        if (continuou) {
            Log.i(TAG, "Conversa: ele continuou falando antes da voz, a resposta da IA vai fora (${if (Build.VERSION.SDK_INT >= 33) escuta?.resumo() else null})")
            descartarResposta()
        }
        vozDaPessoa()
        // A palavra chegou sem som no detector (ele segue falando baixo): o ouvido refaz a vez e a pausa conta daqui
        if (!fazendoSom) {
            transcreverAVez(parou = true)
            agendarFimDaVez()
        }
    }

    /** A pessoa está falando (ou fez algum som): o relógio anda e o silêncio recomeça. */
    private fun vozDaPessoa() {
        if (_conversa.value?.suaVez != true || sirene.balancando) return // o barulho do balanço não é fala: a conversa não anda
        val agora = SystemClock.elapsedRealtime()
        ouvidoEm = agora
        _ultimaFala.value = agora
        handler.removeCallbacks(fimDaVez)
    }

    /** A resposta que a IA pensava (ou a voz gravava, ou estava segurada) não vale mais: a vez é da pessoa, com o que ela já disse. */
    private fun descartarResposta() {
        val p = provisoria ?: return
        provisoria = null
        pedidosDaIa++ // a resposta e o prazo dela não chegam mais
        vezDaIa++ // a voz, se já estiver gravando, não toca
        falhas = 0 // uma nova tentativa que estava pra sair não conta contra a próxima resposta
        bipeAntesDe = null // o bipe do juízo era pra esta resposta, que não toca mais
        largarAdiantada()
        if (p.daIa) if (p.chegou) motor?.descartar() else motor?.cancelar()
        _conversa.value = _conversa.value?.copy(suaVez = true, pensando = false)
    }

    /** A pessoa parou de fazer som: depois da pausa ([pausaPraPensar]), a vez passa pra IA ([fimDaVez]). Só barulho, sem palavra, não. */
    private fun agendarFimDaVez() {
        handler.removeCallbacks(fimDaVez)
        val c = _conversa.value ?: return
        if ((!c.suaVez && provisoria?.segurada != true) || textoDaVez.isBlank()) return
        // Na pergunta "quer continuar?", a resposta decide na hora (não tem volta): pausa maior
        handler.postDelayed(fimDaVez, if (c.perguntandoSeContinua) PAUSA_NO_MEIO_MS else pausaPraPensar(textoDaVez))
    }

    /**
     * A pessoa parou de falar ([pausaPraPensar] sem som): o que ela disse vai pra IA, que já começa a pensar; se ela
     * voltar a falar antes de a voz começar, a resposta vai fora ([textoNaConversa]). Se ela só fez barulho, sem
     * palavra nova, vale a resposta segurada. Com a meta da conversa cumprida, em vez da IA vem a pergunta se ela
     * quer continuar (uma vez só); na pergunta, a resposta decide; depois do tempo extra, acaba.
     */
    private val fimDaVez = Runnable {
        val c = _conversa.value?.takeIf { (it.suaVez || provisoria?.segurada == true) && atividade() == Atividade.TALK } ?: return@Runnable
        val texto = textoDaVez
        if (fazendoSom || texto.isBlank()) return@Runnable
        _conversa.value = c.copy(suaVez = false, pensando = true)
        provisoria?.takeIf { quantasPalavras(texto) <= quantasPalavras(it.texto) }?.let { p ->
            Log.i(TAG, "Conversa: ele só fez barulho, vale a resposta que a IA já ${if (p.gravada) "tinha" else "está pensando"}")
            p.segurada = false
            if (p.gravada) tocarFalaDaIa(p.fala, p.arquivo)
            return@Runnable
        }
        descartarResposta()
        _conversa.value = c.copy(suaVez = false, pensando = true)
        val fala = textoDaConversa(texto, textoLocal)
        Log.i(TAG, "Conversa: ele parou (${fala.length} letras, ouvido ${if (fala == texto) "Google" else "local"}, ${if (Build.VERSION.SDK_INT >= 33) escuta?.resumo() else null}),${conversadoMs / 1000} s de ${c.metaMs / 1000}")
        transcricao += Turno(daIa = false, texto = fala)
        when {
            c.perguntandoSeContinua -> respondeuSeContinua(fala)
            conversadoMs < c.metaMs -> {
                provisoria = Provisoria(texto)
                val alternativas = listOf(texto) + if (Build.VERSION.SDK_INT >= 33) escuta?.alternativas().orEmpty() else emptyList()
                val lance = roteiro?.aoOuvir(fala, falaComAlternativas(fala, alternativas, marcarCurta = false))
                if (lance == null) return@Runnable responderNaIa(falaComAlternativas(fala, alternativas))
                if (lance.pedido == null) provisoria?.daIa = false
                jogar(lance)
            }
            extras == 0 -> perguntarSeContinua(fala)
            else -> terminarConversa("tempo de conversa completo, com o extra")
        }
    }

    /** Meta da conversa cumprida: a voz pergunta se a pessoa quer continuar ([FALA_CONTINUAR]). A [resposta] dela, ainda sem retorno da IA, fica guardada. */
    private fun perguntarSeContinua(resposta: String) {
        Log.i(TAG, "Conversa: meta cumprida, pergunta se quer continuar")
        respostaSemRetorno = resposta
        _conversa.value = _conversa.value?.copy(falaDaIa = FALA_CONTINUAR, pensando = false, perguntandoSeContinua = true)
        val rodada = rodadaConversa
        falarNaConversa(voz?.fixa(FALA_DE_CONTINUAR)) { if (rodada == rodadaConversa) suaVezNaConversa() }
    }

    /** A resposta ao "quer continuar?": sim ([querContinuar]), a meta sobe e a IA responde as duas falas; não, ou sem entender, acaba. */
    private fun respondeuSeContinua(resposta: String) {
        if (querContinuar(resposta) != true) return terminarConversa("ele não quis continuar")
        extras++
        Log.i(TAG, "Conversa: ele quis continuar, mais ${extraDaConversa(deTeste()) / 1000} s")
        _conversa.value = _conversa.value?.copy(perguntandoSeContinua = false, metaMs = metaDaConversa())
        responderNaIa(pedidoDeContinuar(respostaSemRetorno, resposta))
    }

    /**
     * Fim da conversa (meta cumprida, a pessoa não quis mais, ou a IA ou o reconhecimento de voz falharam): a IA
     * anota o que soube dele pra manhã seguinte ([ModeloLocal.anotar], se ele falou alguma coisa), o modelo sai da
     * memória e vem a próxima etapa. As anotações ficam prontas em segundo plano, já nela.
     */
    private fun terminarConversa(motivo: String) {
        if (atividade() != Atividade.TALK) return
        Log.i(TAG, "Conversa: fim ($motivo), ${conversadoMs / 1000} s de conversa")
        handler.removeCallbacks(tiqueDaConversa)
        handler.removeCallbacks(fimDaVez)
        pararEscuta()
        anotarConversa()
        soltarIa() // antes da próxima etapa: menos memória e menos calor (depois das anotações, na fila do modelo)
        iaFalando = false
        proximaEtapa()
    }

    /** A IA anota o que soube dele pra manhã seguinte ([ModeloLocal.anotar]), se ele falou alguma coisa; as anotações ficam prontas em segundo plano. */
    private fun anotarConversa() {
        val ia = motor ?: return
        if (transcricao.none { !it.daIa }) return
        ia.anotar(transcricao.toList()) { novas ->
            if (novas.isNullOrBlank()) Log.w(TAG, "Conversa: a IA não deixou anotações") else Ajustes.guardarMemoriaDaIa(novas)
        }
    }

    /**
     * A etapa Walk começa: a voz fala a de sair ([falaDeSair]) e a caminhada começa ([comecarCaminhada]). Voltando depois da
     * música com o prazo já marcado, começa direto. Um bom dia que ainda estava gravando (voz lenta, e o prazo dele já
     * passou) não toca mais: por cima da fala, ela nunca terminaria e a manhã ficaria parada. E se a fala travar, a
     * caminhada começa assim mesmo em [SAUDACAO_MAX_MS].
     */
    private fun irPraCaminhada() {
        if (prazoAte != 0L) return comecarCaminhada()
        val prazo = prazoDeSair(_etapa.value?.etapa ?: return, deTeste())
        val rodada = ++rodadaConversa // nada que estava pendente (IA, voz, fala da pessoa) vale mais
        voz?.cancelar()
        // O bom dia acabou (ou a conversa): a tela mostra a fala no cartão da conversa e pode fechar nesse meio tempo (emSegundoPlano)
        fimDaSaudacao()
        if (_conversa.value == null) {
            _conversa.value = Conversa(falaDaIa = falaDeSair(prazo), suaVez = false, pensando = false, conversadoMs = 0, metaMs = 0)
        }
        var foi = false
        val seguir = {
            if (rodada == rodadaConversa && !foi) {
                foi = true
                _conversa.value = null
                comecarCaminhada()
            }
        }
        handler.postDelayed({ seguir() }, SAUDACAO_MAX_MS)
        sirene.falar(voz?.fixa(FALA_DE_SAIR + prazo)) { seguir() }
    }

    /**
     * A caminhada, com o prazo pra sair de casa (marcado no relógio na primeira vez; a música voltar não dá mais
     * prazo): o [ContadorDaCaminhada] soma o tempo andando pelo GPS e pelos passos, e a escada de bipes cobra quem fica parado depois do prazo.
     */
    private fun comecarCaminhada() {
        val etapa = _etapa.value?.etapa ?: return
        // A chuva de agora, 100% assíncrona (thread própria + callback no main): nunca trava o toque. Só a troca depende dela; sem dado, segue a rua.
        // Zera antes: a resposta de antes (outra Walk, ou antes de a música voltar) é dado velho
        Clima.cancelar()
        _chovendo.value = false
        Clima.chuva(this) { molha -> _chovendo.value = molha == true }
        val meta = meta(etapa, deTeste())
        val agora = SystemClock.elapsedRealtime()
        if (prazoAte == 0L) prazoAte = agora + prazoDeSair(etapa, deTeste())
        Log.i(TAG, "Caminhada: ${andado / 1000} s andados de ${meta / 1000}, ${maxOf(0L, prazoAte - agora) / 1000} s de prazo pra sair")
        _caminhada.value = Caminhada(andadoMs = andado, metaMs = meta, prazoAte = prazoAte)
        // No prazo pra se vestir e sair, o som de ondas (se o dono não emudeceu); ele mesmo deixa o alto-falante ligado
        ondasNoPrazo()
        sirene.manterAcordado(false)
        // O relógio da caminhada, sobre os sentidos do serviço: soma, dá o sinal de vida (a escada zera com ele) e conclui
        contador?.desligar()
        val s = ligarSentidos()
        contador = ContadorDaCaminhada(
            this, s, andado,
            metaMs = { meta },
            aoSomar = { somado, _ ->
                andado = maxOf(andado, somado)
                _caminhada.value = _caminhada.value?.copy(andadoMs = andado)
            },
            aoViver = ::andou,
            aoConcluir = { proximaEtapa() },
            aoDefeito = {
                Log.w(TAG, "Caminhada: o celular não tem GPS, defeito: o alarme desliga")
                concluir(comemorar = false)
            },
        ).also { it.ligar(manter = andado > 0 || passosAndados > 0) }
    }

    /** Os sentidos da caminhada do serviço, ligados (ou religados, se a localização foi liberada no meio). */
    private fun ligarSentidos(): SentidosDaCaminhada {
        val s = _sentidos.value ?: SentidosDaCaminhada().also {
            it.retomar(passosAndados, metrosAndados)
            _sentidos.value = it
            handler.reagendar(relerLocalizacao, RELER_LOCALIZACAO_MS)
        }
        s.ligar(this)
        return s
    }

    /**
     * Liberada nas Configurações no meio (ou tirada): os sentidos religam, ou a tela mostra o botão. Liberada, o tipo
     * "location" do serviço vem junto ([atualizarTipos]), pro GPS seguir com a tela fechada.
     */
    private val relerLocalizacao = object : Runnable {
        override fun run() {
            val s = _sentidos.value ?: return
            atualizarTipos()
            s.ligar(this@AlarmeService)
            handler.postDelayed(this, RELER_LOCALIZACAO_MS)
        }
    }

    /** O relógio da caminhada e, com [comGps], o GPS desligados (a música voltou, ou o alarme acabou). */
    private fun desligarSentidos(comGps: Boolean = true) {
        contador?.desligar()
        contador = null
        if (!comGps) return
        handler.removeCallbacks(relerLocalizacao)
        _sentidos.value?.let { passosAndados = it.passos; metrosAndados = it.distanciaM }
        _sentidos.value?.desligar()
        _sentidos.value = null
    }

    /** As ondas enquanto durar o prazo pra sair (ligadas, se o dono não emudeceu nesta manhã) e o fim delas marcado no relógio. */
    private fun ondasNoPrazo() {
        val agora = SystemClock.elapsedRealtime()
        handler.removeCallbacks(fimDasOndas)
        if (agora < prazoAte) {
            sirene.ondas(!_ondasMudas.value)
            handler.postDelayed(fimDasOndas, prazoAte - agora)
        } else {
            sirene.ondas(false)
        }
    }

    /** Fim do prazo pra sair: as ondas param (a escada de bipes começa a contar daqui). */
    private val fimDasOndas = Runnable { sirene.ondas(false) }

    /** O botão das ondas na tela da caminhada: mudas ou [ligadas], nesta manhã (a próxima começa ligada de novo). */
    private fun ondas(ligadas: Boolean) {
        _ondasMudas.value = !ligadas
        if (_caminhada.value != null && SystemClock.elapsedRealtime() < prazoAte) sirene.ondas(ligadas)
    }

    /**
     * Os botões "Back" e "Next" de um alarme de teste: a corrente pula pra etapa [destino] (uma a mais que a última acaba o
     * teste), a começar do zero. Da Talk que já abriu pra frente, a conversa termina como sempre ([terminarConversa]: as
     * anotações da IA ficam). Voltar pra uma Talk carrega o modelo de novo ([iniciarTalk]).
     */
    private fun irPraEtapa(destino: Int) {
        val atual = _etapa.value
        if (!_silenciado.value || _saudando.value || cumprido || destino !in 0..corrente().size || destino == posicao) return
        Log.i(TAG, "Teste: da etapa ${posicao + 1} pra ${destino + 1} pelos botões")
        val talkAberta = atual?.etapa?.atividade == Atividade.TALK && talkComecou
        if (talkAberta && destino > posicao) return terminarConversa("avançou no teste")
        if (talkAberta) soltarIa() // voltando: a próxima Talk carrega o modelo de novo, sem o histórico desta
        pausarEtapa()
        posicao = destino
        zerarProgresso()
        publicarEtapa()
        salvarProgresso()
        comecarEtapa()
    }

    /**
     * A escolha da chuva: derruba a caminhada na rua inteira e a etapa Walk vira a escolhida (Game ou Camera). Só de ida (não há voltar pra
     * caminhada). Fora da caminhada (já trocou, ou nem está nela): nada. Idempotente contra comando repetido.
     */
    private fun trocarNaChuva(atividade: String?) {
        if (!_silenciado.value || _saudando.value || cumprido || _caminhada.value == null) return
        val nova = trocasDaChuva(Poder.CAMERA.liberado(this)).firstOrNull { it.atividade.name == atividade } ?: return
        Log.i(TAG, "Chuva: troca a caminhada na rua por ${nova.atividade} ${nova.valor}")
        // Derruba a caminhada por inteiro: sem isso o ContadorDaCaminhada concluiria por baixo, e a escada e as ondas seguiriam
        pausarEtapa()
        substituirEtapa(nova)
        pelaChuva = true
        salvarProgresso()
        comecarEtapa()
    }

    /** Sinal de vida do relógio da caminhada ([ContadorDaCaminhada]): conta como fazer a Walk ([fez]). */
    private fun andou() {
        // Sinal atrasado, de quando a música voltou
        if (_caminhada.value == null || !_silenciado.value || _saudando.value || cumprido) return
        if (valeComoCaminhada(SystemClock.elapsedRealtime(), sirene.balancouEm)) fez = true // o celular sacudido (e o passo que sobra dele) não é sinal de vida
    }

    /** A etapa Game começa (ou volta depois da música, com as mortes que já tinha): a tela abre o jogo. */
    private fun comecarJogo() {
        val meta = meta(_etapa.value?.etapa ?: return, deTeste()).toInt()
        if (mortes >= meta) return proximaEtapa()
        val id = mapaDaEtapa(mapa, deTeste(), { mapaPeloCabo ?: Ajustes.mapaDoTeste.value }) { MapaSorteado.sortear(this) }
        if (id != mapa) { mapa = id; salvarProgresso(); if (deTeste()) MapaSorteado.lembrar(this, id) }
        _partida.value = Partida(mortes, meta, posicao, id)
    }

    /**
     * A tela do jogo quebrou: o alarme segue. A primeira vez, a etapa muda de mapa (o sorteio, que não repete o que caiu), com as mortes que já tinha;
     * a segunda, vira o que [noLugarDoJogo] diz. Nunca conta como cumprida.
     */
    private fun jogoFalhou(etapa: Int, caiu: String?) {
        val partida = _partida.value?.takeIf { it.etapa == etapa && it.mapa == caiu } ?: return // o aviso atrasado (de outra etapa ou do mapa que já caiu) não conta
        val outro = if (jogoJaCaiu) null else MapaSorteado.sortear(this)
        jogoJaCaiu = true
        Log.e(TAG, "Jogo: caiu no mapa ${partida.mapa}; ${outro?.let { "vai para $it" } ?: "a etapa vira outra"}")
        if (outro != null) {
            mapa = outro
            salvarProgresso()
            _partida.value = partida.copy(mapa = outro)
            return
        }
        val atual = _etapa.value ?: return
        pausarEtapa()
        substituirEtapa(noLugarDoJogo(corrente(), posicao, pelaChuva || _chovendo.value, Poder.CAMERA.liberado(this), meta(atual.etapa, deTeste()) - mortes))
        comecarEtapa()
    }

    /** O aviso da tela do jogo ([jogou]): só sobe de mortes (morrer não tira nada), e com a meta a etapa acaba. */
    private fun jogou(etapa: Int, total: Int, andando: Boolean) {
        val partida = _partida.value?.takeIf { it.etapa == etapa } ?: return // o aviso atrasado da view da etapa anterior não conta
        if (!_silenciado.value || _saudando.value || cumprido) return
        andandoNoJogo = andando
        if (total <= mortes) return
        mortes = total
        _partida.value = partida.copy(mortes = total)
        Log.i(TAG, "Jogo: $total de ${partida.meta} mortes")
        if (total >= partida.meta) proximaEtapa()
    }

    /**
     * A escada de bipes da atividade de agora (a mesma regra nas seis, [Escada]): começa no degrau 0, e o acelerômetro da
     * [Sirene] liga, só enquanto uma atividade roda.
     */
    private fun iniciarEscada() {
        escada = Escada.desde(SystemClock.elapsedRealtime())
        descida = null
        fez = false
        sirene.ouvirBalanco(true)
        handler.reagendar(tiqueDaEscada, TIQUE_DA_ESCADA_MS)
    }

    private fun pararEscada() {
        handler.removeCallbacks(tiqueDaEscada)
        sirene.ouvirBalanco(false)
        _avisoDaEscada.value = null
    }

    /**
     * O tique da escada, a cada [TIQUE_DA_ESCADA_MS]: [Escada.passo] com o que a pessoa fez ([fazendo]) e se sacode o
     * celular; o bipe que ele devolve toca no volume do degrau ([Sirene.bipe]), e a conversa fica surda enquanto ele toca.
     */
    private val tiqueDaEscada = object : Runnable {
        override fun run() {
            handler.postDelayed(this, TIQUE_DA_ESCADA_MS)
            val agora = SystemClock.elapsedRealtime()
            val passo = escada.passo(agora, fazendo(agora), sirene.balancando)
            if (passo.escada.degrau != escada.degrau || passo.escada.sacudia != escada.sacudia) {
                Log.i(TAG, "Escada: degrau ${passo.escada.degrau}${if (passo.escada.sacudia) ", sacudindo" else ""}")
            }
            descida = descidaApos(escada, passo.escada, descida, agora)
            escada = passo.escada
            _avisoDaEscada.value = avisoDoDegrau(escada.degrau, deOndeDaDescida(descida, agora))
            passo.bipe?.let {
                Log.i(TAG, "Escada: bipe $it de $DEGRAUS_DA_ESCADA, ${atividade()}")
                val duracao = sirene.bipe(it)
                if (Build.VERSION.SDK_INT >= 33) escuta?.surdoPor(duracao + ATRASO_DO_BIPE_MS)
            }
        }
    }

    /**
     * A pessoa está fazendo a atividade de agora? Os sinais pontuais ([fez]: a Camera olhando, a Repeat falando na vez dela,
     * a Walk andando) valem pelo tique; o resto é o estado ([fazendoPeloEstado]).
     */
    private fun fazendo(agora: Long): Boolean {
        val sinal = fez
        fez = false
        return sinal || fazendoPeloEstado(
            atividade(), _repeticao.value, _conversa.value, iaFalando, vezComecouHaMs = agora - vezDaConversa, ouviuHaMs = agora - ouvidoEm,
            caminhando = _caminhada.value != null, noPrazo = agora < prazoAte, andandoNoJogo, telaAberta,
        )
    }

    /**
     * A etapa de agora para (a música voltou, a próxima vai começar, ou os botões do teste pularam): o que chegar depois
     * (IA, voz, sons, frases) não vale, e a posição na corrente e o progresso ficam. Com [desligarGps] falso, o GPS segue ligado.
     */
    private fun pausarEtapa(desligarGps: Boolean = true) {
        rodadaConversa++
        rodadaRepeticao++
        pararEscada()
        handler.removeCallbacks(tiqueDaConversa)
        handler.removeCallbacks(fimDaVez)
        handler.removeCallbacks(esperaDaDecisao)
        voz?.cancelar()
        pararOuvinteDaFrase()
        desligarCamera()
        handler.removeCallbacks(tiqueDoObjeto)
        handler.removeCallbacks(depoisDoObjeto)
        _fotoAceita.value = false
        handler.removeCallbacks(fimDasOndas)
        sirene.ondas(false)
        desligarSentidos(comGps = desligarGps)
        _caminhada.value = null
        _partida.value = null
        andandoNoJogo = false
        descartarResposta() // uma resposta que já tinha chegado e não foi dita: a IA fica sabendo
        pararEscuta()
        iaFalando = false
        aberturaPedida = false
        esperandoAbertura = false
        _repeticao.value = null
        _conversa.value = null
        if (talkComecou) {
            motor?.cancelar() // a conversa fica, com o histórico
        } else {
            // Ainda esperando a abertura: no próximo STOP, tudo de novo
            motor?.desligar()
            motor = null
        }
    }

    /** A [escuta] desliga (fim da conversa, a música voltou ou o alarme acabou): microfone e reconhecedor soltos. */
    private fun pararEscuta() {
        if (Build.VERSION.SDK_INT >= 33) escuta?.parar()
        escuta = null
        textoDaVez = ""
        fazendoSom = false
        provisoria = null
    }

    /** O progresso da etapa de agora zera: a etapa vai começar de novo, ou outra vai. */
    private fun zerarProgresso() {
        _olhado.value = 0
        frasesFeitas = 0
        talkComecou = false
        conversadoMs = 0
        extras = 0
        falhas = 0
        andado = 0
        passosAndados = 0
        metrosAndados = 0.0
        mortes = 0
        recusas = 0
        objetoMs = 0
        mapa = null
        jogoJaCaiu = false
        pelaChuva = false
        prazoAte = 0
        transcricao.clear()
        naoEntendidos = 0
        respostasVagas = 0
        bipeAntesDe = null
        ultimaFalaEntendida = ""
    }

    /** Alarme novo (ou o que tomou o lugar de outro): a corrente começa do zero, da etapa 0. */
    private fun esquecerManha() {
        rodadaConversa++
        soltarIa()
        posicao = 0
        zerarProgresso()
        publicarEtapa()
        _ondasMudas.value = false
        _chovendo.value = false
    }

    /** Corrente cumprida (ou DESLIGAR, num alarme liberado por defeito): o único fim do alarme. A limpeza acontece em [onDestroy]. */
    private fun concluir(comemorar: Boolean = false) {
        if (cumprido) return
        cumprido = true
        Log.i(TAG, "Serviço: alarme cumprido")
        handler.removeCallbacksAndMessages(null) // nenhuma renovação atrasada pode rearmar a retomada
        rodadaConversa++ // nem a IA nem uma voz atrasada da conversa falam mais
        pararEscada()
        pararEscuta()
        desligarSentidos()
        desligarCamera()
        pararOuvinteDaFrase()
        soltarIa()
        sirene.ondas(false)
        sirene.manterAcordado(false)
        // Cumprido já fica gravado: se o app cair na comemoração, o alarme não volta
        volumeAoFim = Ajustes.emAndamento?.volume
        Ajustes.emAndamento?.let { _duracaoMs.value = System.currentTimeMillis() - it.desde }
        Ajustes.volumeParaDevolver = volumeAoFim
        Ajustes.emAndamento = null
        Ajustes.progresso = null
        Agendador.cancelarRetomada(this, feita = comemorar && !deTeste())
        if (!comemorar) return encerrar()
        // Missão cumprida: bipe leve, a fala de parabéns e o estouro, aí fecha
        _comemorando.value = true
        sirene.calar()
        handler.postDelayed(::encerrar, COMEMORACAO_MAX_MS)
        sirene.leve { sirene.falar(voz?.fixa(FALA_DO_FIM)) { sirene.comemoracao(::encerrar) } }
    }

    /**
     * O fim de verdade: devolve o volume de antes do alarme e fecha o serviço (a limpeza acontece em
     * [onDestroy]). Se outro alarme disparou na comemoração, ele toca em instantes, pela retomada.
     */
    private fun encerrar() {
        handler.removeCallbacksAndMessages(null)
        sirene.desligar(volumeAntes = volumeAoFim)
        Ajustes.volumeParaDevolver = null
        Ajustes.emAndamento?.let {
            Log.i(TAG, "Serviço: outro alarme disparou na comemoração, toca em seguida")
            Agendador.agendarRetomada(this, 0)
        }
        pararServico()
    }

    /** Fecha só este serviço, sem mexer no alarme em andamento; com [startId], só se nenhum comando chegou depois dele. */
    private fun pararServico(startId: Int? = null) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (startId != null) stopSelf(startId) else stopSelf()
    }

    /** Vira serviço em primeiro plano exibindo a notificação do alarme. */
    private fun mostrarNotificacao(alarme: Alarme) {
        val comum = tipoComum()
        val tipo = tipoDoServico(comum)
        ultimoTextoDaNotificacao = textoDaNotificacao(alarme)
        tiposPedidos = tipo
        tiposPedidosEm = SystemClock.elapsedRealtime()
        tiposDoServico = tipo
        runCatching { ServiceCompat.startForeground(this, Notificacoes.ID_TOCANDO, criarNotificacao(alarme, nasceuMuda), tipo) }
            .onFailure {
                // O Android não deixou os tipos de localização ou microfone (sem permissão, ou a tela não está na frente):
                // segue só com o de sempre; a etapa então precisa da tela
                Log.w(TAG, "Serviço: sem os tipos location e microphone (${it.javaClass.simpleName}: ${it.message?.take(100)})")
                tiposDoServico = comum
                // De novo no meio do alarme, com o app em segundo plano, o Android pode recusar este também: sem cair (uma
                // queda conta pra válvula de defeito), o serviço segue no primeiro plano que já tinha
                runCatching { ServiceCompat.startForeground(this, Notificacoes.ID_TOCANDO, criarNotificacao(alarme, nasceuMuda), comum) }
                    .onFailure { e -> Log.w(TAG, "Serviço: o Android não deixou nem o tipo de sempre (${e.javaClass.simpleName})") }
            }
    }

    private fun tipoComum() = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0

    /**
     * Uma permissão dada no meio do alarme (os botões ALLOW LOCATION e ALLOW CAMERA): com a tela na frente, que é quando
     * o Android deixa, os tipos do serviço vão de novo, agora com o dela. Sem isso, com a tela fechada o GPS para de
     * chegar e a câmera é fechada. Chamada a cada 5 s ([renovar]), quando a tela abre e quando a câmera ou o GPS ligam;
     * só faz algo se os tipos que cabem diferem dos que o Android deu ([tiposDoServico]). Um pedido novo (permissão
     * nova) vai na hora; o mesmo pedido de antes, recusado (o diálogo da permissão ainda fechando, por exemplo), é
     * repetido só a cada [REPEDIR_TIPOS_MS], sem martelar.
     */
    private fun atualizarTipos() {
        val alarme = _tocando.value ?: return
        if (!_silenciado.value || !telaAberta || cumprido) return
        val cabem = tipoDoServico(tipoComum())
        if (cabem == tiposDoServico) return
        if (cabem == tiposPedidos && SystemClock.elapsedRealtime() - tiposPedidosEm < REPEDIR_TIPOS_MS) return
        Log.i(TAG, "Serviço: os tipos que cabem mudaram no meio do alarme, vão de novo")
        mostrarNotificacao(alarme)
    }

    /** O serviço tem o tipo "camera" (ou não precisa: antes do Android 11): a câmera segue com a tela fechada. */
    private fun cameraComTelaFechada() =
        Build.VERSION.SDK_INT < 30 || tiposDoServico and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA != 0

    /**
     * Os tipos do serviço em primeiro plano: o de sempre ([comum]) e, depois do STOP, os de localização (o GPS da
     * caminhada), câmera (a etapa de olhar) e microfone (a conversa e as frases), que no Android 14+
     * são o que deixa o app seguir usando GPS, câmera e microfone com a tela fechada. Só com as permissões dadas: sem
     * elas, o Android recusa.
     */
    private fun tipoDoServico(comum: Int): Int {
        if (Build.VERSION.SDK_INT < 29 || !_silenciado.value) return comum
        var tipo = comum
        // Pela corrente inteira, do STOP em diante: o Android só deixa juntar um tipo com a tela na frente
        val atividades = corrente().map { it.atividade }
        if ((Atividade.TALK in atividades || Atividade.WALK in atividades) && Poder.LOCALIZACAO.liberado(this)) tipo = tipo or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (Atividade.CAMERA in atividades && Build.VERSION.SDK_INT >= 30 && Poder.CAMERA.liberado(this)) tipo = tipo or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (Build.VERSION.SDK_INT >= 30 && Poder.MICROFONE.liberado(this)) tipo = tipo or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return tipo
    }

    /** O texto da notificação com o que está acontecendo; se mudou, a notificação vai de novo (a mesma, só o texto). */
    private fun atualizarNotificacao() {
        val alarme = _tocando.value ?: return
        // Com a tela na frente ninguém a lê; antes do STOP ela segue viva, porque a tela cheia pode não ter aberto
        if (cumprido || telaAberta && _silenciado.value) return
        val texto = textoDaNotificacao(alarme)
        if (texto == ultimoTextoDaNotificacao) return
        ultimoTextoDaNotificacao = texto
        notificacoes().notify(Notificacoes.ID_TOCANDO, criarNotificacao(alarme, nasceuMuda))
    }

    /** Onde o alarme está, pra notificação (a conversa e a caminhada seguem com a tela fechada: é por aqui que a pessoa acompanha). */
    private fun textoDaNotificacao(alarme: Alarme): String {
        val agora = hhmm(LocalTime.now())
        val c = _conversa.value
        val k = _caminhada.value
        val relogio = SystemClock.elapsedRealtime()
        return when {
            _liberado.value -> "$agora, ringing"
            c != null && atividade() == Atividade.TALK -> "Talking with the AI, ${tempoAndado(c.conversadoMs)} of ${tempoAndado(c.metaMs)}, tap to come back"
            k != null && relogio < k.prazoAte -> "Time to go out: ${tempoRestante(k.prazoAte - relogio)}, walked ${tempoAndado(k.andadoMs)} of ${tempoAndado(k.metaMs)}"
            k != null -> "Walking, ${tempoAndado(k.andadoMs)} of ${tempoAndado(k.metaMs)}, tap to come back"
            _repeticao.value != null -> "Repeat the phrases, tap to come back"
            _silenciado.value && atividade() == Atividade.CAMERA -> "Look at the camera, ${tempoRestante(meta(_etapa.value!!.etapa, alarme.deTeste) - _olhado.value)} left, tap to come back"
            _silenciado.value -> "Step ${posicao + 1} of ${alarme.corrente.size}, tap to come back"
            alarme.corrente.isEmpty() -> "$agora, say STOP"
            else -> "$agora, say STOP: ${alarme.corrente.size} step${if (alarme.corrente.size == 1) "" else "s"}"
        }
    }

    private fun criarNotificacao(alarme: Alarme, muda: Boolean = alarme.pulaToque): Notification {
        val telaCheia = PendingIntent.getActivity(
            this, 0,
            Intent(this, AlarmeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Com a corrente ligada, o botão só abre a tela do alarme; liberado por defeito, desliga
        val desligar = if (!_liberado.value) telaCheia else comandoPendente(1, ACAO_DESLIGAR)
        return NotificationCompat.Builder(this, Notificacoes.CANAL_ALARME)
            .setSmallIcon(R.drawable.ic_alarme)
            .setContentTitle(alarme.nome)
            .setContentText(textoDaNotificacao(alarme))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            // O texto muda a cada 5 s (atualizarNotificacao): sem isto, o aviso desceria por cima de tudo a cada vez
            .setOnlyAlertOnce(true)
            .setColor(getColor(R.color.vermelho_alarme))
            .setColorized(true)
            .setContentIntent(telaCheia)
            // O teste direto abre a tela pela MainActivity: o pop-up de tela cheia só taparia a atividade
            .apply { if (muda) setSilent(true) else setFullScreenIntent(telaCheia, true) }
            .setDeleteIntent(comandoPendente(2, ACAO_REEXIBIR))
            .addAction(0, if (_liberado.value) "Turn off" else "Open alarm", desligar)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun comandoPendente(codigo: Int, acao: String): PendingIntent =
        PendingIntent.getService(this, codigo, comando(this, acao), PendingIntent.FLAG_IMMUTABLE)

    private fun notificacoes() = getSystemService(NotificationManager::class.java)
}
