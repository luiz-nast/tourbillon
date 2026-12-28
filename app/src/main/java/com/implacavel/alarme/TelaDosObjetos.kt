// Os objetos da etapa Photo, abertos pela corrente: a lista (escolher), a edição de cada um e o ensino. Os mesmos do
// Chiron (Objetos.puxar).
package com.implacavel.alarme

import android.Manifest
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_NOME_DO_OBJETO = 40

/** A lista: tocar num objeto o [onEscolher]; a seta edita; "New object" ensina e já escolhe. */
@Composable
fun TelaDosObjetos(escolhido: String?, onEscolher: (String) -> Unit, onVoltar: () -> Unit) = ComLinhaInteira {
    val ctx = LocalContext.current
    val escopo = rememberCoroutineScope()
    val todos by Objetos.todos.collectAsStateWithLifecycle()
    val vivos = todos.filter { !it.apagado && it.fotos.isNotEmpty() }
    var editando by remember { mutableStateOf<String?>(null) }
    var ensinando by remember { mutableStateOf(false) }
    var apagado by remember { mutableStateOf<Objeto?>(null) }
    val pendente by rememberUpdatedState(apagado)
    val avisos = remember { SnackbarHostState() }
    val rolagem = rememberScrollState()
    // Com um alarme tocando não: trocar as fotos pelo Chiron seria a saída fácil
    LaunchedEffect(Unit) { if (AlarmeService.tocando.value == null) withContext(Dispatchers.IO) { Objetos.puxar(ctx) } }
    DisposableEffect(Unit) { onDispose { pendente?.let { Objetos.esvaziar(it.id) } } } // saiu antes dos 5 s: vale já

    fun apagar(o: Objeto) {
        Objetos.guardar(o.copy(apagado = true, mudadoEm = System.currentTimeMillis()))
        apagado = o
        editando = null
        escopo.launch {
            avisos.currentSnackbarData?.dismiss() // o 2º aviso não espera a vez do 1º
            val resposta = withTimeoutOrNull(5_000) { avisos.showSnackbar("Deleted.", "Undo", duration = SnackbarDuration.Indefinite) }
            // mudadoEm novo: o Chiron pode já ter puxado a lápide
            if (resposta == SnackbarResult.ActionPerformed) Objetos.guardar(o.copy(mudadoEm = System.currentTimeMillis())) else Objetos.esvaziar(o.id)
            if (apagado?.id == o.id) apagado = null
        }
    }

    if (ensinando) {
        TelaDeEnsino("New object", "", { ensinando = false }) { nome, fotos, ensinadas ->
            val id = UUID.randomUUID().toString().replace("-", "")
            Objetos.guardar(Objeto(id, nome, System.currentTimeMillis(), fotos = ensinadas), fotos)
            onEscolher(id)
        }
        return@ComLinhaInteira
    }
    Objetos.achar(editando.orEmpty())?.let { o ->
        TelaDoObjeto(o, ::apagar) { editando = null }
        return@ComLinhaInteira
    }

    BackHandler(onBack = onVoltar)
    Column(Modifier.fillMaxSize()) {
        BarraDoApp("Your objects", rolavel = rolagem, onVoltar = onVoltar)
        Column(Modifier.weight(1f).verticalScroll(rolagem)) {
            if (vivos.isEmpty()) {
                Nota("No objects yet.", Espaco.bloco, MaterialTheme.typography.bodyLarge, Cores.tinta)
                Nota("Add one below.", 0.dp, MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(Espaco.bloco))
            }
            vivos.forEach { o ->
                Linha(
                    Modifier.semantics { selected = o.id == escolhido },
                    onClick = { onEscolher(o.id) },
                    fim = {
                        IconButton({ editando = o.id }, Modifier.offset(x = Espaco.conteudo).semantics { contentDescription = "Edit ${o.nome}" }) { Seta() }
                    },
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Espaco.medio), verticalAlignment = Alignment.CenterVertically) {
                        Miniatura(remember(o.id, o.mudadoEm) { Objetos.foto(o.id) }, 48.dp)
                        Column {
                            Text(o.nome, style = tipo(MaterialTheme.typography.bodyLarge))
                            if (o.id == escolhido) Text("Selected", style = tipo(MaterialTheme.typography.labelMedium))
                        }
                    }
                }
            }
            Linha(onClick = { ensinando = true }, divisor = false, fim = { Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = Cores.tinta) }) {
                Text("New object", style = tipo(MaterialTheme.typography.bodyLarge))
            }
        }
        FaixaDeAviso(avisos, Modifier.navigationBarsPadding().padding(end = Espaco.margem, bottom = Espaco.conteudo))
    }
}

