// O editor da corrente de atividades, o mesmo no editor de alarme e no teste dos ajustes: o cabeçalho "Chain", as etapas (linha
// fechada com a alça de arrastar; aberta, com o campo do valor e Move up / Move down / Remove) e a grade "Add a step".
package com.implacavel.alarme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// Estes números compensam o padding vertical de 8 dp da Linha (a maquete não tem) e o de 6 dp dos botões de texto; não são tokens do docs/design.md.
private val FOLGA_DA_LINHA = 12.dp // cabeçalho "Chain" cede isto à 1ª linha; o campo da linha aberta sobe isto, colado ao cabeçalho
private val FOLGA_DO_BOTAO = 6.dp // padding horizontal dos botões da linha aberta: o texto do 1º alinha na margem se o botão recuar isto
private val FOLGA_DO_REMOVE = 11.dp // vão antes do Remove: 12 não cabe nos 312 dp e quebraria o botão
private val FOLGA_DO_ADD = 3.dp // "Add a step" desce isto abaixo da última linha

/** Abre a lista dos objetos, com o [atual] marcado, e chama `aoEscolher` com o id escolhido. */
typealias AbrirObjetos = (atual: String?, aoEscolher: (String) -> Unit) -> Unit

/**
 * A [corrente] com tudo pra mexer nela; [onMudar] recebe a nova. [antes] é o vão acima do cabeçalho. No [teste] a etapa mostra o
 * que o teste toca de verdade ([meta]): tempos curtos fixos, sem campo do valor; só o Game, que vale o que o dono pôs, tem o campo.
 */
