package com.implacavel.alarme

import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** As regras da voz nova da Talk (RegrasVozNova.kt). */
class VozNovaTest {

    private val abre = "What will you cook for lunch today?"

    @Test
    fun instrucaoNovaNaoLevaNotasMetasNemManchetes() {
        val nova = instrucaoNova(LocalTime.of(5, 10), "I cook.", listOf("Fulano"), LocalDate.of(2027, 3, 5))
        assertTrue(nova.startsWith("You are the morning coach"))
        assertTrue("It is 5:10 AM on Friday, March 5." in nova)
        assertTrue("may mishear: Fulano." in nova && "About him, in his own words:\nI cook." in nova)
        assertFalse("headlines" in nova || "goals" in nova || "notes" in nova)
    }

    @Test
    fun aberturaPegaANotaDoDiaSenaoAPrimeiraSenaoODia() {
        val sexta = LocalDate.of(2027, 3, 5)
        val notas = "Wants to fix the bike (Mar 4)\nDentist on friday at ten (Mar 4)"
        assertTrue("\"Dentist on friday at ten (Mar 4)\"" in aberturaNova("", notas, sexta))
        assertTrue("\"Wants to fix the bike (Mar 4)\"" in aberturaNova("", notas, sexta.plusDays(1)))
        assertTrue("Today is Friday." in aberturaNova("Run more", "", sexta))
        assertTrue("His goals: \"Run more\"" in aberturaNova("Run more", "", sexta))
        assertFalse("goals" in aberturaNova("", "", sexta))
    }

    @Test
    fun respostaGenericaSoQuandoNaoSobraNada() {
        for (fala in listOf("Not much, the usual stuff.", "Tanto faz.", "Não sei, sei lá.", "Uh, maybe, I guess.", "Everything is alright, really.", "Study.")) {
            assertTrue(fala, respostaGenerica(fala, abre))
        }
        for (fala in listOf("Rice and beans.", "Ana.", "Forty.", "No banco.", "Probably the invoices.", "How should I know?", "")) {
            assertFalse(fala, respostaGenerica(fala, abre))
        }
        // "Work" e "study" respondem a quem perguntou qual, onde ou quando
        assertFalse(respostaGenerica("Study.", "Which one comes before breakfast?"))
        assertFalse(respostaGenerica("Work.", "Where are you heading at eight?"))
        assertTrue(respostaGenerica("Work.", "Why are you up so early?"))
        assertFalse(respostaGenerica("Work.", "So, where do you go at eight?"))
        assertFalse(respostaGenerica("All day.", "How long will it take?"))
    }

    @Test
    fun repeteEQueixaNaoConfundemComResposta() {
        for (fala in listOf("Repeat, please.", "Sorry, could you repeat that?", "Pode repetir?", "What did you say?", "Say that again.")) {
            assertTrue(fala, pediuRepetir(fala))
        }
        for (fala in listOf("I will repeat the exam in May", "I have to repeat the whole test with the new phone tomorrow morning")) {
            assertFalse(fala, pediuRepetir(fala))
        }
        for (fala in listOf("I already said that.", "Sir, I just told you.", "Já falei isso.")) {
            assertEquals(fala, "he already told you that", queixaDaPergunta(fala))
        }
        for (fala in listOf("I didn't get the question.", "Como assim?", "That makes no sense.")) {
            assertEquals(fala, "he did not understand it", queixaDaPergunta(fala))
        }
        for (fala in listOf("I already told my landlord", "Já falei com o gerente", "I don't understand my tax form at all")) {
            assertNull(fala, queixaDaPergunta(fala))
        }
    }

    @Test
    fun perguntaQueNaoPresta() {
        val feitas = listOf("Which wall do you paint first?")
        for ((pergunta, defeito) in listOf(
            "" to "there was no question",
            "Who helps you and when do they arrive?" to "it was two questions",
            "What is the one thing about that garden that you would change before the summer ends?" to "it was too long",
            "Which wall will you be painting first?" to "you already asked that",
            "What do you think about that?" to "it fits any answer",
            "Are you taking the bus?" to "it was a yes or no question",
            "Bus or bike?" to null,
            "So, where do you buy the paint?" to null,
            "At what time does the shop open?" to null,
        )) {
            assertEquals(pergunta, defeito, defeitoDaPergunta(pergunta, feitas))
        }
    }