/** Renomear (voltar também salva), refazer as fotos e apagar. */
@Composable
private fun TelaDoObjeto(o: Objeto, onApagar: (Objeto) -> Unit, onVoltar: () -> Unit) {
    var nome by remember { mutableStateOf(o.nome) }
    var refazendo by remember { mutableStateOf(false) }
    var confirmando by remember { mutableStateOf(false) }
    val alarmes by Alarmes.lista.collectAsStateWithLifecycle()
    val usam = alarmes.filter { a -> a.corrente.any { it.objeto == o.id } }
    // Com um alarme tocando, fotos novas do mesmo objeto seriam a saída fácil
    val tocando by AlarmeService.tocando.collectAsStateWithLifecycle()
    val rolagem = rememberScrollState()
    fun salvar() {
        if (nome.isNotBlank() && nome.trim() != o.nome) Objetos.guardar(o.copy(nome = nome.trim(), mudadoEm = System.currentTimeMillis()))
        onVoltar()
    }

    if (refazendo) return TelaDeEnsino("Edit object", nome, { refazendo = false }) { novo, fotos, ensinadas ->
        Objetos.guardar(o.copy(nome = novo, mudadoEm = System.currentTimeMillis(), fotos = ensinadas), fotos)
        onVoltar()
    }
    BackHandler(onBack = ::salvar)
    Column(Modifier.fillMaxSize().imePadding()) {
        BarraDoApp("Edit object", rolavel = rolagem, onVoltar = ::salvar)
        Column(Modifier.weight(1f).verticalScroll(rolagem).padding(bottom = Espaco.bloco)) {
            Linha {
                Text("Name", style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
                CampoDoNome(nome) { nome = it }
            }
            Linha(onClick = { refazendo = true }.takeIf { tocando == null }, divisor = false, fim = { Seta() }) {
                Text("Retake photos", style = tipo(MaterialTheme.typography.bodyLarge))
                Text("${o.fotos.size} photos", style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
            }
            Fitas(remember(o.id, o.mudadoEm) { List(o.fotos.size) { Objetos.foto(o.id, it) } }, o.fotos.size, Modifier.padding(horizontal = Espaco.margem))
            TextButton(
                { confirmando = true },
                Modifier.padding(start = Espaco.margem, top = Espaco.bloco).heightIn(min = 48.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = Cores.tinta2),
            ) {
                Icon(painterResource(R.drawable.ic_lixeira), contentDescription = null, Modifier.size(24.dp))
                Spacer(Modifier.width(Espaco.pequeno))
                Text("Delete object")
            }
        }
        RodapeFixo("Save", ::salvar)
    }
    if (confirmando) {
        Dialogo(
            if (usam.isEmpty()) "Delete this object?" else "Delete ${o.nome}?",
            onFechar = { confirmando = false },
            confirmar = { BotaoDeTexto("Delete", { onApagar(o) }, cor = Cores.destaque) },
            cancelar = { BotaoDeTexto("Cancel", { confirmando = false }) },
        ) {
            Text(
                when (usam.size) {
                    0 -> "${o.nome} will be removed."
                    1 -> "The ${usam[0].horario} alarm will ask for 30 phrases instead of this photo."
                    else -> "${usam.size} alarms will ask for 30 phrases instead of this photo."
                },
            )
        }
    }
}

/**
 * O ensino, igual ao do Chiron: [FOTOS_POR_LUGAR] fotos em cada um de [LUGARES] lugares, a validação
 * ([naoReconhecidas]) e o nome. Reprovou: mais um lugar, até [MAXIMO_DE_LUGARES]; depois, refazer as que falharam. Os
 * vetores saem na hora; nada é gravado antes do Save.
 */
@Composable
private fun TelaDeEnsino(titulo: String, nomeDeAntes: String, onSair: () -> Unit, onSalvar: (String, List<Bitmap>, List<Foto>) -> Unit) {
    val ctx = LocalContext.current
    val escopo = rememberCoroutineScope()
    var fotos by remember { mutableStateOf(listOf<Pair<Bitmap, Foto>>()) }
    var lugarSo by remember { mutableStateOf(false) }
    var lugares by remember { mutableIntStateOf(LUGARES) }
    var ruins by remember { mutableStateOf(listOf<Int>()) }
    var nome by remember { mutableStateOf(nomeDeAntes) }
    var aviso by remember { mutableStateOf<String?>(null) }
    var ocupado by remember { mutableStateOf(false) }
    val porLugar = if (lugarSo) FOTOS_NUM_LUGAR_SO else FOTOS_POR_LUGAR
    val vagas = if (lugarSo) porLugar else lugares * porLugar
    // o primeiro lugar que ainda não tem as fotos dele (refazer devolve a vaga ao lugar certo)
    val lugar = (1..if (lugarSo) 1 else lugares).firstOrNull { l -> fotos.count { it.second.lugar == l } < porLugar }
    val nomeando = lugar == null && ruins.isEmpty()
    var liberada by remember { mutableStateOf(Poder.CAMERA.liberado(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { liberada = Poder.CAMERA.liberado(ctx) }
    // Negada de vez, o Android não mostra o diálogo: o botão abre as Configurações
    var negada by remember { mutableStateOf(false) }
    val pedido = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { liberada = it; negada = !it }
    fun liberar() = if (negada) Poder.CAMERA.abrirConfiguracao(ctx) else pedido.launch(Manifest.permission.CAMERA)
    LaunchedEffect(Unit) { if (!liberada) liberar() }
    var tentativa by remember { mutableIntStateOf(0) }
    val camera = if (liberada && !nomeando) cameraLigada(tentativa) else null
    RedeAberta()

    fun validar() {
        val falhas = naoReconhecidas(fotos.map { it.second })
        Log.i(TAG, "ensino: ${fotos.size} fotos, não reconhecidas $falhas")
        if (falhas.isNotEmpty() && !lugarSo && lugares < MAXIMO_DE_LUGARES) { lugares++; aviso = "One more place. Take it there." } else ruins = falhas
    }

    fun tirar() {
        val l = lugar ?: return
        val foto = recorte(camera?.visor?.bitmap ?: return)
        if (escuro(Rede.pixels(foto))) { aviso = "Too dark. Turn on the flashlight."; return }
        ocupado = true
        aviso = null
        escopo.launch {
            val vetores = withContext(Dispatchers.Default) { runCatching { Rede.vetores(ctx, foto) }.onFailure { Log.w(TAG, "foto", it) }.getOrNull() }
            ocupado = false
            if (vetores == null) { camera.defeito = true; return@launch }
            fotos = fotos + (foto to Foto(l, vetores))
            if (fotos.size == vagas) validar() else if (!lugarSo && fotos.count { it.second.lugar == l } == porLugar) aviso = "Now take it somewhere else."
        }
    }

    BackHandler(onBack = onSair)
    Column(Modifier.fillMaxSize().imePadding()) {
        BarraDoApp(titulo, onVoltar = onSair)
        Column(Modifier.weight(1f).navigationBarsPadding().padding(horizontal = Espaco.margem)) {
            if (nomeando) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Fitas(fotos.map { it.first }, fotos.size)
                    Text("Object name", Modifier.padding(top = Espaco.bloco, bottom = Espaco.pequeno), style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
                    val forma = MaterialTheme.shapes.small
                    CampoDoNome(nome, Modifier.clip(forma).background(Cores.superficie).border(1.dp, Cores.contorno, forma).padding(Espaco.medio)) { nome = it }
                }
                BotaoCheio("Save", { onSalvar(nome.trim(), fotos.map { it.first }, fotos.map { it.second }) }, habilitado = nome.isNotBlank())
                BotaoDeTexto("Retake photos", { fotos = emptyList(); lugares = LUGARES }, Modifier.fillMaxWidth().padding(vertical = Espaco.minimo))
                return@Column
            }
            Text("Fill the frame with the object.", Modifier.padding(bottom = Espaco.conteudo), style = tipo(MaterialTheme.typography.bodyMedium), color = Cores.tinta2)
            if (fotos.isEmpty()) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(lugarSo, role = Role.Switch) { lugarSo = it }.padding(bottom = Espaco.conteudo),
                horizontalArrangement = Arrangement.spacedBy(Espaco.conteudo), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("It always stays in the same place", Modifier.weight(1f), style = tipo(MaterialTheme.typography.bodyMedium), color = Cores.tinta)
                Interruptor(lugarSo, null)
            }
            val sobra = Modifier.weight(1f)
            when {
                camera == null -> Text("The camera has no permission.", sobra, style = tipo(MaterialTheme.typography.titleLarge))
                camera.defeito -> Text("The camera is not working.", sobra, style = tipo(MaterialTheme.typography.titleLarge))
                else -> Visor(camera, sobra)
            }
            val quantas = fotos.count { it.second.lugar == lugar }
            val passo = if (lugarSo) "Photo ${quantas + 1} of $porLugar" else "Place $lugar of $lugares, photo ${quantas + 1} of $porLugar"
            val estado = when {
                ocupado -> "Checking…"
                ruins.isNotEmpty() -> "These photos did not match."
                else -> listOfNotNull(aviso, passo.takeIf { lugar != null }).joinToString("\n")
            }
            Text(
                estado,
                Modifier.fillMaxWidth().padding(vertical = Espaco.conteudo).semantics { liveRegion = LiveRegionMode.Polite },
                style = tipo(MaterialTheme.typography.bodyMedium), color = if (aviso != null || ruins.isNotEmpty()) Cores.tinta else Cores.tinta2, textAlign = TextAlign.Center,
            )
            if (ruins.isEmpty()) Fitas(fotos.map { it.first }, vagas) else Fitas(ruins.map { fotos[it].first }, maxOf(ruins.size, LUGARES), numeradas = false)
            Spacer(Modifier.height(Espaco.conteudo))
            Box(Modifier.padding(bottom = Espaco.conteudo)) {
                when {
                    ruins.isNotEmpty() -> BotaoCheio("Retake these photos", { fotos = fotos.filterIndexed { i, _ -> i !in ruins }; ruins = emptyList() })
                    camera == null -> BotaoCheio("Allow camera", ::liberar)
                    camera.defeito -> BotaoCheio("Try again", { tentativa++ })
                    else -> BotaoCheio("Take photo", ::tirar, habilitado = !ocupado && lugar != null)
                }
            }
        }
    }
}

/** As [fotos] numa fileira de [vagas] quadrados (as vazias, [numeradas] ou em branco); não são tocáveis. */
@Composable
private fun Fitas(fotos: List<Bitmap?>, vagas: Int, modifier: Modifier = Modifier, numeradas: Boolean = true) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Espaco.pequeno)) {
        val forma = MaterialTheme.shapes.small
        repeat(vagas) { n ->
            val quadro = Modifier.weight(1f).aspectRatio(1f).clip(forma)
            val foto = fotos.getOrNull(n)
            if (foto != null) Image(foto.asImageBitmap(), "Photo ${n + 1}", quadro, contentScale = ContentScale.Crop)
            else if (!numeradas) Spacer(quadro)
            else Box(quadro.border(if (n == fotos.size) 2.dp else 1.dp, if (n == fotos.size) Cores.tinta else Cores.contorno, forma), contentAlignment = Alignment.Center) {
                Text("${n + 1}", style = tipo(MaterialTheme.typography.bodySmall), color = Cores.tinta2)
            }
        }
    }
}

@Composable
private fun CampoDoNome(nome: String, modifier: Modifier = Modifier, onMudar: (String) -> Unit) {
    BasicTextField(
        value = nome,
        onValueChange = { onMudar(it.take(MAX_NOME_DO_OBJETO)) },
        modifier = modifier.fillMaxWidth().semantics { contentDescription = "Object name" },
        textStyle = tipo(MaterialTheme.typography.bodyLarge).copy(color = Cores.tinta),
        cursorBrush = SolidColor(Cores.tinta),
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
}
