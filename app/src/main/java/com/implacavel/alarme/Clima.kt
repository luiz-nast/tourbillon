// A chuva de agora no lugar da pessoa, pra decidir a caminhada: garoa e chuva fraca não mudam nada; chuva que molha
// (moderada ou mais, pancada, tempestade) oferece trocar a caminhada pelo Game ou pela Camera (ele escolhe). A última localização que o celular já conhece (sem ligar
// o GPS) e o tempo atual do Open-Meteo (sem chave). Pro Open-Meteo só vão a latitude e a longitude arredondadas (uns
// 1 km). Sem localização, sem internet ou com erro, não dá pra saber: aí não oferece nada, segue a caminhada.
// Decidir se a chuva molha e ler a resposta são funções puras (testadas em ClimaTest).
package com.implacavel.alarme

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

// Classificação usual por hora (AMS): chuva moderada começa em 2,5 mm/h; o Open-Meteo soma 15 min, então 1/4 disso
private const val CHUVA_QUE_MOLHA_MM = 2.5 / 4

// Códigos WMO do Open-Meteo: chuva moderada e forte (63, 65), congelante forte (67), pancada moderada e violenta (81, 82), tempestade (95, 96, 99)
private val CODIGOS_QUE_MOLHAM = setOf(63, 65, 67, 81, 82, 95, 96, 99)

/** Chuva que molha, por [precipitacaoMm] em 15 min ou pelo [codigo] do tempo (WMO): vale o mais forte dos dois. Sem dado, não. */
fun chuvaQueMolha(precipitacaoMm: Double?, codigo: Int?): Boolean =
    (precipitacaoMm != null && precipitacaoMm >= CHUVA_QUE_MOLHA_MM) || (codigo != null && codigo in CODIGOS_QUE_MOLHAM)

/** Chuva que molha na resposta do Open-Meteo (`current.precipitation` + `current.weather_code`). Resposta quebrada ou sem os dois: lança JSONException. */
fun chuvaNoOpenMeteo(json: String): Boolean {
    val agora = JSONObject(json).getJSONObject("current")
    val mm = (agora.opt("precipitation") as? Number)?.toDouble()
    val codigo = (agora.opt("weather_code") as? Number)?.toInt()
    if (mm == null && codigo == null) throw JSONException("sem precipitação nem código do tempo")
    return chuvaQueMolha(mm, codigo)
}

/** O pedido do tempo de agora no Open-Meteo, com o lugar arredondado em 2 casas (uns 1 km), sempre com ponto decimal. */
fun enderecoDoClima(latitude: Double, longitude: Double): String =
    "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=precipitation,weather_code".format(Locale.US, latitude, longitude)

object Clima {
    private val handler = Handler(Looper.getMainLooper())
    private var pedidos = 0 // muda a cada [cancelar]: resposta de uma busca velha não chega

    /** Se a chuva de agora molha no último lugar conhecido, entregue na thread principal ([aoSaber]) em geral em até uns 10 s; null se não deu pra saber. */
    fun chuva(ctx: Context, aoSaber: (molha: Boolean?) -> Unit) {
        val numero = pedidos
        val app = ctx.applicationContext
        thread(isDaemon = true, name = "clima") {
            // Um erro solto aqui derrubaria o app, e o alarme junto
            val molha = runCatching {
                val lugar = ultimoLugar(app)
                if (lugar == null) Log.i(TAG, "Clima: sem localização conhecida, não dá pra saber a chuva")
                lugar?.let { baixarTexto(enderecoDoClima(it.latitude, it.longitude)) }?.let(::chuvaNoOpenMeteo)
            }.onFailure { Log.w(TAG, "Clima: não deu pra saber a chuva", it) }.getOrNull()
            Log.i(TAG, "Clima: chuva que molha=$molha")
            handler.post { if (numero == pedidos) aoSaber(molha) }
        }
    }

    /** A busca em curso não entrega mais nada. */
    fun cancelar() {
        pedidos++
    }

    /**
     * A localização mais nova que o celular já tem (do "fused", da rede ou do GPS), sem ligar nada. Pode ser
     * antiga: pra chuva, basta a cidade. Null sem permissão ou sem nenhuma.
     */
    @SuppressLint("MissingPermission") // sem ela (ou sem a fonte), o pedido lança e vale null
    private fun ultimoLugar(ctx: Context): Location? {
        val gps = ctx.getSystemService(LocationManager::class.java) ?: return null
        return listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .mapNotNull { runCatching { gps.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }
    }
}