@Composable
fun EditorDaCorrente(corrente: List<Etapa>, onMudar: (List<Etapa>) -> Unit, onObjetos: AbrirObjetos, antes: Dp, teste: Boolean = false) {
    var aberta by remember { mutableStateOf<Int?>(null) }
    // Se a corrente muda no meio do arraste, o gesto morre sem onDragCancel: a chave solta a linha
    var arrastando by remember(corrente) { mutableStateOf<Int?>(null) }
    var deslocamento by remember { mutableFloatStateOf(0f) }
    val alturas = remember { mutableMapOf<Int, Int>() }
    val haptico = LocalHapticFeedback.current
    fun destinoAgora(de: Int) = destinoDoArraste(List(corrente.size) { alturas[it] ?: 0 }, de, deslocamento)
    fun mover(de: Int, para: Int) = onMudar(corrente.toMutableList().also { it.add(para, it.removeAt(de)) })

    // A 1ª linha tem folga própria: o cabeçalho cede parte do espaço dele pra ela, como na maquete
    Text(
        "Chain",
        style = tipo(MaterialTheme.typography.titleMedium),
        modifier = Modifier.padding(start = Espaco.margem, top = antes).layout { medida, restricoes ->
            val texto = medida.measure(restricoes)
            layout(texto.width, texto.height - FOLGA_DA_LINHA.roundToPx()) { texto.place(0, 0) }
        },
    )
    if (corrente.isEmpty()) {
        Text(
            "No steps. Add one below.",
            style = tipo(MaterialTheme.typography.bodyLarge),
            color = Cores.tinta2,
            modifier = Modifier.padding(start = Espaco.margem, top = Espaco.bloco, end = Espaco.margem, bottom = Espaco.medio - FOLGA_DO_ADD),
        )
    }
    val objetos by Objetos.todos.collectAsStateWithLifecycle()
    corrente.forEachIndexed { i, etapa ->
        val objeto = objetos.firstOrNull { it.id == etapa.objeto && !it.apagado }
        val ultima = i == corrente.lastIndex
        val noArraste = arrastando == i
        // A Walk pede dois tempos; logo depois de outra ele já saiu de casa, e o teste tem o prazo curto dele
        val comPreparo = !teste && etapa.atividade == Atividade.WALK && corrente.getOrNull(i - 1)?.atividade != Atividade.WALK
        Column(
            Modifier
                .onSizeChanged { alturas[i] = it.height }
                .zIndex(if (noArraste) 1f else 0f)
                .graphicsLayer {
                    translationY = when (val de = arrastando) {
                        null -> 0f
                        i -> deslocamento
                        else -> recuoDaVizinha(i, de, destinoAgora(de), alturas[de] ?: 0).toFloat()
                    }
                }
                .then(if (noArraste) Modifier.background(Cores.fundo) else Modifier),
        ) {
            Linha(
                onClick = { aberta = if (aberta == i) null else i },
                divisor = aberta != i && !ultima,
                fim = {
                    // 48 dp de alvo com o desenho de 24 em x=336
                    Box(
                        Modifier.size(48.dp).offset(x = Espaco.conteudo).pointerInput(i, corrente) {
                            detectDragGestures(
                                onDragStart = { arrastando = i; deslocamento = 0f },
                                onDrag = { mudanca, arraste ->
                                    mudanca.consume()
                                    val anterior = destinoAgora(i)
                                    deslocamento += arraste.y
                                    if (destinoAgora(i) != anterior) haptico.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                },
                                onDragEnd = {
                                    val destino = destinoAgora(i)
                                    arrastando = null
                                    if (destino != i) {
                                        mover(i, destino)
                                        aberta = null
                                    }
                                },
                                onDragCancel = { arrastando = null; deslocamento = 0f },
                            )
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(painterResource(R.drawable.ic_alca), contentDescription = "Drag to reorder", tint = Cores.tinta3) }
                },
            ) {
                Text(etapa.atividade.rotulo, style = tipo(MaterialTheme.typography.bodyLarge))
                // aberta, o subtítulo segue completo ("10 phrases"): só a unidade ficaria como rótulo órfão acima do campo
                Text(
                    when {
                        etapa.atividade == Atividade.PHOTO -> objeto?.nome ?: "Object deleted: 30 phrases instead"
                        comPreparo -> "${etapa.preparo} min to get ready, ${etapa.valor} to walk"
                        else -> descricao(etapa, teste)
                    }, style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
            }
            if (aberta == i) {
                val editavel = etapa.atividade != Atividade.PHOTO && (!teste || etapa.atividade == Atividade.GAME)
                fun mudar(nova: Etapa) = onMudar(corrente.toMutableList().also { l -> l[i] = nova })
                if (etapa.atividade == Atividade.PHOTO) {
                    Linha(onClick = { onObjetos(etapa.objeto) { mudar(etapa.copy(objeto = it)) } }, divisor = false, fim = { Seta() }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Espaco.medio), verticalAlignment = Alignment.CenterVertically) {
                            Miniatura(remember(etapa.objeto, objeto?.mudadoEm) { Objetos.foto(etapa.objeto) }, 48.dp)
                            Column {
                                Text(objeto?.nome ?: "Choose an object", style = tipo(MaterialTheme.typography.bodyLarge))
                                objeto?.let { Text("${it.fotos.size} photos", style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2) }
                            }
                        }
                    }
                }
                Linha(divisor = !ultima) {
                    // Na ordem em que acontecem, cada um com o nome ao lado; os botões descem pra linha de baixo
                    if (comPreparo) {
                        FlowRow(Modifier.offset(y = -FOLGA_DA_LINHA), horizontalArrangement = Arrangement.spacedBy(Espaco.bloco), verticalArrangement = Arrangement.spacedBy(Espaco.conteudo)) {
                            CampoComNome("to get ready", etapa.preparo, FAIXA_DO_PREPARO) { mudar(etapa.copy(preparo = it)) }
                            CampoComNome("to walk", etapa.valor) { mudar(etapa.copy(valor = it)) }
                        }
                    }
                    // Campo colado ao cabeçalho (0 acima, 24 abaixo); se não couber na largura (fonte grande), os botões descem pra linha de baixo
                    FlowRow(Modifier.offset(x = if (editavel && !comPreparo) 0.dp else -FOLGA_DO_BOTAO, y = -FOLGA_DA_LINHA), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                        if (editavel && !comPreparo) {
                            CampoDoValor(etapa.valor) { mudar(etapa.copy(valor = it)) }
                            Spacer(Modifier.size(FOLGA_DO_BOTAO))
                        }
                        BotaoDaLinha("Move up", Cores.tinta2, habilitado = i > 0) { mover(i, i - 1); aberta = i - 1 }
                        BotaoDaLinha("Move down", Cores.tinta2, habilitado = !ultima) { mover(i, i + 1); aberta = i + 1 }
                        Spacer(Modifier.size(FOLGA_DO_REMOVE))
                        BotaoDaLinha("Remove", Cores.destaque) {
                            onMudar(corrente.toMutableList().also { l -> l.removeAt(i) })
                            aberta = null
                        }
                    }
                }
            }
        }
    }
    Column(Modifier.padding(start = Espaco.margem, top = FOLGA_DO_ADD, end = Espaco.margem)) {
        Text("Add a step", style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
        Spacer(Modifier.height(Espaco.conteudo))
        // Três colunas iguais, como na maquete
        Atividade.entries.chunked(3).forEachIndexed { r, grupo ->
            if (r > 0) Spacer(Modifier.height(Espaco.conteudo))
            // Medium (labelLarge), como o Save: o Chip da fundação herda o corpo Regular
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(horizontalArrangement = Arrangement.spacedBy(Espaco.conteudo)) {
                    grupo.forEach { a ->
                        Chip(a.rotulo, modifier = Modifier.weight(1f), onClick = {
                            // A etapa Object só entra na corrente com o objeto escolhido
                            if (a == Atividade.PHOTO) onObjetos(null) { onMudar(corrente + Etapa(a, a.padrao, objeto = it)) }
                            else onMudar(corrente + Etapa(a, a.padrao))
                        })
                    }
                    repeat(3 - grupo.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** O [CampoDoValor] com o [nome] à direita; o leitor de tela lê os dois juntos. */
@Composable
private fun CampoComNome(nome: String, valor: Int, faixa: IntRange = FAIXA_DA_ETAPA, onValor: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Espaco.pequeno)) {
        CampoDoValor(valor, faixa, Modifier.semantics { contentDescription = "Minutes $nome, $valor" }, onValor)
        Text(nome, Modifier.clearAndSetSemantics {}, style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
    }
}

/** O campo do valor da linha aberta: 56 x 48, cabe 1000; a corrente só recebe números da [faixa]. */
@Composable
private fun CampoDoValor(valor: Int, faixa: IntRange = FAIXA_DA_ETAPA, modifier: Modifier = Modifier, onValor: (Int) -> Unit) {
    // O que está digitado, vazio ou em construção; null sem foco, e aparece o valor de verdade
    var digitado by remember { mutableStateOf<TextFieldValue?>(null) }
    var focado by remember { mutableStateOf(false) }
    // Tocar seleciona tudo, pra digitar por cima: num efeito, porque o próprio toque põe o cursor logo depois do foco
    LaunchedEffect(focado) { digitado = if (focado) valor.toString().let { TextFieldValue(it, TextRange(0, it.length)) } else null }
    val tirarFoco = LocalFocusManager.current
    val forma = MaterialTheme.shapes.small
    BasicTextField(
        value = digitado ?: TextFieldValue(valor.toString()),
        onValueChange = { novo ->
            val numeros = novo.text.filter(Char::isDigit).take(4)
            digitado = novo.copy(text = numeros)
            numeros.toIntOrNull()?.let { onValor(it.coerceIn(faixa)) }
        },
        modifier = modifier.onFocusChanged { focado = it.isFocused }.size(56.dp, 48.dp).clip(forma).background(Cores.superficie).border(1.dp, Cores.contorno, forma),
        textStyle = tipo(MaterialTheme.typography.bodyLarge).copy(color = Cores.tinta, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(Cores.tinta),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { tirarFoco.clearFocus() }),
        decorationBox = { campo -> Box(Modifier.size(56.dp, 48.dp), contentAlignment = Alignment.Center) { campo() } },
    )
}

/** Botão de texto de 48 dp da linha aberta, justo ao texto: três cabem ao lado do campo. */
@Composable
private fun BotaoDaLinha(texto: String, cor: Color, habilitado: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = habilitado,
        modifier = Modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = FOLGA_DO_BOTAO),
        colors = ButtonDefaults.textButtonColors(contentColor = cor, disabledContentColor = cor.copy(alpha = 0.38f)),
    ) { Text(texto, maxLines = 1) }
}

/** "20 minutes", "1 phrase": o valor da [etapa] e a unidade; no [teste], o que o teste toca ([meta]). */
internal fun descricao(etapa: Etapa, teste: Boolean): String {
    val a = etapa.atividade
    val (quantos, unidade) = when {
        !teste -> etapa.valor.toLong() to a.unidade
        a == Atividade.REPEAT || a == Atividade.GAME -> meta(etapa, true) to a.unidade
        meta(etapa, true) % 60_000 == 0L -> meta(etapa, true) / 60_000 to "min"
        else -> meta(etapa, true) / 1000 to "sec"
    }
    val nome = when (unidade) {
        "min" -> "minute"
        "sec" -> "second"
        else -> unidade.removeSuffix("s")
    }
    return "$quantos $nome${if (quantos == 1L) "" else "s"}"
}

/** Pra onde vai a etapa [de] arrastada [deslocamento] px, com a altura [alturas] de cada linha: passa de uma vizinha quando cruza a metade dela. */
internal fun destinoDoArraste(alturas: List<Int>, de: Int, deslocamento: Float): Int {
    var destino = de
    var resto = deslocamento
    while (resto > 0 && destino < alturas.lastIndex && resto > alturas[destino + 1] / 2f) resto -= alturas[++destino]
    while (resto < 0 && destino > 0 && -resto > alturas[destino - 1] / 2f) resto += alturas[--destino]
    return destino
}

/** Quanto a linha [i] sai do lugar pra abrir espaço à etapa [de], de [altura] px, que cairia em [destino]. */
internal fun recuoDaVizinha(i: Int, de: Int, destino: Int, altura: Int): Int = when (i) {
    in de + 1..destino -> -altura
    in destino..<de -> altura
    else -> 0
}
