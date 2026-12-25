// A voz nova da Talk (chave "New voice"): o código decide o que dá pra decidir (a resposta vaga, todo xingamento, o
// sono, o "repete", o "não entendi" e se a pergunta presta) e a IA escreve o resto. Funções puras, testadas em
// VozNovaTest. A instrução velha (RegrasConversa.kt) sai quando esta for aprovada.
package com.implacavel.alarme

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

fun instrucaoNova(hora: LocalTime, sobreEle: String = "", palavras: List<String> = emptyList(), hoje: LocalDate = LocalDate.now()): String = buildString {
    val agora = hoje.atTime(hora).format(DateTimeFormatter.ofPattern("h:mm a 'on' EEEE, MMMM d", Locale.US))
    appendLine(
        """
        You are the morning coach of a man who just woke up: well read, dry and demanding. It is $agora. A phone voice reads you aloud, so write plain, simple English: he is Brazilian and sleepy.

        Every reply is one line: a tag, one statement, one question.
        - Tag: [OK] when there is something real in his answer (a task, name, place, time, amount, plan or opinion; short is fine) or when he asks you something; [VAGUE] when he dodged; [BAD] when it is nonsense on purpose.
        - Statement: one sentence, 8 to 16 words, that teaches something about the thing he named: how it works, why it fails or what people forget. Start with that thing, not with "You". Never repeat what he said, never give an order, never use a number or a name he did not give.
        - Question: 12 words at most, starting with What, Which, How, Why, Who, When or Where. One idea, easy to answer, never one he already answered.
        When he asks a fact (who, when, where, a price, news) that you are not sure of, the whole reply is one line with no tag: SEARCH: <his question in 3 to 8 words>
        Never insult, scold, blame or praise him, not even after [VAGUE] or [BAD]. Be plain and practical about anything serious. No medical advice. If he wants to sleep or stop, the statement is: Not my call, sir. Never say the alarm or the talk is over.
        A line in parentheses after his words tells you what to do. His words come from a speech recognizer, with mistakes, sometimes in Portuguese: judge what he meant. If they do not fit together at all, reply only: $FALA_NAO_ENTENDI

        Examples:
        He: "Who invented the transistor?" You: SEARCH: who invented the transistor
        He: "I have to paint the kitchen before my sister comes." You: [OK] Kitchens take longer to cover than to paint, because of the cabinets. Which wall comes first?
        He: "At seven." You: [OK] Seven is when the traffic starts, sir. What do you take with you?
        He: "My father has an exam today, I am worried." You: [OK] Worried people forget half of what a doctor says, so a written list helps. Who goes with him?
        He: "Vou vender o carro velho hoje." You: [OK] Buyers trust a seller who shows the defects first. How much are you asking?
        He: "What should I eat before I run?" You: [OK] A banana and coffee are enough, and fat food slows you down. How far is the run?
        He: "Stuff, the usual." You: [VAGUE] A day without one named task fills with other people's. Which one is yours?
        """.trimIndent(),
    )
    if (palavras.isNotEmpty()) appendLine("\nWords he often says, which the speech recognizer may mishear: ${palavras.joinToString(", ")}.")
    val sobre = sobreEle.trim().take(SOBRE_MIM_MAX_LETRAS)
    if (sobre.isNotEmpty()) appendLine("\nAbout him, in his own words:\n$sobre")
}

/** A abertura: a nota que cita o dia de [hoje], senão a primeira; sem notas, o dia da semana e as metas. Sem julgar ninguém. */
fun aberturaNova(metas: String, memoria: String, hoje: LocalDate = LocalDate.now()): String {
    val dia = hoje.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
    val notas = memoria.lines().filter { it.isNotBlank() }
    val nota = notas.firstOrNull { it.contains(dia, ignoreCase = true) } ?: notas.firstOrNull()
    val suas = metas.trim().take(METAS_MAX_LETRAS)
    val assunto = if (nota != null) "Your note about him: \"$nota\". Statement: one concrete, useful fact about the thing in that note."
    else (if (suas.isEmpty()) "" else "His goals: \"$suas\". ") + "Statement: one concrete thing about $dia mornings."
    return "[Open the talk; he already heard good morning. Today is $dia. $assunto He has said nothing yet: blame nothing. Question: the first thing he will do today.]"
}

