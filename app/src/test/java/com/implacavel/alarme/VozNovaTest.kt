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
    fun instrucaoNovaTerminaComOsMesmosBlocosDaDeAntes() {
        val dia = LocalDate.of(2027, 3, 5)
        val nova = instrucaoNova(listOf("Chuva no fim de semana"), "Ler mais", LocalTime.of(5, 10), "I cook.", "Bought a bike (Mar 4)", listOf("Fulano"), dia)
        val antiga = instrucaoDoTreinador(listOf("Chuva no fim de semana"), "Ler mais", LocalTime.of(5, 10), "I cook.", "Bought a bike (Mar 4)", listOf("Fulano"), dia)
        fun blocos(s: String) = s.substring(s.indexOf("Words he often says"))
        assertEquals(blocos(antiga), blocos(nova))
        assertTrue(nova.startsWith("You are the morning coach"))
        assertTrue("It is 5:10 AM on Friday, March 5." in nova)
        assertTrue("You: $FALA_NAO_ENTENDI\n\nWords he often says" in nova)
    }

    @Test
    fun aberturaPegaANotaDoDiaSenaoAPrimeira() {
        val sexta = LocalDate.of(2027, 3, 5)
        val notas = "Wants to fix the bike (Mar 4)\nDentist on friday at ten (Mar 4)"
        assertTrue("\"Dentist on friday at ten (Mar 4)\"" in aberturaNova(emptyList(), notas, sexta))
        assertTrue("\"Wants to fix the bike (Mar 4)\"" in aberturaNova(emptyList(), notas, sexta.plusDays(1)))
        assertEquals(pedidoDeAbertura(listOf("Chuva")), aberturaNova(listOf("Chuva"), "", sexta))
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
        val r = Roteiro().apply { ouviu("Morning. $abre") }
        val vez = r.aoOuvir("A fish stew for my parents")
        assertEquals("A fish stew for my parents\n(Reply with the three parts. Ask about what could go wrong with it, or about why it matters to him if that fits better.)", vez.pedido)
        assertNull(vez.fala)
        assertFalse(vez.soPergunta)
        assertTrue("This is serious" in r.aoOuvir("Meu tio está no hospital").pedido!!)
        for (fala in listOf("When I get home.", "Do the laundry.", "Quando eu chegar.")) assertFalse(fala, "He asked you something" in r.aoOuvir(fala).pedido!!)
        for (fala in listOf("How do I fix it", "Salt, yes or no?")) assertTrue(fala, "He asked you something" in r.aoOuvir(fala).pedido!!)
        assertTrue("He asked you something" in r.aoOuvir("Is it bad for bread").pedido!!)
        assertEquals(Lance(abre), r.aoOuvir("Repeat, please."))
        val queixa = r.aoOuvir("What do you mean?")
        assertEquals("My mistake, sir. Let me ask it better.", queixa.fala)
        assertTrue(queixa.soPergunta)
        assertTrue(queixa.pedido!!.startsWith("[Your question was bad: he did not understand it. He said: \"Is it bad for bread\" Write only [OK]"))
    }

    @Test
    fun tresVagasSeguidasBroncaBipeEAssuntoNovo() {
        val r = Roteiro().apply { ouviu(abre) }
        val primeira = r.aoOuvir("Nothing.")
        assertEquals("That tells me nothing, sir.", primeira.fala)
        assertTrue(primeira.pedido!!.startsWith("[He answered \"Nothing.\". That is a generic answer, and he already heard: \"That tells me nothing, sir.\""))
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
        r.conferir(Veredito.VAGO, "Call the ward. Who goes there?")
        assertFalse(r.bipa(Veredito.VAGO))
        assertTrue("This is serious" in Roteiro().aoOuvir("Meu avô faleceu").pedido!!)
    }

    @Test
    fun broncaDaIaNaoRefazEBipaNaSegunda() {
        val r = Roteiro().apply { ouviu(abre) }
        r.aoOuvir("The sofa will swim home")
        val primeira = r.conferir(Veredito.VAGO, "Wake up, lazy man.")
        assertEquals(Lance("Wake up, lazy man. What could go wrong with that?"), primeira)
        assertTrue(r.conferir(Veredito.VAGO, "Again? Which pot?").bipe)
        assertTrue(r.conferir(Veredito.PESSIMO, "Garbage. What time is lunch?").bipe)
    }

    @Test
    fun primeiraFraseSoQuandoJaDaPraFalar() {
        assertEquals(Veredito.BOM to "Fish cooks in minutes, sir.", primeiraFrase("[OK] Fish cooks in minutes, sir. Which"))
        assertEquals(Veredito.VAGO to "Wake up, you lazy man.", primeiraFrase("[VAGUE] Wake up, you lazy man. What"))
        for (parcial in listOf(
            "[OK] Fish cooks in minutes, sir.", // ainda não se sabe se acabou
            "Fish cooks in minutes, sir. Which", // sem o juízo na frente
            "[OK] Which fish do you buy? And",
            "[OK] Good point, sir. What",
            "[OK] SEARCH: who is Dr. Silva",
            "[OK] Let me check that.\nSEARCH: transistor",
            "[OK] Let me check that.\nSEA", // a busca ainda pela metade
            "[OK] Let me check that.\nSEARCH:",
            "[OK] You should sleep a little more. What",
            "I did not get that, sir. Say",
            "[OK] I did not get that. Say",
        )) assertNull(parcial, primeiraFrase(parcial))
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
    ) { _, frase -> ditas += frase }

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
        // O bipe foi antes da 1ª frase
        assertTrue(r.bipa(Veredito.PESSIMO))
        assertFalse(r.conferir(Veredito.PESSIMO, "$dita Which pot?", dita).bipe)
        assertEquals("1 broncas, 1 refeitas, 1 reservas", r.resumo())
    }
}
