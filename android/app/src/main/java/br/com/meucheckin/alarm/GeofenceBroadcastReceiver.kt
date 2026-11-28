package br.com.meucheckin.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import br.com.meucheckin.automation.CheckinManager
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.SecureSessionStore
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Recebe eventos de geofence ENTER ou DWELL na região da academia.
 * Executa imediatamente o check-in automático sem delays longos
 * para evitar que o Android encerre o processo do BroadcastReceiver.
 */
class GeofenceBroadcastReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "GeofenceReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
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

        Log.i(TAG, "Chegada na academia detectada (transição: $trans)! Executando check-in imediatamente...")

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val secureStore = SecureSessionStore(context)
                val api = ApiClient(secureStore)

                if (!api.hasSavedCredentials()) {
                    Log.w(TAG, "Sem credenciais salvas, abortando check-in por geofence")
                    return@launch
                }

                val alarmStore = TrainingAlarmStore(context)
                val logStore = CheckinLogStore(context)

                Log.i(TAG, "Executando tentarCheckin(forcarSeHouverTreino=true) por geofence...")
                val (ok, msg) = CheckinManager.tentarCheckin(
                    context, api, alarmStore, logStore,
                    forcarSeHouverTreino = true
                )
                Log.i(TAG, "Resultado do check-in por geofence: sucesso=$ok, mensagem=$msg")
            } catch (e: Exception) {
                Log.e(TAG, "Erro no check-in por geofence: ${e.message}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
