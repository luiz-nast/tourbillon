// A etapa Photo no alarme, só a tela: a câmera traseira, o botão da foto e o "Got it". Quem conta as recusas e o
// tempo, e troca a etapa por frases, é o AlarmeService.
package com.implacavel.alarme

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** O herói da casca (até o pé): a linha do que fazer, o visor, o pop-up do degrau e o botão. */
@Composable
fun ColumnScope.EtapaFoto(etapa: EtapaAtual, aviso: AvisoDaEscada?) {
    val ctx = LocalContext.current
    val escopo = rememberCoroutineScope()
    val vibra = LocalHapticFeedback.current
    val camera = cameraLigada()
    val objeto = remember(etapa) { Objetos.achar(etapa.etapa.objeto) }
    val miniatura = remember(etapa) { Objetos.foto(etapa.etapa.objeto) }
    var congelado by remember { mutableStateOf<Bitmap?>(null) }
    var falha by remember { mutableStateOf<String?>(null) }
    RedeAberta()
    fun avisar(resultado: ResultadoDaFoto) = AlarmeService.foto(ctx, etapa.indice, resultado)

    // Câmera com defeito, ou o objeto sumiu: o serviço troca a etapa por frases
    LaunchedEffect(camera.defeito, objeto) { if (camera.defeito || objeto == null) avisar(ResultadoDaFoto.DEFEITO) }

    fun tirar() {
        val quadro = camera.visor.bitmap ?: return
        val objeto = objeto ?: return
        congelado = quadro
        falha = null
        escopo.launch {
            val conferida = withContext(Dispatchers.Default) {
                // A rede é nativa: se o processo morrer aqui, a marca fica e o alarme volta nas frases (AlarmeService.comecarFoto)
                Ajustes.conferindoFoto = Ajustes.emAndamento?.desde
                runCatching { recorte(quadro).let { parecido(objeto.fotos, Rede.vetores(ctx, it)) to escuro(Rede.pixels(it)) } }
                    .onFailure { Log.w(TAG, "foto", it) }.also { Ajustes.conferindoFoto = null }.getOrNull()
            }
            if (conferida == null) { camera.defeito = true; return@launch }
            val (nota, noEscuro) = conferida
            Log.i(TAG, "foto: $nota")
            if (nota >= LIMIAR) {
                vibra.performHapticFeedback(HapticFeedbackType.Confirm)
                avisar(ResultadoDaFoto.RECONHECEU)
            } else {
                vibra.performHapticFeedback(HapticFeedbackType.Reject)
                falha = if (noEscuro) "Too dark. Turn on the flashlight." else "No match. Fill the frame with it."
                avisar(ResultadoDaFoto.RECUSOU)
            }
            congelado = null
        }
    }

    Row(
        Modifier.padding(top = Espaco.pequeno, bottom = Espaco.bloco).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Espaco.pequeno),
    ) {
        Icon(painterResource(R.drawable.ic_camera), contentDescription = null, modifier = Modifier.alignBy { it.measuredHeight * 4 / 5 }.size(20.dp), tint = Cores.tinta)
        Text(
            if (congelado != null) "Checking…" else falha ?: "Take a photo: ${objeto?.nome.orEmpty()}",
            Modifier.alignByBaseline(),
            style = MaterialTheme.typography.bodyLarge.let { if (falha == null) it else it.copy(fontWeight = FontWeight.Medium) },
            color = Cores.tinta,
        )
    }
    Visor(camera, Modifier.weight(1f), congelado, miniatura)
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = Espaco.pequeno), contentAlignment = Alignment.Center) { aviso?.let { PopupDoDegrau(it) } }
    BotaoCheio("Take photo", ::tirar, altura = 56.dp, habilitado = congelado == null)
    Spacer(Modifier.height(Espaco.conteudo))
}

/** A foto foi reconhecida: o visto, o que vem depois e o objeto, até o serviço passar à próxima etapa. */
@Composable
fun TelaDoReconhecido(objeto: String, proxima: Atividade?) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(Espaco.margem).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Espaco.conteudo, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).border(2.dp, Cores.tinta, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_visto), contentDescription = null, modifier = Modifier.size(32.dp), tint = Cores.tinta)
        }
        Text("Got it", style = MaterialTheme.typography.headlineLarge, color = Cores.tinta)
        proxima?.let { Text("Next: ${it.rotulo}", style = MaterialTheme.typography.bodyLarge, color = Cores.tinta2) }
        remember(objeto) { Objetos.foto(objeto) }?.let { Miniatura(it, 96.dp) }
    }
}
