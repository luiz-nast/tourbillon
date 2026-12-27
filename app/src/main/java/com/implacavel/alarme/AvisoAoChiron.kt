package com.implacavel.alarme

import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Conta ao Chiron o próximo despertador e a missão viva, pra ele pôr tudo na agenda do relógio (plano B
 * se o celular desligar). Sem o Chiron instalado, não acontece nada.
 */
object AvisoAoChiron {
    const val PACOTE = "io.github.luiz_nast.chiron.routine"
    const val ACAO = "$PACOTE.DESPERTADOR"
    const val MISSAO = "tourbillon-missao"

    /** A missão conta como viva por este tempo depois de cada aviso: se o celular sumir, o relógio toca. */
    const val VIVA_MS = 5 * 60_000L
    const val INTERVALO_MS = 30_000L
    const val NUNCA = -INTERVALO_MS

    /** Último aviso, em SystemClock.elapsedRealtime: o acerto da hora não o mexe. [NUNCA] e não 0, que logo depois de ligar é agora há pouco. */
    @Volatile var ultimo = NUNCA

    fun deveAvisar(agora: Long, ultimo: Long) = agora - ultimo >= INTERVALO_MS

    fun despertador(ctx: Context, id: Int, hora: Long, nome: String) = enviar(ctx, "tourbillon-$id", hora, nome)

    /** [desde]: quando a missão começou; [fora]: a etapa é na rua, e ficar sem sinal ali não quer dizer nada. */
    fun missaoViva(ctx: Context, agora: Long, desde: Long, fora: Boolean) {
        val ligadoHa = SystemClock.elapsedRealtime()
        if (!deveAvisar(ligadoHa, ultimo)) return
        ultimo = ligadoHa
        enviar(ctx, MISSAO, agora + VIVA_MS, "") { putExtra("desde", desde).putExtra("fora", fora) }
    }

    /** [feita] só com a corrente cumprida: o Bolide, no notebook, cobra todo outro fim. */
    fun missaoAcabou(ctx: Context, feita: Boolean) {
        ultimo = NUNCA
        enviar(ctx, MISSAO, 0, "") { putExtra("feita", feita) }
    }

    private fun enviar(ctx: Context, id: String, hora: Long, nome: String, extras: Intent.() -> Unit = {}) {
        runCatching { ctx.sendBroadcast(Intent(ACAO).setPackage(PACOTE).putExtra("id", id).putExtra("hora", hora).putExtra("nome", nome).apply(extras)) }
    }
}
