// A tela de ajustes, numa rolagem só com quatro grupos: as permissões do alarme, os sons e os volumes, a IA e os testes (com a chave "Ring first").
@file:OptIn(ExperimentalMaterial3Api::class)

package com.implacavel.alarme

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.implacavel.alarme.jogo.Mapa
import kotlin.math.roundToInt

/** Os ajustes. [onSons], [onTeste], [onIa] e [onObjetos] abrem as telas de sons, do teste da corrente, da IA e dos objetos. */
@Composable
fun TelaDeAjustes(onSons: () -> Unit, onTeste: () -> Unit, onIa: () -> Unit, onObjetos: AbrirObjetos, onVoltar: () -> Unit) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    val sons by Sons.lista.collectAsStateWithLifecycle()
    val volumeDaVoz by Ajustes.volumeDaVoz.collectAsStateWithLifecycle()
    val volumeDaMusica by Ajustes.volumeDaMusica.collectAsStateWithLifecycle()
    val tocarAntes by Ajustes.tocarAntes.collectAsStateWithLifecycle()
    val mapaDoTeste by Ajustes.mapaDoTeste.collectAsStateWithLifecycle()
    val vozNova by Ajustes.vozNova.collectAsStateWithLifecycle()
    var escolhendoMapa by rememberSaveable { mutableStateOf(false) }

    // Permissões do alarme: relidas toda vez que a tela volta (do diálogo do sistema ou das Configurações)
    val faltam = lidoAoVoltar { Poder.entries.filterNot { it.liberado(ctx) } }
    // Permissões com diálogo do sistema (notificação, microfone, câmera, localização). Negada
    // uma vez, o diálogo ainda volta (rationale true); depois disso o sistema não pergunta mais, e o toque abre as Configurações.
    var pedidoDaLinha by remember { mutableStateOf<Poder?>(null) }
    val pedirPermissao = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        pedidoDaLinha?.let { poder ->
            val falta = poder.permissaoFaltando(ctx)
            if (falta != null && activity?.shouldShowRequestPermissionRationale(falta) != true) poder.abrirConfiguracao(ctx)
        }
        pedidoDaLinha = null
    }
    val liberar: (Poder) -> Unit = { poder ->
        if (poder.permissaoFaltando(ctx) != null) {
            pedidoDaLinha = poder
            pedirPermissao.launch(poder.pedido)
        } else {
            poder.abrirConfiguracao(ctx)
        }
    }

    val testar = lancadorDeTeste()

    if (escolhendoMapa) EscolhaDoMapa(mapaDoTeste, { Ajustes.escolherMapaDoTeste(it); escolhendoMapa = false }, { escolhendoMapa = false })
    val rolagem = rememberScrollState()
    TipoSemCorte {
        Column(Modifier.fillMaxSize()) {
            BarraDoApp("Settings", rolavel = rolagem, onVoltar = onVoltar)
            Column(
                Modifier.verticalScroll(rolagem).navigationBarsPadding().padding(top = Espaco.conteudo, bottom = Espaco.bloco),
                verticalArrangement = Arrangement.spacedBy(Espaco.bloco),
            ) {
                val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
                // O vão até o grupo seguinte é o da maquete, medido do texto da última linha: 3 dp a mais depois do volume e da linha de duas linhas
                Grupo("Permissions", duasLinhas = true, recuoFim = if (samsung) 0.dp else (-3).dp) {
                    faltam.forEach { LinhaDoPoder(it.titulo, "${it.explicacao}. Tap to allow.", divisor = samsung || it != faltam.last()) { liberar(it) } }
                    if (faltam.isEmpty()) {
                        Linha(divisor = samsung) {
                            Text("All allowed", style = MaterialTheme.typography.bodyLarge)
                            Text("The alarm can ring, hear and see you", style = MaterialTheme.typography.bodyMedium, color = Cores.tinta2)
                        }
                    }
                    if (samsung) {
                        Nota(
                            "The app cannot check one thing: in the phone's Settings › Battery › Background usage limits, " +
                                "keep it out of \"Sleeping apps\" and \"Deep sleeping apps\".",
                        )
                    }
                }
                Grupo("Sounds", duasLinhas = false, recuoFim = (-3).dp) {
                    val quantos = when (sons.size) {
                        0 -> "No sounds"
                        1 -> "1 sound"
                        else -> "${sons.size} sounds"
                    }
                    Linha(onClick = onSons, fim = { Text(quantos, style = MaterialTheme.typography.bodyMedium, color = Cores.tinta2); Seta() }) {
                        Text("Sound library", style = MaterialTheme.typography.bodyLarge)
                    }
                    VolumeDaMusica(volumeDaMusica, Ajustes::escolherVolumeDaMusica)
                    VolumeDaVoz(volumeDaVoz, Ajustes::escolherVolumeDaVoz)
                }
                Grupo("AI", duasLinhas = true, recuoFim = (-3).dp) { LinhaQueAbre("What the AI knows", "About you, Your words, memory", onIa) }
                Grupo("Tests", duasLinhas = true) {
                    // A linha toda é a chave (um foco só para o leitor de tela); o Interruptor dentro dela só mostra o estado
                    Linha(Modifier.toggleable(tocarAntes, role = Role.Switch, onValueChange = Ajustes::escolherTocarAntes), fim = { Interruptor(tocarAntes, null, Modifier.padding(start = Espaco.conteudo)) }) {
                        Text("Ring first", style = MaterialTheme.typography.bodyLarge)
                        Text(if (tocarAntes) "Rings in 10 s, then say STOP" else "The activity opens in about 5 s", style = MaterialTheme.typography.bodyMedium, color = Cores.tinta2)
                    }
                    Linha(Modifier.toggleable(vozNova, role = Role.Switch, onValueChange = Ajustes::escolherVozNova), fim = { Interruptor(vozNova, null, Modifier.padding(start = Espaco.conteudo)) }) {
                        Text("New voice", style = MaterialTheme.typography.bodyLarge)
                    }
                    LinhaQueAbre("Test a chain", "Run a chain with short times", onTeste, divisor = true)
                    val testes = listOf(Atividade.GAME) + (Atividade.entries - Atividade.GAME)
                    testes.forEach { atividade ->
                        Linha(
                            onClick = {
                                val etapa = Etapa(atividade, atividade.padrao)
                                if (atividade == Atividade.PHOTO) onObjetos(null) { testar(etapa.copy(objeto = it)) } else testar(etapa)
                            },
                            divisor = atividade != testes.last(),
                            fim = { Icon(painterResource(R.drawable.ic_play), contentDescription = null, tint = Cores.tinta3) },
                        ) { Text("Test ${atividade.rotulo.lowercase()}", style = MaterialTheme.typography.bodyLarge) }
                        if (atividade == Atividade.GAME) LinhaQueAbre("Game map", mapaDoTeste?.let(Mapa::nomeDe) ?: "Random", { escolhendoMapa = true }, divisor = true)
                    }
                    Nota("Test beeps are quiet. Back and Next move between the steps. Cancel test ends it.")
                }
            }
        }
    }
}