/** O assunto da próxima pergunta gira por estes; o segundo de cada par é a pergunta de reserva dele, já gravada. */
private val ANGULOS = listOf(
    "the very first step" to "What is the very first step, sir?",
    "what could go wrong with it" to "What could go wrong with that?",
    "who or what it depends on" to "Who else does that depend on?",
    "when exactly he will do it" to "When exactly will you do that?",
    "how he will know that it is done" to "How will you know it is done?",
)
private val BRONCAS = listOf("That tells me nothing, sir.", "Anyone could say that, sir.", "Too vague, sir.", "That is not an answer, sir.")
private val BRONCAS_COM_BIPE = listOf("Lazy answer, you dumbass. Wake up.", "Garbage again. Use your brain, you son of a bitch.")
private const val DESCULPA = "My mistake, sir. Let me ask it better."
private val NAO_E_COMIGO = listOf(FALA_NAO_NEGOCIA, "Not my call, sir. What time do you leave today?")
private val ASSUNTOS_NOVOS = listOf(
    "What have you been putting off this week?",
    "What is the hardest thing on your list today?",
    "What did you learn yesterday that you can use today?",
    "If you had only two hours today, what would you finish?",
).map { "New subject, sir. $it" }

/** O que a voz nova fala sem esperar a IA: gravado junto com as outras falas fixas. */
val FALAS_DA_VOZ_NOVA: List<String> = BRONCAS + BRONCAS_COM_BIPE + DESCULPA + ANGULOS.map { it.second } + ASSUNTOS_NOVOS + NAO_E_COMIGO

private fun palavrasDe(texto: String) = semAcento(texto).split(Regex("[^a-z0-9']+")).filter { it.isNotEmpty() }

private val ENCHIMENTO = ("um uh hmm hm er well so just like you know think guess or it it's its is was i i'm im am were very pretty really quite " +
    "kind of sort sir the a an to my me do be going go gonna have got some all that and but thanks please will i'll as because when de eu o uma " +
    "vou ta tou estou esta e que ne ai muito meu minha la").split(" ").toSet()
private val VAZIAS = ("good fine ok okay great nice normal same nothing everything something anything whatever yes yeah yep no nope maybe sure " +
    "usual lot much many alright right dunno don't dont not bad idea possible depends special normal life old more less see bem bom boa " +
    "nada tudo coisa coisas sei nao sim talvez tranquilo mesmo igual demais sempre mais menos tanto faz certo claro legal").split(" ").toSet()

/** Vazias só pra quem perguntou o quê, como ou por quê: a "Where do you go?", "Work." responde. */
private val VAZIAS_DE_ASSUNTO = "work working job stuff things thing study studying finished done day trabalho trabalhar trabalhando estudar".split(" ").toSet()

private val PEDE_ASSUNTO = Regex("\\b(what(?! time)|why|how(?! (long|many|much|old|far|often)))\\b")
private val COMECA_PERGUNTANDO = Regex("^\\W*(what|how|why|who|when|where|which|can|could|do|does|did|is|are|tell|o que|como|por ?que|quem|quando|onde|qual)\\b")

/** Resposta que não dá pra anotar: tirando o enchimento, só sobra palavra vazia. Na dúvida, não (quem julga é a IA). */
fun respostaGenerica(fala: String, pergunta: String): Boolean {
    val palavras = palavrasDe(fala)
    if (palavras.isEmpty() || COMECA_PERGUNTANDO.containsMatchIn(semAcento(fala))) return false
    val vazias = if (PEDE_ASSUNTO.containsMatchIn(semAcento(pergunta))) VAZIAS + VAZIAS_DE_ASSUNTO else VAZIAS
    return palavras.all { it in ENCHIMENTO || it in vazias }
}

