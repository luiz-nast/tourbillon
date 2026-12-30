// A câmera traseira da foto (na etapa Object e no ensino): o visor com a moldura (o recorte que a rede vê) e a
// lanterna. Solta ao sair.
package com.implacavel.alarme

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.camera.core.CameraSelector
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A fração do menor lado do visor que a moldura (e a rede) pega. */
private const val MOLDURA = 0.75f

/** Sem imagem por tanto tempo com a tela à frente: a câmera está com defeito. */
private const val ESPERA_DA_CAMERA_MS = 12_000L // a primeira abertura, a frio, já passou de 6 s no emulador

/** O quadrado do meio de [foto]: só o que está na moldura. */
fun recorte(foto: Bitmap): Bitmap {
    val lado = (minOf(foto.width, foto.height) * MOLDURA).toInt()
    return Bitmap.createBitmap(foto, (foto.width - lado) / 2, (foto.height - lado) / 2, lado, lado)
}

class Camera(ctx: Context) {
    /** Null se a biblioteca da câmera nem abriu: é defeito, e o alarme segue. */
    val controle = runCatching { LifecycleCameraController(ctx).apply { cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA } }
        .onFailure { Log.w(TAG, "câmera", it) }.getOrNull()
    val visor = PreviewView(ctx).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE // TextureView: aceita o recorte arredondado e dá o bitmap
        controller = controle
    }

    /** Não abriu, não deu imagem ou a rede não rodou. */
    var defeito by mutableStateOf(controle == null)
    var temLanterna by mutableStateOf(false)
    var lanterna by mutableStateOf(false)
}

/** A câmera ligada enquanto quem chama está na tela. */
@Composable
internal fun cameraLigada(tentativa: Int = 0): Camera {
    val ctx = LocalContext.current
    val dono = LocalLifecycleOwner.current
    val camera = remember(tentativa) { Camera(ctx) }
    val tela = LocalActivity.current
    DisposableEffect(tela) { // em pé: deitado, o visor vira uma tira
        tela?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { if (tela?.isChangingConfigurations == false) tela.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    DisposableEffect(camera) {
        runCatching { camera.controle?.bindToLifecycle(dono) }.onFailure { Log.w(TAG, "câmera", it); camera.defeito = true }
        onDispose { camera.controle?.unbind() } // apaga a lanterna junto
    }
    LaunchedEffect(camera) {
        dono.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val veio = withTimeoutOrNull(ESPERA_DA_CAMERA_MS) {
                while (camera.visor.previewStreamState.value != PreviewView.StreamState.STREAMING) delay(100)
            }
            if (veio == null) camera.defeito = true else camera.temLanterna = camera.controle?.cameraInfo?.hasFlashUnit() == true
        }
    }
    return camera
}

/** Carrega a rede ao abrir a tela da foto (fora da thread dela) e devolve a memória ao sair. */
@Composable
internal fun RedeAberta() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { runCatching { Rede.abrir(ctx) }.onFailure { Log.w(TAG, "rede", it) } } }
    DisposableEffect(Unit) { onDispose { Rede.soltar() } }
}

/** A foto pequena de um objeto, ou o quadro vazio. */
@Composable
internal fun Miniatura(foto: Bitmap?, lado: Dp, modifier: Modifier = Modifier) {
    val forma = modifier.size(lado).clip(MaterialTheme.shapes.small).background(Cores.superficie)
    if (foto != null) Image(foto.asImageBitmap(), null, forma, contentScale = ContentScale.Crop) else Box(forma)
}

/** O visor: a imagem (ou o quadro [congelado], conferindo), a moldura, a [miniatura] do objeto e a lanterna. */
@Composable
internal fun Visor(camera: Camera, modifier: Modifier, congelado: Bitmap? = null, miniatura: Bitmap? = null) {
    Box(modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(Cores.superficie)) {
        AndroidView({ camera.visor }, Modifier.fillMaxSize().semantics { contentDescription = "Camera" })
        congelado?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val lado = size.minDimension * MOLDURA
            drawRoundRect(Cores.fundo, Offset((size.width - lado) / 2, (size.height - lado) / 2), Size(lado, lado), CornerRadius(8.dp.toPx()), Stroke(2.dp.toPx()))
        }
        miniatura?.let { Miniatura(it, 64.dp, Modifier.align(Alignment.TopStart).padding(Espaco.conteudo).border(1.dp, Cores.fundo, MaterialTheme.shapes.small)) }
        if (camera.temLanterna) Chip(
            "Flashlight",
            { camera.lanterna = !camera.lanterna; camera.controle?.enableTorch(camera.lanterna) },
            Modifier.align(Alignment.BottomEnd).padding(Espaco.conteudo).semantics { stateDescription = if (camera.lanterna) "On" else "Off" },
            ligado = camera.lanterna,
        )
        if (congelado != null) LinearProgressIndicator(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = Cores.tinta, trackColor = Cores.linha)
    }
}