/** A escolha do "Game map": Random e os mapas do jogo (os nomes vêm do `:jogo`), um chip cada; o atual leva o visto. */
@Composable
private fun EscolhaDoMapa(atual: String?, onEscolher: (String?) -> Unit, onFechar: () -> Unit) {
    val opcoes = listOf<String?>(null) + Mapa.ids
    Dialogo("Game map", onFechar) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            opcoes.chunked(2).forEach { par ->
                Row(Modifier.padding(bottom = Espaco.conteudo), horizontalArrangement = Arrangement.spacedBy(Espaco.conteudo)) {
                    par.forEach { id -> Chip(id?.let(Mapa::nomeDe) ?: "Random", { onEscolher(id) }, Modifier.weight(1f), ligado = id == atual) }
                    repeat(2 - par.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * O toast dos botões de teste: com o "Ring first" ([toca]), avisa os 10 s; desligado, que abre em uns 5 s (o mínimo do AlarmManager), ou só a dica quando falta a localização (aí o teste espera o pedido).
 */
fun avisoDoTeste(toca: Boolean, semLocalizacao: Boolean): String {
    val dica = if (semLocalizacao) "Allow location in the prompt: without it, the walk does not count." else "Lock the screen to see the full effect."
    return if (toca) "Rings in 10 seconds. $dica" else if (semLocalizacao) dica else "Opening in about 5 seconds"
}

/** Lança o alarme de teste (em 10 s, ou em uns 5 s sem o "Ring first") com a corrente de só aquela [Etapa], ou com a do "Test a chain" se ela vem null. */
@Composable
internal fun lancadorDeTeste(): (Etapa?) -> Unit {
    val ctx = LocalContext.current
    var testeAoVoltar by remember { mutableStateOf<(() -> Unit)?>(null) } // o teste que espera o pedido da localização; null: nenhum
    val pedirLocalizacao = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        testeAoVoltar?.invoke()
        testeAoVoltar = null
    }
    return { etapa ->
        // Sem a localização, a caminhada não conta: pede no diálogo agora (sem abrir as Configurações; a tela da caminhada também tem o botão de liberar).
        // Sem o "Ring first" o teste abre em uns 5 s e taparia o pedido, então ele só é agendado quando o pedido volta
        val atividades = (etapa?.let(::listOf) ?: Ajustes.correnteDoTeste.value).map { it.atividade }
        val semLocalizacao = (Atividade.WALK in atividades || Atividade.TALK in atividades) && Poder.LOCALIZACAO.permissaoFaltando(ctx) != null
        val toca = Ajustes.tocarAntes.value
        val agendar = { Agendador.agendarTesteDoDono(ctx, etapa) }
        if (semLocalizacao && !toca) testeAoVoltar = agendar else agendar()
        if (semLocalizacao) pedirLocalizacao.launch(Poder.LOCALIZACAO.pedido)
        Toast.makeText(ctx, avisoDoTeste(toca, semLocalizacao), Toast.LENGTH_LONG).show()
    }
}

/**
 * O Compose apara o respiro da linha de cima e de baixo de cada texto (Trim.Both): o par título 24 + resumo 20 fecharia em 17 dp, não em 22,
 * e o rótulo de um campo ficaria a 22 dp dele, não a 24. Aqui o corpo grande e o médio mantêm a altura de linha inteira.
 */
@Composable
fun TipoSemCorte(conteudo: @Composable () -> Unit) {
    fun TextStyle.semCorte() = copy(lineHeightStyle = LinhaInteira)
    val tipo = MaterialTheme.typography.let { it.copy(bodyLarge = it.bodyLarge.semCorte(), bodyMedium = it.bodyMedium.semCorte()) }
    MaterialTheme(MaterialTheme.colorScheme, MaterialTheme.shapes, tipo, conteudo)
}

/**
 * Um grupo dos ajustes: o [titulo] (20 sp) e as linhas. A primeira linha tem o texto centrado nos 72 dp, então sobe por baixo do título
 * até o texto ficar a 28 dp do centro do título (a maquete): sobe 10 dp se ela tem [duasLinhas] de texto, 20 dp se tem uma.
 */
@Composable
private fun Grupo(titulo: String, duasLinhas: Boolean, recuoFim: Dp = 0.dp, linhas: @Composable () -> Unit) {
    val sobe = if (duasLinhas) 10.dp else 20.dp
    Column(Modifier.ajustar(recuoFim)) {
        Text(titulo, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = Espaco.margem).semantics { heading() })
        Column(Modifier.ajustar(sobe, sobe)) { linhas() }
    }
}

/** Muda em [altura] a que o conteúdo ocupa no layout (negativa alonga), sem cortá-lo, e o sobe em [sobe]. */
private fun Modifier.ajustar(altura: Dp, sobe: Dp = 0.dp) = layout { medido, restricoes ->
    val p = medido.measure(restricoes)
    layout(p.width, p.height - altura.roundToPx()) { p.place(0, -sobe.roundToPx()) }
}

/** Alarga o conteúdo em [lado] de cada lado: o controle reserva meio polegar nas pontas, e assim o trilho vai de 24 a 336 exatos. */
private fun Modifier.alargar(lado: Dp) = layout { medido, restricoes ->
    val extra = lado.roundToPx()
    val p = medido.measure(restricoes.copy(minWidth = restricoes.maxWidth + 2 * extra, maxWidth = restricoes.maxWidth + 2 * extra))
    layout(restricoes.maxWidth, p.height) { p.place(-extra, 0) }
}

@Composable
internal fun Seta() = Icon(painterResource(R.drawable.ic_seta), contentDescription = null, tint = Cores.tinta3)

/** A linha que abre outra tela: [titulo], [resumo] embaixo e a seta. Sem divisor, salvo se não for a última do grupo. */
@Composable
private fun LinhaQueAbre(titulo: String, resumo: String, onClick: () -> Unit, divisor: Boolean = false) {
    Linha(onClick = onClick, divisor = divisor, fim = { Seta() }) {
        Text(titulo, style = MaterialTheme.typography.bodyLarge)
        Text(resumo, style = MaterialTheme.typography.bodyMedium, color = Cores.tinta2)
    }
}

/** A linha do que falta liberar, aqui e na principal (que abre esta tela: [seta]): o [titulo], a palavra "Needed" (destaque) e o [resumo]. */
@Composable
internal fun LinhaDoPoder(titulo: String, resumo: String, divisor: Boolean, seta: Boolean = false, onClick: () -> Unit) {
    Linha(onClick = onClick, divisor = divisor) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, style = tipo(MaterialTheme.typography.bodyLarge), modifier = Modifier.weight(1f).alignByBaseline())
            Text("Needed", style = tipo(MaterialTheme.typography.bodyMedium), fontWeight = FontWeight.Medium, color = Cores.destaque, modifier = Modifier.alignByBaseline())
            if (seta) Seta()
        }
        Text(resumo, style = tipo(MaterialTheme.typography.bodyMedium), color = Cores.tinta2)
    }
}