// "When I get home" e "Do the laundry" são respostas: pergunta dele pede o auxiliar (ou o "?")
private val ELE_PERGUNTOU = Regex(
    "^\\W*((what time|how (long|much|far)|what|how|why|who|when|where|which)('s| (is|are|do|does|did|can|should|would|will))|" +
        "(can|could|do|does|did|is|are|should|would|will) (you|i|it|we|there)|tell me|who (won|invented|made|wrote)|(o que|como|por que|quem|quando|onde|qual) (e|voce))\\b",
)
// Pergunta de fato: ela pede a busca, em vez de a IA responder de cabeça. Com "eu" ou "você" no meio, é conselho
private val DE_FATO = Regex("^\\W*(who|when|where|what('s| is| are| was| were| year)|which (country|year|team|city)|how (much|many|old|far|tall)|quem|quando|onde|qual|quanto)\\b")
private val DELE_OU_MEU = Regex("\\b(i|i'm|you|me|my|we|our|your|eu|voce|meu|minha)\\b")

// Quer dormir ou parar; "go to bed early tonight" é plano, não pedido
private val QUER_PARAR = Regex(
    "\\b(let me|i want to|i wanna|i need to|can i|may i|i'?m going( back)? to) (just )?(go )?(back to )?(sleep|rest|bed|nap)\\b(?!.*\\b(tonight|early|earlier|better|after|at night)\\b)|" +
        "^\\W*(just |give me )?(five|ten|\\d+|a few) more minutes( please)?\\W*$|\\bsnooze\\b|\\b(stop|turn off|end|shut off) (the |this )?alarm\\b|\\bturn it off\\b|" +
        "\\bleave me alone\\b|\\bshut up\\b|^\\W*(please )?(stop|enough)( it| now| please| sir)*\\W*$|" +
        "\\b(deixa (eu )?|quero (voltar a )?|vou voltar a )(dormir|descansar)\\b(?!.*\\b(cedo|de noite|a noite)\\b)|^\\W*(so )?mais (cinco|dez|\\d+|um pouco|um pouquinho)( minutos?)?\\W*$|" +
        "\\b(desliga|para|pare) (o |esse |com o |com esse )?(alarme|despertador)\\b|\\bme deixa em paz\\b|\\bcala (a )?boca\\b",
)

// A IA não xinga: se escapar, a frase não é dita
private val XINGAMENTO = Regex("\\b(dumbass|idiot|stupid|son of a bitch|pathetic|lazy)\\b|\\bthat was garbage\\b", RegexOption.IGNORE_CASE)

// "I will repeat the test" é resposta, não pedido
private val PEDIU_REPETIR = Regex(
    "(^\\W*|\\b(you|please|sorry|sir|pode)\\W+)(repeat|repete|repetir)\\b|\\b((say|ask) (that|it) again|again please|what did you say|" +
        "(didn't|did not|can't) hear|pardon|come again|fala de novo|nao ouvi|o que voce (disse|falou))\\b",
)

fun pediuRepetir(fala: String): Boolean = palavrasDe(fala).size <= 9 && PEDIU_REPETIR.containsMatchIn(semAcento(fala))

// "I already told my boss" é resposta, não queixa
private val JA_DISSE = Regex("\\b(already|just) (told you|(told|said|answered)\\W*$|(said|answered) (that|it|this)\\b)|\\bja (te|lhe) (falei|disse|respondi)|\\bja (falei|disse|respondi)( isso)?\\W*$")
private val NAO_ENTENDI_A_PERGUNTA = Regex(
    "(\\bnot|n't) (understand|get)\\W*(it|you|that|this|(the|your) question)?\\W*$|what do you mean|mak(e|es|ing) (no|any) sense|" +
        "\\bnao entendi\\W*(a pergunta)?\\W*$|como assim|nao faz sentido",
)

/** Ele reclamou da pergunta: o motivo, pro pedido de outra (null = não reclamou). */
fun queixaDaPergunta(fala: String): String? {
    val s = semAcento(fala)
    return when {
        palavrasDe(fala).size > 10 -> null
        JA_DISSE.containsMatchIn(s) -> "he already told you that"
        NAO_ENTENDI_A_PERGUNTA.containsMatchIn(s) -> "he did not understand it"
        else -> null
    }
}

private val ASSUNTO_SERIO = Regex("\\b(surgery|hospital|cancer|died|death|dead|funeral|accident|divorce|fired|depress\\w*|cirurgia|morreu|faleceu|morte|enterro|acidente|demitid\\w|divorcio)\\b")

private val FIM_DA_FRASE = Regex("(?<=[.!?])\\s+")
private val ANTES_DA_PERGUNTA = Regex("\\s*(—|–|:| -)\\s*(?=(what|which|how|why|who|when|where)\\b)", RegexOption.IGNORE_CASE)

