// Os objetos abertos pro Chiron, só leitura, com a permissão de assinatura AGENDA (README, "Chiron bridge"):
//   content://com.implacavel.alarme.objetos/objetos.json           a lista (Objeto.kt)
//   content://com.implacavel.alarme.objetos/objeto-<id>-<n>.jpg    a foto n do objeto
package com.implacavel.alarme

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** Só estes nomes saem da pasta: nada de caminho vindo de fora. */
internal val NOME_PUBLICO = Regex("objetos\\.json|objeto-[0-9a-f]+-[0-9]+\\.jpg")

class FonteDosObjetos : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val nome = uri.lastPathSegment.orEmpty()
        if (mode != "r" || !NOME_PUBLICO.matches(nome)) throw FileNotFoundException(nome)
        return ParcelFileDescriptor.open(File(context!!.createDeviceProtectedStorageContext().filesDir, nome), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, ordem: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0
}