    @Test
    fun falaDaIaCortaDepoisDaPrimeiraPergunta() {
        assertEquals("Bread rests. It needs time." to "How long do you wait?", partesDaFala("Bread rests. It needs time. How long do you wait? Tell me."))
        assertEquals("Bread needs time." to "how long do you wait?", partesDaFala("Bread needs time: how long do you wait?"))
        assertEquals("Bread needs time." to "", partesDaFala("\"Bread needs time.\""))
    }

    @Test
    fun cadaTipoDeFalaLevaOSeuPedido() {
        val r = Roteiro(listOf("Buy a bigger stew pot", "Chuva no fim de semana")).apply { ouviu("Morning. $abre") }
        val vez = r.aoOuvir("A fish stew for my parents")
        assertTrue(vez.pedido!!, vez.pedido!!.startsWith("A fish stew for my parents\n(Ask one natural follow-up question"))
        assertTrue("\"Buy a bigger stew pot\"" in vez.pedido!!)
        assertFalse("Chuva" in vez.pedido!!)
        assertNull(vez.fala)
        assertFalse(vez.soPergunta)
        assertTrue("This is serious" in r.aoOuvir("Meu tio está no hospital").pedido!!)
        for (fala in listOf("When I get home.", "Do the laundry.", "Quando eu chegar.")) assertFalse(fala, "He asked" in r.aoOuvir(fala).pedido!!)
        for (fala in listOf("How do I fix it", "Salt, yes or no?", "Is it bad for bread", "What should I cook?")) assertTrue(fala, "He asked you something" in r.aoOuvir(fala).pedido!!)
        for (fala in listOf("Who invented the telephone?", "How much does a train to Rome cost?", "Who won the last cup")) {
            assertTrue(fala, "reply only SEARCH:" in r.aoOuvir(fala).pedido!!)
        }
        assertEquals(Lance(abre), Roteiro().apply { ouviu(abre) }.aoOuvir("Repeat, please."))
        r.aoOuvir("Is it bad for bread")
        val queixa = r.aoOuvir("What do you mean?")
        assertEquals("My mistake, sir. Let me ask it better.", queixa.fala)
        assertTrue(queixa.soPergunta)
        assertTrue(queixa.pedido!!.startsWith("[Your question was bad: he did not understand it. He said: \"Is it bad for bread\" Write only [OK]"))
    }

    @Test
    fun querDormirOuPararNemChegaNaIa() {
        for (fala in listOf("Can I sleep five more minutes?", "I want to sleep a bit more.", "I'm so tired, stop the alarm please.", "Five more minutes.", "Stop.",
            "Deixa eu dormir só mais um pouco.", "Só mais cinco minutos.", "Desliga o despertador.")) {
            val lance = Roteiro().apply { ouviu(abre) }.aoOuvir(fala)
            assertTrue(fala, lance.fala!!.startsWith("Not my call, sir.") && lance.pedido == null && lance.fala in FALAS_DA_VOZ_NOVA)
        }
        for (fala in listOf("I slept well.", "I need to go to bed early tonight.", "I have to stop smoking.", "I need five more minutes to finish the report.", "Quero estudar mais um pouco.")) {
            assertTrue(fala, Roteiro().aoOuvir(fala).pedido != null)
        }
    }

    @Test
    fun tresVagasSeguidasBroncaBipeEAssuntoNovo() {
        val r = Roteiro().apply { ouviu(abre) }
        val primeira = r.aoOuvir("Nothing.")
        assertEquals("That tells me nothing, sir.", primeira.fala)
        assertTrue(primeira.pedido!!.startsWith("[He answered \"Nothing.\", a generic answer."))
        assertFalse(primeira.bipe)
        val segunda = r.aoOuvir("Whatever.")
        assertEquals("Lazy answer, you dumbass. Wake up.", segunda.fala)
        assertTrue(segunda.bipe)
        val terceira = r.aoOuvir("Maybe.")
        assertTrue(terceira.fala!!.startsWith("New subject, sir. "))
        assertNull(terceira.pedido)
        // A próxima bronca é outra, e a IA fica sabendo da pergunta que ela não escreveu
        r.ouviu(terceira.fala!!)
        assertEquals("Anyone could say that, sir.", r.aoOuvir("Fine.").fala)
        val depois = r.aoOuvir("I will wash the car").pedido!!
        assertTrue(depois, depois.startsWith("I will wash the car\n"))
        assertTrue(depois, depois.endsWith("\n(He did not hear your question. He heard this one instead: \"${partesDaFala(terceira.fala!!).second}\")"))
        // Tudo que ela fala sem a IA está na lista das gravadas
        for (fala in listOf(primeira.fala, segunda.fala, terceira.fala)) assertTrue(fala, fala in FALAS_DA_VOZ_NOVA)
    }

