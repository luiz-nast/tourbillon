// O contrato do motor compartilhado: o que vale pra todo cliente que pergunta de fora ([ServicoDeIa]; hoje, o Chiron e
// o Nismo), num lugar só. Decisão do dono: "os parâmetros de geração ficam num lugar só do Tourbillon e valem para todos os
// clientes; cada app guarda só a sua instrução e a leitura do JSON". O cliente manda a instrução, a frase e, se quiser,
// o prazo; o resto é daqui. O que é do motor ([ModeloLocal]: a GPU primeiro, uma thread só, uma conversa limpa por
// pedido, menos a do Nismo, que continua; nunca cancelProcess) vale também pra conversa da manhã: um ajuste genérico feito por causa do Chiron entra lá.
// O protocolo inteiro (mensagens, chaves, tempos) está em docs/IA-compartilhada.md.
package com.implacavel.alarme

import com.google.ai.edge.litertlm.SamplerConfig

/** As perguntas de fora (escolher uma habilidade e responder em JSON): temperatura bem baixa, sem invenção. */
internal val AMOSTRAGEM_AVULSA = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)

/**
 * Tamanho máximo da resposta de uma pergunta de fora (uma linha JSON). Decisão do dono: era 120; medido na bateria 1b
 * (339 respostas), a maior saída teve 111 letras (~32 tokens); o "conversar" com a fala de até 20 palavras dá ~54. Com
 * 17 a 19 tokens por segundo na GPU, o pior caso cai de ~8 s pra ~4 s. Passou do teto, o JSON sai cortado e valem as
 * regras do cliente.
 */
const val AVULSA_MAX_TOKENS = 64

/**
 * A chave do prazo no Bundle do PERGUNTAR: até quando (System.currentTimeMillis) o cliente espera a resposta. Sem ela,
 * sem prazo. Quem desiste não cancela nada no modelo (nunca cancelProcess): o prazo vencido é o cancelamento.
 */
const val CHAVE_DO_PRAZO = "ate"

/**
 * Por que uma pergunta de fora fica sem resposta, sem gerar (null = vai pro modelo): o [alarme] na frente
 * ([ServicoDeIa.alarmeNaFrente]), o prazo [ate] (0 = sem prazo) já passado em [agora], ou o modelo [naCpu] (a GPU não
 * abriu: ler a instrução leva 12 a 21 s, e o cliente responde pelas regras dele). Decisão do dono: conferido na
 * chegada, de novo na vez dela, na thread do modelo, e antes da reserva; antes, só o alarme e só na chegada, e as
 * perguntas abandonadas faziam fila ali. A conversa da manhã não passa por aqui: na CPU, ela segue como sempre.
 * [velho]: um pedido de conversa que já tem outro mais novo atrás ([respostaDaRecusa]).
 */
fun semVez(alarme: Boolean, ate: Long, agora: Long, naCpu: Boolean, velho: Boolean = false): String? = when {
    alarme -> "alarme na frente"
    velho -> PEDIDO_VELHO
    ate > 0 && agora > ate -> "prazo vencido"
    naCpu -> MODELO_NA_CPU
    else -> null
}

private const val PEDIDO_VELHO = "pedido mais novo na fila"
const val MODELO_NA_CPU = "modelo na CPU"

/** O que volta de um pedido recusado: null = não deu. Quem só aquecia (sem [pergunta]) e perdeu a vez diz "pronto": o mais novo lê por ele. */
fun respostaDaRecusa(motivo: String, pergunta: String?): String? = "".takeIf { motivo == PEDIDO_VELHO && pergunta == null }

// Daqui pra baixo, o que só vale pro pedido com a chave "conversa" (o Nismo): a conversa continua aberta entre um pedido e outro

/** A fala (a nota e até umas quatro frases). */
const val CONVERSA_MAX_TOKENS = 120

/** Um sorteio só pra nota e pra fala: a biblioteca não troca no meio da resposta. */
internal val AMOSTRAGEM_DA_CONVERSA = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.4)

/** Letras da fala da pessoa. */
const val FALA_MAX = 2_000

/** Letras de instrução e conversa juntas: a ~4,3 por token, mais a fala e a resposta no máximo, dá ~3850 dos 4096 tokens. */
const val ENTRADA_MAX = 14_000

/**
 * O que a conversa aberta já leu: a instrução e o que foi dito, alternando pessoa e IA ([conversa] null = a reserva do
 * Chiron, sem histórico). O próximo pedido só continua nela se trouxer exatamente isto; senão, nasce outra.
 */
data class NaMemoria(val instrucao: String, val conversa: List<String>?) {
    /** Depois de responder: o que o próximo pedido tem de trazer pra continuar. */
    fun depoisDe(pergunta: String, resposta: String) = NaMemoria(instrucao, conversa.orEmpty() + pergunta + resposta)
}

/** Passou de [ENTRADA_MAX]: saem as trocas mais antigas, aos pares, e a lista segue começando pela pessoa. */
fun cortaConversa(instrucao: String, conversa: List<String>): List<String> {
    var resto = conversa
    while (resto.isNotEmpty() && instrucao.length + resto.sumOf { it.length } > ENTRADA_MAX) resto = resto.drop(2)
    return resto
}

/** A conversa não coube na memória do modelo: a metade mais recente, em pares inteiros. */
fun metadeRecente(conversa: List<String>): List<String> = conversa.drop((conversa.size + 2) / 4 * 2)
