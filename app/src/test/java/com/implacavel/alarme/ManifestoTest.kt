package com.implacavel.alarme

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** O que o manifesto não pode perder: a permissão dos exportados, o alarme antes do primeiro desbloqueio e as ações do boot. */
class ManifestoTest {
    private val manifesto = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml")).documentElement
    private val componentes = listOf("activity", "service", "receiver", "provider").flatMap { manifesto.todos(it) }

    private fun Element.todos(tag: String) = getElementsByTagName(tag).let { n -> List(n.length) { n.item(it) as Element } }
    private fun Element.android(atributo: String) = getAttributeNS("http://schemas.android.com/apk/res/android", atributo)
    private fun componente(nome: String) = componentes.single { it.android("name") == nome }

    @Test fun todoExportadoPedePermissao() {
        val abertos = componentes.filter { it.android("exported") == "true" }.filterNot { c ->
            c.android("permission").isNotEmpty() || listOf("readPermission", "writePermission").all { c.android(it).isNotEmpty() }
        }
        assertEquals(listOf(".MainActivity"), abertos.map { it.android("name") })
    }

    @Test fun oCaminhoDoAlarmeFuncionaAntesDoDesbloqueio() {
        val internos = listOf(".AlarmeService", ".AlarmeReceiver", ".AlarmeActivity", ".BootReceiver")
        internos.forEach { assertEquals(it, "false", componente(it).android("exported")) }
        (internos + ".PararPeloCabo").forEach { assertEquals(it, "true", componente(it).android("directBootAware")) }
    }

    @Test fun oBootReceiverOuveAsSeisOcasioes() = assertEquals(
        setOf(
            "android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.BOOT_COMPLETED",
            "android.intent.action.MY_PACKAGE_REPLACED",
            "android.intent.action.TIME_SET",
            "android.intent.action.TIMEZONE_CHANGED",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        ),
        componente(".BootReceiver").todos("action").map { it.android("name") }.toSet(),
    )
}
