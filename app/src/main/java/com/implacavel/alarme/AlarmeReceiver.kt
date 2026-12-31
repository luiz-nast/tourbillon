package com.implacavel.alarme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.util.Log
import java.time.LocalTime
import org.json.JSONObject

/**
 * Recebe os disparos do [Agendador]:
 * - DISPARAR: grava a foto do alarme em andamento, arma a retomada, põe o [AlarmeService] pra tocar e só
 *   então atualiza o alarme salvo;
 * - RETOMAR: se há alarme em andamento (o app morreu no meio dele), põe ele pra tocar de novo.
 */
class AlarmeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            // Sem id, nenhum alarme
            Agendador.ACAO_DISPARAR -> disparar(ctx, intent.getIntExtra(Agendador.EXTRA_ID, Int.MIN_VALUE), intent.getStringExtra(Agendador.EXTRA_ETAPA), intent.getBooleanExtra(Agendador.EXTRA_DIRETO, false))
            Agendador.ACAO_RETOMAR -> {
                val em = Ajustes.emAndamento ?: return // missão já cumprida: retomada velha
                Log.i(TAG, "Retomada: alarme ${em.alarme.id} estava em andamento")
                // Rearma antes de tocar: se o Android recusar o serviço em primeiro plano (a trava de tipo de FGS logo
                // depois do boot), o [AlarmeService.renovar] não chega a rodar e nada mais empurraria a retomada; assim
                // ela volta a cada ~10 s até o serviço firmar ou a missão acabar. emAndamento nulo já corta acima.
                Agendador.agendarRetomada(ctx)
                AlarmeService.tocar(ctx)
            }
        }
    }

    private fun disparar(ctx: Context, id: Int, etapa: String?, direto: Boolean) {
        Log.i(TAG, "Disparo recebido: alarme $id")
        val salvo = if (id == Alarme.ID_TESTE) null else Alarmes.buscar(id)
        val alarme = when {
            id == Alarme.ID_TESTE -> Alarme.teste(
                etapa?.let { listOfNotNull(Etapa.deJson(JSONObject(it))) } ?: Ajustes.correnteDoTeste.value,
                direto,
            )
            salvo != null -> salvo
            id > Alarme.ID_TESTE -> {
                // Excluir cancela o disparo antes: um id que não está na lista é a lista perdida, e engolir seria não acordar
                Log.e(TAG, "Alarme $id disparou mas não está na lista: tocando o de reserva")
                LocalTime.now().let { Alarme.reserva(id, it.hour, it.minute) }
            }
            else -> return
        }
        if (!alarme.ativo) {
            Log.i(TAG, "Disparo ignorado: alarme $id foi desligado depois de agendado")
            return
        }
        // Foto e rede de segurança antes do serviço: se o app cair daqui pra frente, o alarme volta.
        // Se outro alarme já está em andamento, os dois viram um (EmAndamento.juntar).
        // No meio da comemoração de outro alarme o volume está nos 40% dela: o de antes é o guardado
        val volume = Ajustes.volumeParaDevolver ?: ctx.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM)
        val agora = System.currentTimeMillis()
        val musica = Sons.uriDoAlarme(alarme)
        val antes = Ajustes.emAndamento
        val novo = antes?.juntar(alarme, agora, musica, Ajustes.progresso) ?: EmAndamento(alarme, agora, musica, volume, Ajustes.volumeDaMusica.value)
        Ajustes.emAndamento = novo
        // A corrente de outro alarme começa do começo: o progresso gravado era da outra ([juntar] mantém o desde dele)
        if (antes != null && novo.alarme.id != antes.alarme.id) Ajustes.progresso = null
        Agendador.agendarRetomada(ctx)
        AlarmeService.tocar(ctx)
        // Só depois de tocar: uma falha aqui não pode gastar o disparo. De uma vez só se desliga; repetido agenda a próxima vez
        when {
            salvo == null -> Unit // o teste e o de reserva não são salvos
            salvo.dias.isEmpty() -> Alarmes.salvar(salvo.copy(ativo = false))
            else -> Agendador.agendar(ctx, salvo)
        }
    }
}