/**
 * O volume da voz do app (o bom dia, as frases e a IA), de 10% a 100% do volume de alarme, de 5 em 5 ([volumeDaVoz]; de começo,
 * [VOLUME_DA_VOZ]; vale da próxima fala em diante, até no alarme tocando).
 */
@Composable
private fun VolumeDaVoz(volumeDaVoz: Float, onVolumeDaVoz: (Float) -> Unit) {
    var arrastando by remember(volumeDaVoz) { mutableFloatStateOf(volumeDaVoz) }
    LinhaDeVolume("Voice volume", "${porcento(arrastando)}%", divisor = false) {
        Slider(
            value = arrastando,
            onValueChange = { arrastando = it },
            modifier = Modifier.semantics { contentDescription = "Voice volume" },
            onValueChangeFinished = { onVolumeDaVoz(arrastando) },
            valueRange = VOLUME_DA_VOZ_MIN..1f,
            steps = ((1f - VOLUME_DA_VOZ_MIN) / PASSO_DO_VOLUME).roundToInt() - 1,
            thumb = { Polegar() },
            track = { Trilho(it) },
        )
    }
}

/**
 * O volume da música dos despertadores ([VolumeDaSubida]): o começo e o fim da subida, um controle de duas pontas. Vale do próximo
 * alarme em diante; os testes usam sempre o padrão de 10% a 40%.
 */