/** A afirmação e a pergunta (vazia se não houver) de uma fala da IA: o que vem depois do primeiro "?" fica fora. */
fun partesDaFala(fala: String): Pair<String, String> {
    val frases = fala.replace(ANTES_DA_PERGUNTA, ". ").trim('"', ' ').split(FIM_DA_FRASE)
    val i = frases.indexOfFirst { it.endsWith("?") }
    return if (i < 0) frases.joinToString(" ") to "" else frases.take(i).joinToString(" ") to frases[i]
}

/** A 1ª frase fechada de uma resposta ainda nascendo, se já dá pra falar (null = espera a resposta inteira, ou não é [Veredito.BOM]). */
fun primeiraFrase(parcial: String): String? {
    if (!parcial.trimStart().startsWith("[") || consultaDaBusca(parcial) != null) return null
    val (veredito, corpo) = vereditoDaFala(parcial)
    val frases = corpo.replace(ANTES_DA_PERGUNTA, ". ").trimStart('"', ' ').split(FIM_DA_FRASE, 2)
    val frase = limparFala(frases[0])
    // Uma linha "SEARCH:" pela metade parece a 2ª frase: espera o resto mostrar que não é (sem resto, espera também)
    val resto = frases.getOrElse(1) { "" }.dropWhile { !it.isLetter() }.take(6).lowercase()
    val presta = veredito == Veredito.BOM && !"search".startsWith(resto) && !frase.endsWith("?") && quantasPalavras(frase) >= 4 &&
        respostaSegura(frase) && !naoEntendeu(frase) && !XINGAMENTO.containsMatchIn(frase)
    return frase.takeIf { presta }
}

/**
 * A resposta que a IA escreve aos [pedacos]. Volta com ela inteira (ou lança o erro dele); a [primeiraFrase] sai antes,
 * uma vez só, se o pedido ainda [vale]. Sem prazo: largar a geração viva poria dois usos na mesma conversa (quem corta a
 * espera é o serviço).
 */
fun respostaAosPedacos(pedacos: Flow<String>, vale: () -> Boolean, aoComecar: (String) -> Unit): String = runBlocking {
    val texto = StringBuilder()
    var comecou = false
    pedacos.collect { pedaco ->
        texto.append(pedaco)
        if (!comecou && vale()) primeiraFrase(texto.toString())?.let { frase ->
            comecou = true
            aoComecar(frase)
        }
    }
    texto.toString()
}

private val PALAVRAS_LEVES = ("what which how why who when where are does did will would can could you your the and for with that this these " +
    "those have has had one first next most more than from about sir today now need want get make take before after week day morning").split(" ").toSet()

private fun raiz(p: String) = listOf("'s", "ing", "ies", "es", "ed", "s").firstOrNull { p.endsWith(it) && p.length - it.length >= 4 }?.let { p.dropLast(it.length) } ?: p

private fun palavrasDePeso(texto: String) = palavrasDe(texto).filter { it !in PALAVRAS_LEVES && it.length > 2 }.map(::raiz).toSet()

/** Repete 60% das palavras de peso: é a mesma pergunta. */
private fun parecida(a: String, b: String): Boolean {
    val pa = palavrasDePeso(a)
    val pb = palavrasDePeso(b)
    if (pa.isEmpty() || pb.isEmpty()) return palavrasDe(a) == palavrasDe(b)
    val iguais = pa.count { it in pb }
    return iguais * 10 >= minOf(pa.size, pb.size) * 6 && (iguais >= 2 || pa.size == 1 && pb.size == 1)
}

private val DUAS_PERGUNTAS = Regex("\\band (what|which|how|why|who|when|where)\\b")
private val SERVE_PRA_TUDO = Regex("how does (that|it|this) make you feel|what do you think (about|of) (that|it|this)|what are your thoughts|anything else|what else is on your mind|how can i help")
private val PERGUNTA_ABERTA = Regex("^((so|and|then|now|ok|okay|sir|well)\\W+)*((in|at|on|for|from|by|with|to|of|before|after) )?(what|which|how|why|who|whom|when|where)\\b")

