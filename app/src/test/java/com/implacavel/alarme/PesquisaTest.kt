package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** O tratamento do que a busca trouxe, antes da IA (Pesquisa.kt): a divisão em frases e o corte do resultado. */
class PesquisaTest {

    @Test
    fun asNoticiasCabemMesmoComSeisFatosLongos() {
        val fatos = (1..6).map { "$it".repeat(200) }
        val noticias = listOf("Chip makers rise - Reuters", "New transistor record - Nature", "Coffee price falls - BBC")
        val texto = resultadoDaBusca(fatos, noticias)!!
        assertTrue(texto.endsWith("Recent news:\n- Chip makers rise\n- New transistor record\n- Coffee price falls"))
        assertTrue(texto.length <= RESULTADO_MAX_LETRAS)
        // Os fatos entram inteiros e em ordem, enquanto cabem
        val vao = texto.substringBefore("Recent news:").lines().filter { it.startsWith("- ") }.map { it.drop(2) }
        assertEquals(fatos.take(4), vao)
    }

    @Test
    fun titulosDeSecaoETrechoNaoColamNasFrases() {
        val texto = "first working transistor was invented in 1947 by Bardeen\n" +
            "A transistor is a semiconductor device used to amplify signals.\n\n\n" +
            "== History ==\n" +
            "The transistor replaced the vacuum tube in most radios."
        assertEquals(
            setOf(
                "Transistor: first working transistor was invented in 1947 by Bardeen",
                "Transistor: A transistor is a semiconductor device used to amplify signals.",
                "Transistor: The transistor replaced the vacuum tube in most radios.",
            ),
            fatosRelevantes(listOf("Transistor" to texto), "transistor").toSet(),
        )
    }

    @Test
    fun fraseQueComecaComAcentoSeSepara() {
        val texto = "O café é uma bebida feita dos grãos torrados. É o café mais vendido do Brasil hoje. Às vezes o café é servido gelado no verão."
        assertEquals(
            setOf(
                "Café: O café é uma bebida feita dos grãos torrados.",
                "Café: É o café mais vendido do Brasil hoje.",
                "Café: Às vezes o café é servido gelado no verão.",
            ),
            fatosRelevantes(listOf("Café" to texto), "café").toSet(),
        )
    }

    @Test
    fun palavrasComOMesmoComecoContamUmaVezSo() {
        val fontes = listOf("A" to "Every transistor needs some silicon to work.", "B" to "Coffee and silicon prices rose 5% together this year.")
        assertEquals("B", fatosRelevantes(fontes, "transistor transistors coffee silicon").first().substringBefore(":"))
    }
}
