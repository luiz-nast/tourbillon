// O Gemma do Tourbillon aberto pro Chiron, o outro app do dono ("o mesmo modelo compartilhado entre o
// Tourbillon e o Chiron"). O modelo (2,6 GB) fica só aqui; o Chiron manda a instrução dele e a frase da pessoa, e
// recebe a resposta (uma linha JSON com a habilidade escolhida). Uma só cópia do modelo na memória.
//
// Só entra quem tem a permissão com.implacavel.alarme.permission.IA, de assinatura (só apps com a mesma chave deste).
// O alarme sempre passa na frente: com um alarme tocando (ou em andamento, ou o teste da IA pelo cabo), a resposta
// volta vazia na hora e o Chiron se vira com as regras dele. Sem uso por PARADO_MS, o modelo sai da memória.
// O Nismo é o outro cliente: com a chave "conversa", a conversa continua aberta e a resposta sai aos pedaços.
// O protocolo está em docs/IA-compartilhada.md (aqui e no Chiron); os parâmetros de geração, em ContratoDoMotor.kt.
package com.implacavel.alarme

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log

class ServicoDeIa : Service() {
    companion object {
        const val PERGUNTAR = 1 // Chiron → aqui: Bundle("instrucao", "prompt", opcional "ate": Long), replyTo
        const val RESPOSTA = 2 // aqui → cliente: Bundle("texto"), vazio = não deu; ao OCUPADO, "ocupado"; ao AQUECER com "conversa", "pronto"
        const val AQUECER = 3 // Chiron → aqui: Bundle("instrucao"); carrega o modelo e lê a instrução; só com "conversa" há resposta ("pronto")
        const val OCUPADO = 4 // Chiron → aqui: "está com um alarme?" (antes de tocar um lembrete); volta RESPOSTA com Bundle("ocupado")
        const val PEDACO = 5 // aqui → cliente com "conversa": Bundle("texto") = tudo escrito até ali
        private const val INSTRUCAO_MAX = 8_000 // letras: uma instrução maior que isso não é do Chiron
        private const val PERGUNTA_MAX = 1_000

        /** Sem pergunta nenhuma por este tempo (e sem alarme), o modelo sai da memória. */
        private const val PARADO_MS = 3 * 60_000L

        private val principal = Handler(Looper.getMainLooper())
        private var pedidos = 0 // a cada pergunta: só a última agenda a saída do modelo (vale entre um serviço e outro)

        /** Um relógio só pra saída do modelo, de todos os serviços: cada pergunta nova o empurra pra frente. */
        private val soltar = Runnable {
            // Só sem alarme: a conversa da manhã usa o mesmo modelo, e quem solta no fim dela é o AlarmeService
            if (!alarmeNaFrente()) {
                Log.i(TAG, "IA do celular: ninguém perguntou mais, modelo sai da memória")
                ModeloLocal.liberar()
            }
        }

        private fun soltarDaquiAPouco() {
            principal.reagendar(soltar, PARADO_MS)
        }

        /** Um alarme está tocando, em andamento ou o teste da IA está com o modelo: o alarme passa na frente. */
        fun alarmeNaFrente(): Boolean =
            AlarmeService.tocando.value != null || Ajustes.emAndamento != null || ModeloLocal.emTeste
    }

    private val mensageiro = Messenger(Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            PERGUNTAR -> atender(msg)
            AQUECER -> aquecer(msg)
            OCUPADO -> msg.replyTo?.let { responder(it, Bundle().apply { putBoolean("ocupado", alarmeNaFrente()) }) }
        }
        true
    })

    override fun onBind(intent: Intent?): IBinder = mensageiro.binder

    private fun responder(quem: Messenger, dados: Bundle, what: Int = RESPOSTA) {
        val resposta = Message.obtain(null, what).apply { data = dados }
        runCatching { quem.send(resposta) }
    }

    /** O cliente abriu: o modelo carrega e lê a instrução dele já, pra a primeira pergunta não levar 20 s. Com "conversa", avisa se leu. */
    private fun aquecer(msg: Message) {
        val instrucao = instrucaoDe(msg)
        val conversa = conversaDe(msg)
        val quem = msg.replyTo?.takeIf { conversa != null }
        fun avisar(pronto: Boolean) {
            quem?.let { responder(it, Bundle().apply { putBoolean("pronto", pronto) }) }
        }
        if (instrucao.isBlank() || alarmeNaFrente() || !ModeloLocal.disponivel(this)) return avisar(false)
        val numero = ++pedidos
        principal.removeCallbacks(soltar)
        ModeloLocal.perguntaAvulsa(this, instrucao, null, conversa = conversa) { texto ->
            avisar(texto != null)
            if (numero == pedidos) soltarDaquiAPouco()
        }
    }

    /** O que já foi dito, alternando pessoa e IA; null = sem a chave (o Chiron). */
    private fun conversaDe(msg: Message): List<String>? = msg.data?.getStringArrayList("conversa")?.map { it.orEmpty() }

    /** A instrução do cliente, até [INSTRUCAO_MAX] letras. Decisão do dono: cortava calado; agora avisa no log. */
    private fun instrucaoDe(msg: Message): String {
        val instrucao = msg.data?.getString("instrucao").orEmpty()
        if (instrucao.length > INSTRUCAO_MAX) Log.w(TAG, "IA do celular: instrução de ${instrucao.length} letras, cortada em $INSTRUCAO_MAX")
        return instrucao.take(INSTRUCAO_MAX)
    }

    private fun atender(msg: Message) {
        val quem = msg.replyTo ?: return
        val instrucao = instrucaoDe(msg)
        val conversa = conversaDe(msg)
        val pergunta = msg.data?.getString("prompt").orEmpty().take(if (conversa == null) PERGUNTA_MAX else FALA_MAX)
        val cliente = if (conversa == null) "o Chiron" else "a conversa"
        fun devolver(texto: String?) = responder(quem, Bundle().apply { putString("texto", texto.orEmpty()) })
        if (pergunta.isBlank()) return devolver(null)
        val ate = msg.data?.getLong(CHAVE_DO_PRAZO, 0L) ?: 0L
        ModeloLocal.semVezAgora(ate)?.let { motivo ->
            Log.i(TAG, "IA do celular: $cliente perguntou, fica sem resposta ($motivo)")
            return devolver(null)
        }
        if (!ModeloLocal.disponivel(this)) {
            Log.i(TAG, "IA do celular: $cliente perguntou, mas o modelo não está disponível (arquivo ou memória)")
            return devolver(null)
        }
        val numero = ++pedidos
        principal.removeCallbacks(soltar)
        val pedaco = { texto: String -> responder(quem, Bundle().apply { putString("texto", texto) }, PEDACO) }
        ModeloLocal.perguntaAvulsa(this, instrucao, pergunta, ate, conversa, pedaco) { texto ->
            devolver(texto)
            if (numero == pedidos) soltarDaquiAPouco()
        }
    }

    override fun onDestroy() {
        // O Chiron já segura a ligação 3 min depois da última pergunta: esperar mais 3 dobrava o tempo do modelo parado na
        // memória. O soltar confere o alarme, e uma resposta em curso termina antes (a fila é uma só)
        principal.removeCallbacks(soltar)
        soltar.run()
        super.onDestroy()
    }
}