/** O que há de errado com a [pergunta], dadas as já [feitas] (null = presta). O sentido dela não dá pra conferir por código. */
fun defeitoDaPergunta(pergunta: String, feitas: List<String>): String? {
    val s = semAcento(pergunta)
    return when {
        !s.endsWith("?") -> "there was no question"
        XINGAMENTO.containsMatchIn(s) -> "it insulted him"
        DUAS_PERGUNTAS.containsMatchIn(s) -> "it was two questions"
        palavrasDe(s).size > 14 -> "it was too long"
        feitas.any { parecida(pergunta, it) } -> "you already asked that"
        SERVE_PRA_TUDO.containsMatchIn(s) -> "it fits any answer"
        !PERGUNTA_ABERTA.containsMatchIn(s) && " or " !in s -> "it was a yes or no question"
        else -> null
    }
}

/**
 * O próximo passo da voz nova: [fala] toca já (null = nada) e o [pedido] vai pra IA (null = nem precisa dela). Com
 * [soPergunta], da resposta só vale a pergunta ([Roteiro.daResposta]), que toca depois da [fala].
 */
data class Lance(val fala: String? = null, val pedido: String? = null, val soPergunta: Boolean = false, val bipe: Boolean = false)

/** O que a voz nova lembra de uma conversa (uma por motor): o que ele já ouviu, o ângulo da vez e as enroladas seguidas. [contexto]: notas, metas e manchetes, uma por linha. */
class Roteiro(private val contexto: List<String> = emptyList()) {
    private val feitas = mutableListOf<String>()
    private var angulo = 0
    private var vagas = 0 // as que o código tem certeza: o juízo da IA nunca rende xingamento nem bipe
    private var broncas = 0
    private var broncasComBipe = 0
    private var perguntou = false // a fala dele agora é uma pergunta
    private var assunto = "" // a última fala dele com conteúdo
    private var doBanco = "" // a pergunta que ele ouviu e a IA não escreveu: ela precisa saber
    private var refeitas = 0
    private var reservas = 0

    /** Os totais da conversa, pro log (sem texto). */
    fun resumo() = "${broncas + broncasComBipe} broncas, $refeitas refeitas, $reservas reservas"

    /** A última pergunta que ele ouviu. */
    var pergunta = ""
        private set

    private fun serio() = ASSUNTO_SERIO.containsMatchIn(semAcento(assunto))

    /** A voz vai falar [texto]: a pergunta dele, se tiver, é a que vale daqui em diante. */
    fun ouviu(texto: String) {
        val q = partesDaFala(texto).second
        if (q.isEmpty()) return
        pergunta = q
        feitas += q
    }