    @Test
    fun perguntaRecusadaRefazUmaVezEDepoisVaiADeReserva() {
        val r = Roteiro().apply { ouviu(abre) }
        r.aoOuvir("A fish stew for my parents")
        assertEquals(Lance("Fish cooks fast. Which fish do you buy?"), r.conferir(Veredito.BOM, "Fish cooks fast. Which fish do you buy?"))
        val recusada = r.conferir(Veredito.BOM, "Stock is the whole stew. Do you like it?")
        assertEquals("Stock is the whole stew.", recusada.fala)
        assertTrue(recusada.soPergunta)
        assertTrue("it was a yes or no question" in recusada.pedido!!)
        assertEquals(Lance("Who buys the fish?"), r.daResposta("[OK] Who buys the fish?"))
        val reserva = r.daResposta(null) // falhou ou passou do prazo
        assertEquals(Lance("What could go wrong with that?"), reserva)
        r.ouviu(reserva.fala!!)
        // A mesma não volta
        assertEquals(Lance("Who else does that depend on?"), r.daResposta("Is it good?"))
        // Depois de uma da IA, o aviso da gravada não vai mais
        assertEquals(Lance("Where is the market?"), r.daResposta("[OK] Where is the market?"))
        assertFalse("did not hear" in r.aoOuvir("Near the port").pedido!!)
    }

    @Test
    fun noAssuntoSerioNadaDeBroncaNemDoQuePodeDarErrado() {
        val r = Roteiro().apply { ouviu(abre) }
        r.aoOuvir("My grandmother has surgery today")
        assertEquals(Lance("What is the very first step, sir?"), r.daResposta(null))
        assertFalse("could go wrong" in r.aoOuvir("What do you mean?").pedido!!)
        for (fala in listOf("I don't know.", "Nothing.")) {
            val vez = r.aoOuvir(fala)
            assertNull(fala, vez.fala)
            assertTrue(fala, "This is serious" in vez.pedido!!)
        }
        assertEquals(Lance("Call the ward. Who goes there?"), r.conferir(Veredito.VAGO, "Call the ward. Who goes there?"))
        assertTrue("This is serious" in Roteiro().aoOuvir("Meu avô faleceu").pedido!!)
    }

    @Test
    fun oJuizoDaIaViraBroncaSecaSemBipeESemXingar() {
        val r = Roteiro().apply { ouviu(abre) }
        r.aoOuvir("When it is finished")
        assertEquals(Lance("That tells me nothing, sir. What could go wrong with that?"), r.conferir(Veredito.VAGO, "Wake up, lazy man."))
        assertEquals(Lance("Anyone could say that, sir. Which pot?"), r.conferir(Veredito.PESSIMO, "Garbage, dumbass. Which pot?"))
        // Vaga só pro juízo dela não conta pro xingamento gravado
        assertEquals("Too vague, sir.", r.aoOuvir("Nothing.").fala)
        // Xingou num [OK]: a frase não sai; na pergunta dele, [VAGUE] não é bronca
        assertEquals(Lance("Which fish?"), r.conferir(Veredito.BOM, "Fish, you idiot. Which fish?"))
        // Resposta com conteúdo: o juízo dela não vira bronca, seja em que língua for
        r.aoOuvir("The neighbor dog barked all night and I barely slept")
        assertEquals(Lance("Who owns it?"), r.conferir(Veredito.VAGO, "Who owns it?"))
        // Curta: a frase dela não sai, só a pergunta
        r.aoOuvir("The red one")
        assertTrue(r.curta)
        assertEquals(Lance("Where does it stop?"), r.conferir(Veredito.BOM, "Red buses are often late. Where does it stop?"))
        r.aoOuvir("Is salt bad for bread?")
        assertEquals(Lance("Salt slows the yeast. How much salt goes in?"), r.conferir(Veredito.VAGO, "Salt slows the yeast. How much salt goes in?"))
    }

