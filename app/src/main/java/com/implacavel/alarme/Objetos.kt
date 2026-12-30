// Os objetos ensinados, neste app: objetos.json e os recortes de cada foto, no armazenamento que abre antes do
// desbloqueio. O alarme só lê esta cópia; a do Chiron entra por [puxar], ao abrir a lista (README, "Chiron bridge").
package com.implacavel.alarme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileNotFoundException

object Objetos {
    private var pasta: File? = null
    private val _todos = MutableStateFlow<List<Objeto>>(emptyList())

    /** Todos, com as lápides. */
    val todos: StateFlow<List<Objeto>> = _todos.asStateFlow()

    private val arquivo get() = AtomicFile(File(pasta, "objetos.json"))

    @Synchronized
    fun carregar(ctx: Context) {
        if (pasta != null) return
        pasta = ctx.createDeviceProtectedStorageContext().filesDir
        // arquivo estragado: a etapa Object vira frases, o alarme nunca fica preso
        _todos.value = runCatching { objetosDeJson(String(arquivo.readFully())) }
            .onFailure { if (arquivo.baseFile.exists()) Log.w(TAG, "objetos.json ilegível", it) }.getOrDefault(emptyList())
    }

    /** O objeto [id], se existe, não foi apagado e tem foto. */
    fun achar(id: String): Objeto? = _todos.value.firstOrNull { it.id == id && !it.apagado && it.fotos.isNotEmpty() }

    private fun recorte(id: String, n: Int) = File(pasta, "objeto-$id-$n.jpg")

    /** A foto [n] do objeto [id] (a 0 é a miniatura). */
    fun foto(id: String, n: Int = 0): Bitmap? = BitmapFactory.decodeFile(recorte(id, n).path)

    /** Grava o objeto; [fotos] não nulas trocam as de antes. */
    @Synchronized
    fun guardar(o: Objeto, fotos: List<Bitmap>? = null) {
        if (fotos != null) {
            apagarFotos(o.id)
            fotos.forEachIndexed { n, f -> recorte(o.id, n).outputStream().use { Bitmap.createScaledBitmap(f, LADO_DA_REDE, LADO_DA_REDE, true).compress(Bitmap.CompressFormat.JPEG, 90, it) /* a miniatura */ } }
        }
        gravar(_todos.value.filter { it.id != o.id } + o)
    }

    /** Depois do prazo do "Undo": a lápide fica só com o nome. */
    @Synchronized
    fun esvaziar(id: String) {
        apagarFotos(id)
        gravar(_todos.value.map { if (it.id == id && it.apagado) it.copy(fotos = emptyList()) else it })
    }

    /** Junta o que mudou no Chiron. Sem ele (ou sem a permissão), nada muda. Lê de outro app: fora da thread da tela. */
    fun puxar(ctx: Context) {
        fun ler(nome: String) = ctx.contentResolver.openInputStream(Uri.parse("content://${AvisoAoChiron.PACOTE}.objetos/$nome"))!!.use { it.readBytes() }
        runCatching {
            novidades(_todos.value, objetosDeJson(String(ler("objetos.json")))).forEach { o ->
                // as fotos (quantas houver) todas lidas antes de tocar na cópia daqui
                val fotos = mutableListOf<ByteArray>()
                if (!o.apagado) try {
                    while (true) fotos += ler("objeto-${o.id}-${fotos.size}.jpg")
                } catch (_: FileNotFoundException) {
                }
                synchronized(this) {
                    apagarFotos(o.id)
                    fotos.forEachIndexed { n, bytes -> recorte(o.id, n).writeBytes(bytes) }
                    gravar(_todos.value.filter { it.id != o.id } + o)
                }
            }
        }.onFailure { Log.i(TAG, "Objetos do Chiron: $it") }
    }

    private fun apagarFotos(id: String) {
        pasta?.listFiles { f -> f.name.startsWith("objeto-$id-") }?.forEach { it.delete() }
    }

    private fun gravar(lista: List<Objeto>) {
        val saida = arquivo.startWrite()
        saida.write(objetosParaJson(lista).toByteArray())
        arquivo.finishWrite(saida)
        _todos.value = lista
    }
}
