package br.com.meucheckin.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import br.com.meucheckin.automation.GeofenceManager
import br.com.meucheckin.data.local.LocationCheckinStore
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent

/**
 * Recebe eventos de geofence, abertura/fechamento de janelas de treino
 * e disparo do check-in humanizado no horário sorteado.
 */
class GeofenceBroadcastReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "GeofenceReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            GeofenceManager.ACTION_WINDOW_START -> {
                Log.i(TAG, "Início da janela de validação de treino (-15 min). Ativando monitoramento...")
                val pendingResult = goAsync()
                GeofenceManager.sincronizarMonitoramentoPorJanela(context)
                GeofenceManager.verificarEExecutarSeNoLocal(context, "WindowStart") { _, _ ->
                    pendingResult.finish()
                }
            }

            GeofenceManager.ACTION_WINDOW_END -> {
                Log.i(TAG, "Fim da janela de validação de treino (+15 min). Desligando monitoramento...")
                LocationCheckinStore(context).clearPendingCheckin()
                GeofenceManager.sincronizarMonitoramentoPorJanela(context)
            }

            GeofenceManager.ACTION_EXECUTE_LOCATION_CHECKIN -> {
                Log.i(TAG, "Horário humanizado atingido! Validando presença e executando check-in...")
                val pendingResult = goAsync()
                GeofenceManager.executarCheckinHumanizado(context) { _, _ ->
                    pendingResult.finish()
                }
            }

            GeofenceManager.ACTION_GEOFENCE_EVENT -> {
                val event = GeofencingEvent.fromIntent(intent)
                if (event == null) {
                    Log.w(TAG, "GeofencingEvent nulo, ignorando")
                    return
                }
                if (event.hasError()) {
                    Log.e(TAG, "Erro no evento de geofence: ${event.errorCode}")
                    return
                }

                val trans = event.geofenceTransition
                if (trans != Geofence.GEOFENCE_TRANSITION_ENTER && trans != Geofence.GEOFENCE_TRANSITION_DWELL) {
                    Log.d(TAG, "Transição ignorada: $trans")
                    return
                }

                val dwellConfirmado = (trans == Geofence.GEOFENCE_TRANSITION_DWELL)
                Log.i(TAG, "Evento geofence recebido (transição=$trans, dwell=$dwellConfirmado).")
                val pendingResult = goAsync()
                GeofenceManager.agendarCheckinHumanizado(
                    context = context,
                    dwellConfirmado = dwellConfirmado,
                    leituraJaConfirmada = dwellConfirmado
                ) {
                    pendingResult.finish()
                }
            }
        }
    }
}