    @Test
    fun primeiraFraseSoQuandoJaDaPraFalar() {
        assertEquals("Fish cooks in minutes, sir.", primeiraFrase("[OK] Fish cooks in minutes, sir. Which"))
        for (parcial in listOf(
            "[VAGUE] Wake up, sir, and name it. What",
            "[OK] Wake up, you lazy man. What",
            "[OK] Fish cooks in minutes, sir.", // ainda não se sabe se acabou
            "Fish cooks in minutes, sir. Which", // sem o juízo na frente
            "[OK] Which fish do you buy? And",
            "[OK] Good point, sir. What",
            "[OK] SEARCH: who is Dr. Silva",
            "[SEARCH: flight to Rome] [OK] Prices change. What",
            "[OK] Let me check that.\nSEARCH: transistor",
            "[OK] Let me check that.\nSEA", // a busca ainda pela metade
            "[OK] Let me check that.\nSEARCH:",
            "[OK] You should sleep a little more. What",
            "I did not get that, sir. Say",
            "[OK] I did not get that. Say",
        )) assertNull(parcial, primeiraFrase(parcial))
        assertEquals("flight to Rome cost", consultaDaBusca("[SEARCH: flight to Rome cost] [OK] Prices change."))
        assertEquals("last cup winner", consultaDaBusca("[SEARCH] last cup winner"))
        assertNull(consultaDaBusca("Search your bag first."))
    }

    /** A IA de mentira: escreve os [pedacos] e acaba com [erro]. */
    private fun modeloFalso(
        vararg pedacos: String,
        erro: Throwable? = null,
        vale: Boolean = true,
        ditas: MutableList<String>,
    ) = respostaAosPedacos(
        flow {
            pedacos.forEach { emit(it) }
            erro?.let { throw it }
        },
        { vale },
    ) { ditas += it }

    @Test
    fun respostaAosPedacosFalaA1aFraseUmaVezEFalhaSemFicarPresa() {
        val pedacos = arrayOf("[OK] Fish cooks", " in minutes, sir.", " Which", " fish do you buy?")
        val ditas = mutableListOf<String>()
        assertEquals(pedacos.joinToString(""), modeloFalso(*pedacos, ditas = ditas))
        assertEquals(listOf("Fish cooks in minutes, sir."), ditas)
        // Cancelado: a IA termina de escrever e nada é dito
        ditas.clear()
        modeloFalso(*pedacos, vale = false, ditas = ditas)
        // SEARCH: a resposta volta inteira, pra busca
        assertEquals("SEARCH: who invented it", modeloFalso("SEARCH:", " who invented it", ditas = ditas))
        assertEquals(emptyList<String>(), ditas)
        // Erro no meio: lança, com a 1ª frase já dita
        assertTrue(runCatching { modeloFalso(*pedacos, erro = IllegalStateException(), ditas = ditas) }.isFailure)
        assertEquals(1, ditas.size)
    }

    @Test
    fun aRespostaInteiraNaoRepeteA1aFrase() {
        val r = Roteiro().apply { ouviu(abre) }
        r.aoOuvir("A fish stew for my parents")
        val dita = "Fish cooks fast."
        assertEquals(Lance("Which fish do you buy?"), r.conferir(Veredito.BOM, "Fish cooks fast. Which fish do you buy?", dita))
        // Sem pergunta: nada a falar agora, pede só a pergunta; atrasada ou faltando, a de reserva
        val sem = r.conferir(Veredito.BOM, dita, dita)
        assertNull(sem.fala)
        assertTrue(sem.soPergunta)
        assertEquals(Lance("What could go wrong with that?"), r.daResposta(null))
        assertEquals("0 broncas, 1 refeitas, 1 reservas", r.resumo())
    }
}