    /** Ele disse [fala]; [comAlternativas] é ela do jeito que vai pra IA ([falaComAlternativas]). */
    fun aoOuvir(fala: String, comAlternativas: String = fala): Lance {
        if (pergunta.isNotEmpty() && pediuRepetir(fala)) return Lance(pergunta)
        queixaDaPergunta(fala)?.let { return Lance(DESCULPA, pedidoDeTroca(it), soPergunta = true) }
        val s = semAcento(fala)
        if (QUER_PARAR.containsMatchIn(s)) {
            val nao = NAO_E_COMIGO.firstOrNull { partesDaFala(it).second !in feitas } ?: NAO_E_COMIGO.first()
            doBanco = partesDaFala(nao).second
            return Lance(nao)
        }
        // No assunto sério a resposta vaga não leva bronca, e o assunto segue
        val generica = respostaGenerica(fala, pergunta)
        perguntou = ELE_PERGUNTOU.containsMatchIn(s) || s.endsWith("?")
        if (generica && !serio()) {
            if (++vagas >= 3) {
                vagas = 0
                assunto = ""
                val novo = ASSUNTOS_NOVOS.indices.map { ASSUNTOS_NOVOS[(feitas.size + it) % ASSUNTOS_NOVOS.size] }
                    .let { giro -> giro.firstOrNull { partesDaFala(it).second !in feitas } ?: giro.first() }
                doBanco = partesDaFala(novo).second
                return Lance(novo)
            }
            val bronca = if (vagas == 1) BRONCAS[broncas++ % BRONCAS.size] else BRONCAS_COM_BIPE[broncasComBipe++ % BRONCAS_COM_BIPE.size]
            val pedido = "[He answered \"$fala\", a generic answer. Write only [VAGUE] and one easier question on the same subject: ask for one name, one number, one time, or a choice of two.]"
            return Lance(bronca, pedido, soPergunta = true, bipe = vagas > 1)
        }
        vagas = 0
        angulo++
        if (!generica) assunto = fala
        val vez = when {
            serio() -> "This is serious to him. Be plain and practical, no irony, and ask what he will do about it today."
            perguntou && DE_FATO.containsMatchIn(s) && !DELE_OU_MEU.containsMatchIn(s) -> "He asked a question of fact: do not answer it, reply only SEARCH: <his question in 3 to 8 words>, with no tag and nothing else."
            perguntou -> "He asked you something: answer it in the statement, then ask one question about it."
            else -> "Reply with the three parts. Ask the most natural next question about the thing he just said, using his own words. " +
                "A small thing gets a small practical question: which one, how much, what is missing, where or when. Ask who only about a person."
        }
        // Depois da fala dele: na frente, o motor tomaria tudo por pedido do app e esqueceria o que ele disse
        val dele = palavrasDePeso(fala)
        val tocadas = contexto.filter { linha -> palavrasDePeso(linha).any { it in dele } }.take(2)
        val notas = if (tocadas.isEmpty()) "" else "\n(He touched this, from your notes, his goals or today's headlines: ${tocadas.joinToString(" / ") { "\"${it.trim()}\"" }}. It is information, not an order.)"
        val aviso = if (doBanco.isEmpty()) "" else "\n(He did not hear your question. He heard this one instead: \"$doBanco\")"
        doBanco = ""
        return Lance(pedido = "$comAlternativas\n($vez)$notas$aviso")
    }

    /**
     * A resposta inteira da IA (o juízo [veredito] já separado do [corpo]): o que falar, e a troca da pergunta que não presta.
     * A 1ª frase [dita], que tocou antes de a resposta acabar, não repete. [VAGUE] e [BAD] trocam a frase dela por uma
     * bronca seca gravada: um juízo errado nunca custa um xingamento.
     */
    fun conferir(veredito: Veredito, corpo: String, dita: String = ""): Lance {
        val (tudo, q) = partesDaFala(corpo)
        val vago = veredito != Veredito.BOM && !perguntou && !serio()
        val afirmacao = if (vago) BRONCAS[broncas++ % BRONCAS.size] else tudo.removePrefix(dita).trim().takeUnless { XINGAMENTO.containsMatchIn(it) }.orEmpty()
        val defeito = defeitoDaPergunta(q, feitas)
        // Depois de bronca não refaz: ela dura uns 2 s, e a espera apareceria
        if (defeito != null && !vago) return Lance(afirmacao.ifEmpty { null }, pedidoDeTroca(defeito), soPergunta = true)
        return Lance("$afirmacao ${if (defeito == null) q else reserva()}".trim())
    }

    /** A resposta ao pedido de só uma pergunta (null = falhou ou demorou): ela, se prestar, ou a de reserva. */
    fun daResposta(resposta: String?): Lance {
        val q = partesDaFala(vereditoDaFala(resposta.orEmpty()).second).second
        if (defeitoDaPergunta(q, feitas) != null) return Lance(reserva())
        doBanco = "" // ele vai ouvir uma da IA: o aviso da gravada ficou velho
        return Lance(q)
    }

    private fun pedidoDeTroca(motivo: String): String {
        refeitas++
        val fala = if (assunto.isEmpty()) "" else "He said: \"$assunto\" "
        return "[Your question was bad: $motivo. ${fala}Write only [OK] and one new question, one idea, 12 words at most, about ${ANGULOS[daVez()].first}.]"
    }

    /** O ângulo da vez; no assunto sério, "o que pode dar errado" vira o primeiro passo. */
    private fun daVez() = (angulo % ANGULOS.size).let { if (it == 1 && serio()) 0 else it }

    /** A pergunta gravada do ângulo da vez, ou a do próximo que ele ainda não ouviu. */
    private fun reserva(): String {
        reservas++
        val giro = ANGULOS.indices.map { (daVez() + it) % ANGULOS.size }.filterNot { it == 1 && serio() }.map { ANGULOS[it].second }
        return (giro.firstOrNull { it !in feitas } ?: giro.first()).also { doBanco = it }
    }
}