@Composable
private fun VolumeDaMusica(volume: VolumeDaSubida, onVolume: (VolumeDaSubida) -> Unit) {
    var faixa by remember(volume.volumeInicio, volume.volumeFim) { mutableStateOf(volume.volumeInicio..volume.volumeFim) }
    LinhaDeVolume("Music volume", "${porcento(faixa.start)}% rising to ${porcento(faixa.endInclusive)}%", divisor = true) {
        RangeSlider(
            value = faixa,
            onValueChange = { faixa = it },
            onValueChangeFinished = { onVolume(volume.copy(volumeInicio = passoDoVolume(faixa.start), volumeFim = passoDoVolume(faixa.endInclusive))) },
            valueRange = VOLUME_DA_MUSICA,
            steps = ((VOLUME_DA_MUSICA.endInclusive - VOLUME_DA_MUSICA.start) / PASSO_DO_VOLUME).roundToInt() - 1,
            startThumb = { Polegar() },
            endThumb = { Polegar() },
            track = { Trilho(it) },
        )
    }
}

/**
 * A linha de um volume: o [titulo] e o [valor] na primeira linha e o [controle] embaixo, com o polegar a 48 dp do fim da
 * linha (alvo de toque de 48 dp, que sobe por cima do título).
 */
@Composable
private fun LinhaDeVolume(titulo: String, valor: String, divisor: Boolean, controle: @Composable () -> Unit) {
    Linha(divisor = divisor) {
        Box(Modifier.fillMaxWidth().height(56.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = Espaco.minimo)) {
                Text(titulo, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).alignByBaseline())
                Text(valor, style = MaterialTheme.typography.bodyMedium, color = Cores.tinta2, modifier = Modifier.alignByBaseline())
            }
            Box(Modifier.align(Alignment.BottomCenter).offset(y = Espaco.pequeno).height(48.dp).alargar(10.dp)) { controle() }
        }
    }
}

/** O polegar do controle: círculo de 20 dp em tinta. */
@Composable
private fun Polegar() = Box(Modifier.size(20.dp).background(Cores.tinta, CircleShape))

/** O trilho do controle: 4 dp, tinta até o polegar e linha no resto, sem vão nem marcas dos passos. */
@Composable
private fun Trilho(estado: SliderState) = SliderDefaults.Track(estado, Modifier.height(4.dp), colors = coresDoControle(), thumbTrackGapSize = 0.dp, drawStopIndicator = null, drawTick = { _, _ -> })

@Composable
private fun Trilho(estado: RangeSliderState) = SliderDefaults.Track(estado, Modifier.height(4.dp), colors = coresDoControle(), thumbTrackGapSize = 0.dp, drawStopIndicator = null, drawTick = { _, _ -> })

@Composable
private fun coresDoControle() = SliderDefaults.colors(activeTrackColor = Cores.tinta, inactiveTrackColor = Cores.linha)

/** O volume no passo de 5% mais perto (o controle anda contínuo). */
private fun passoDoVolume(valor: Float): Float = (valor / PASSO_DO_VOLUME).roundToInt() * PASSO_DO_VOLUME
