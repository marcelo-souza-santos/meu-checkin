package br.com.meucheckin.automation

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import br.com.meucheckin.alarm.GeofenceBroadcastReceiver
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.SecureSessionStore
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import br.com.meucheckin.domain.model.LocationCheckin
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Gerencia o registro/cancelamento de geofences e verificação direta de localização.
 * - Registra geofence com triggers ENTER e DWELL (30s) com raio de 200m.
 * - Fornece verificação ativa de localização para o WorkManager periódico e ao abrir o app.
 */
object GeofenceManager {
    private const val TAG = "GeofenceManager"
    private const val GEOFENCE_ID = "academia_checkin_geofence"
    private const val LOITERING_DELAY_MS = 30 * 1000 // 30 segundos de permanência

    /**
     * Registra a geofence com triggers ENTER e DWELL no sistema Android.
     */
    fun registrar(context: Context, checkin: LocationCheckin = LocationCheckin.padrao()) {
        if (!temPermissaoLocalizacao(context)) {
            Log.w(TAG, "Sem permissão de localização para registrar geofence")
            return
        }

        val geofence = Geofence.Builder()
            .setRequestId(GEOFENCE_ID)
            .setCircularRegion(
                checkin.latitude,
                checkin.longitude,
                checkin.raioMetros.toFloat()
            )
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_DWELL)
            .setLoiteringDelay(LOITERING_DELAY_MS)
            .build()

        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_DWELL)
            .addGeofence(geofence)
            .build()

        val client = LocationServices.getGeofencingClient(context)
        try {
            client.addGeofences(request, criarPendingIntent(context))
                .addOnSuccessListener {
                    Log.i(TAG, "Geofence registrada: ${checkin.nome} (${checkin.latitude}, ${checkin.longitude}) raio=${checkin.raioMetros}m")
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Falha ao registrar geofence: ${e.message}")
                }
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException ao registrar geofence: ${e.message}")
        }
    }

    /** Remove a geofence ativa */
    fun cancelar(context: Context) {
        val client = LocationServices.getGeofencingClient(context)
        client.removeGeofences(listOf(GEOFENCE_ID))
            .addOnSuccessListener {
                Log.i(TAG, "Geofence removida com sucesso")
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Falha ao remover geofence: ${e.message}")
            }
    }

    /**
     * Verificação ativa de localização via FusedLocationProviderClient.
     * Útil quando o aparelho entra em Doze Mode ou quando o app é aberto pelo usuário.
     */
    fun verificarEExecutarSeNoLocal(
        context: Context,
        origem: String = "Manual",
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        if (!temPermissaoLocalizacao(context)) {
            Log.w(TAG, "[$origem] Sem permissão de localização para verificação direta")
            onFinished?.invoke(false, "Sem permissão de localização")
            return
        }

        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()
        if (!checkin.enabled) {
            onFinished?.invoke(false, "Check-in por localização desativado")
            return
        }

        val fusedClient = LocationServices.getFusedLocationProviderClient(context)
        try {
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        avaliarDistanciaECheckin(context, loc, checkin, origem, onFinished)
                    } else {
                        // Fallback para última localização conhecida
                        fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                            if (lastLoc != null) {
                                avaliarDistanciaECheckin(context, lastLoc, checkin, origem, onFinished)
                            } else {
                                Log.w(TAG, "[$origem] Localização nula")
                                onFinished?.invoke(false, "Localização GPS indisponível")
                            }
                        }
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "[$origem] Erro ao obter localização: ${e.message}")
                    onFinished?.invoke(false, "Erro ao obter localização: ${e.message}")
                }
        } catch (e: SecurityException) {
            Log.e(TAG, "[$origem] SecurityException: ${e.message}")
            onFinished?.invoke(false, "Permissão de localização revogada")
        }
    }

    private fun avaliarDistanciaECheckin(
        context: Context,
        loc: Location,
        checkin: LocationCheckin,
        origem: String,
        onFinished: ((Boolean, String) -> Unit)?
    ) {
        val results = FloatArray(1)
        Location.distanceBetween(
            loc.latitude,
            loc.longitude,
            checkin.latitude,
            checkin.longitude,
            results
        )
        val distanciaMetros = results[0]
        Log.i(TAG, "[$origem] Distância do usuário até a academia: ${distanciaMetros.toInt()}m (raio: ${checkin.raioMetros}m)")

        if (distanciaMetros <= checkin.raioMetros) {
            CoroutineScope(Dispatchers.IO).launch {
                val secureStore = SecureSessionStore(context)
                val api = ApiClient(secureStore)
                if (api.hasSavedCredentials()) {
                    val alarmStore = TrainingAlarmStore(context)
                    val logStore = CheckinLogStore(context)
                    val (ok, msg) = CheckinManager.tentarCheckin(
                        context, api, alarmStore, logStore,
                        forcarSeHouverTreino = true
                    )
                    Log.i(TAG, "[$origem] Check-in concluído: sucesso=$ok, msg=$msg")
                    onFinished?.invoke(ok, msg)
                } else {
                    onFinished?.invoke(false, "Sem credenciais salvas")
                }
            }
        } else {
            val msg = "Usuário a ${distanciaMetros.toInt()}m da academia (fora do raio de ${checkin.raioMetros}m)"
            Log.i(TAG, "[$origem] $msg")
            onFinished?.invoke(false, msg)
        }
    }

    /** Verifica se as permissões necessárias de localização estão concedidas */
    fun temPermissaoLocalizacao(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val background = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else true

        return fine && background
    }

    private fun criarPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            action = "br.com.meucheckin.ACTION_GEOFENCE_EVENT"
        }
        return PendingIntent.getBroadcast(
            context,
            GEOFENCE_ID.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }
}
