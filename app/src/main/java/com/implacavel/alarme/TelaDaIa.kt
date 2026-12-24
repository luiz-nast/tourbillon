// A tela da IA: o que o dono conta de si, as palavras dele que o reconhecedor erra e o que a IA anotou da última conversa, três campos. Sem
// botão de salvar: grava a cada letra. Os dois primeiros vão na instrução da IA de manhã (as notas,
// só enquanto valem: [memoriaVale]), o que faz a conversa continuar de onde parou, em vez de recomeçar do zero, sem virar uma pilha de dias.
package com.implacavel.alarme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** A tela da IA. */
@Composable
fun TelaDaIa(onVoltar: () -> Unit) {
    val memoria by Ajustes.memoriaDaIa.collectAsStateWithLifecycle()
    val memoriaEm by Ajustes.memoriaEm.collectAsStateWithLifecycle()
    var texto by remember { mutableStateOf(Ajustes.sobreMim.value) }
    var suas by remember { mutableStateOf(Ajustes.palavras.value) }
    var lembrado by remember { mutableStateOf(Ajustes.memoriaDaIa.value) }
    // As notas novas da IA (conversa que terminou com a tela aberta) entram no campo; o que ele digita, gravado já limpo, não volta por cima do que está escrito
    LaunchedEffect(memoriaEm) { if (limparAnotacoes(lembrado) != Ajustes.memoriaDaIa.value) lembrado = Ajustes.memoriaDaIa.value }
    TipoSemCorte {
        Column(Modifier.fillMaxSize().imePadding()) {
            val rolagem = rememberScrollState()
            BarraDoApp("What the AI knows", rolavel = rolagem, onVoltar = onVoltar)
            Column(
                Modifier.verticalScroll(rolagem).navigationBarsPadding().padding(start = Espaco.margem, end = Espaco.margem, top = Espaco.conteudo, bottom = Espaco.bloco),
                verticalArrangement = Arrangement.spacedBy(Espaco.bloco),
            ) {
                CampoDaIa("About you", texto, { texto = it.take(SOBRE_MIM_MAX_LETRAS); Ajustes.escreverSobreMim(texto) }, altura = 98.dp, dica = "I'm …, I work with… I want to learn electronics…")
                CampoDaIa("Your words", suas, { suas = it.take(PALAVRAS_MAX_LETRAS); Ajustes.escreverPalavras(suas) }, altura = 74.dp, dica = "Arduino, breadboard, Opala, Nubank…")
                val lembrar: (String) -> Unit = {
                    // Uma nota além do limite não entra: cortar o fim apagaria a última nota, já gravada
                    if (it.lines().count(String::isNotBlank) <= MEMORIA_MAX_LINHAS) {
                        lembrado = it.take(MEMORIA_MAX_LETRAS)
                        // Editar não renova a validade: as notas velhas seguem velhas (o 0 fica para o texto vazio)
                        Ajustes.guardarMemoriaDaIa(lembrado, memoriaEm.takeIf { em -> em > 0 } ?: System.currentTimeMillis())
                    }
                }
                CampoDaIa("What the AI remembers", lembrado, lembrar, altura = 98.dp, dica = "Nothing yet.")
                if (memoria.isNotEmpty() && !memoriaVale(memoriaEm, System.currentTimeMillis())) {
                    Text("These notes are too old: the AI does not use them anymore.", style = MaterialTheme.typography.bodyMedium, color = Cores.tinta2)
                }
                Text("Saved as you type.", style = MaterialTheme.typography.bodyMedium, color = Cores.tinta3)
            }
        }
    }
}

/** Um dos três campos da tela: o [rotulo] 12 dp acima do campo de várias linhas (contorno de 1 dp, raio 12), de [altura] mínima; a [dica] aparece com ele vazio. */
@Composable
private fun CampoDaIa(rotulo: String, valor: String, onMudar: (String) -> Unit, altura: Dp, dica: String) {
    val forma = MaterialTheme.shapes.small
    val estilo = MaterialTheme.typography.bodyLarge
    Column(verticalArrangement = Arrangement.spacedBy(Espaco.conteudo)) {
        Text(rotulo, style = estilo, color = Cores.tinta2)
        BasicTextField(
            value = valor,
            onValueChange = onMudar,
            modifier = Modifier.fillMaxWidth(),
            textStyle = estilo.copy(color = Cores.tinta),
            cursorBrush = SolidColor(Cores.tinta),
            decorationBox = { campo ->
                Box(Modifier.fillMaxWidth().heightIn(min = altura).background(Cores.superficie, forma).border(1.dp, Cores.contorno, forma).padding(horizontal = Espaco.medio, vertical = Espaco.conteudo)) {
                    if (valor.isEmpty()) Text(dica, style = estilo, color = Cores.tinta3)
                    campo()
                }
            },
        )
    }
}
