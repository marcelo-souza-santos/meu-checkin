package br.com.meucheckin.automation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Verificador pontual de localização para agendamentos com `exigirLocalizacao = true`.
 * Só é acionado no momento em que o alarme dispara — zero monitoramento 24/7.
 */
object LocationVerifier {
    private const val TAG = "LocationVerifier"
    const val ACADEMIA_LAT = -7.0233312
    const val ACADEMIA_LNG = -37.2846139
    const val RAIO_METROS = 200f
    const val MAX_LOCATION_AGE_MS = 3 * 60_000L
    const val MAX_LOCATION_ACCURACY_METERS = 100f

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

    /**
     * Valida se uma leitura de localização é recente (≤ 3 min) e precisa (≤ 100 m).
     * Nunca aceita posições antigas em cache.
     */
    fun localizacaoConfiavel(
        fixTimeMillis: Long,
        accuracyMeters: Float,
        agoraMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (fixTimeMillis <= 0L) return false
        val idade = agoraMillis - fixTimeMillis
        if (idade < -30_000L || idade > MAX_LOCATION_AGE_MS) return false
        if (accuracyMeters <= 0f || accuracyMeters > MAX_LOCATION_ACCURACY_METERS) return false
        return true
    }

    fun estaDentroDoRaio(lat: Double, lng: Double, raioMetros: Float = RAIO_METROS): Boolean {
        val results = FloatArray(1)
        Location.distanceBetween(lat, lng, ACADEMIA_LAT, ACADEMIA_LNG, results)
        return results[0] <= raioMetros
    }

    /**
     * Consulta pontualmente a posição atual do aparelho e retorna `true`
     * somente se houver leitura confiável dentro do raio de 200m da academia.
     */
    suspend fun verificarSeEstaNaAcademia(context: Context): Boolean {
        if (!temPermissaoLocalizacao(context)) {
            Log.w(TAG, "Sem permissão de localização para verificar presença.")
            return false
        }

        // 1. Tenta posição econômica reaproveitando fix recente (≤ 2 min)
        val balanced = obterLocalizacao(context, Priority.PRIORITY_BALANCED_POWER_ACCURACY, 120_000L, 15_000L)
        if (balanced != null && localizacaoConfiavel(balanced.time, balanced.accuracy)) {
            val dentro = estaDentroDoRaio(balanced.latitude, balanced.longitude)
            Log.i(TAG, "Leitura econômica (acc=${balanced.accuracy}m): dentro=$dentro")
            return dentro
        }

        // 2. Fallback para 1 leitura HIGH_ACCURACY limitada a 20s
        val high = obterLocalizacao(context, Priority.PRIORITY_HIGH_ACCURACY, 60_000L, 20_000L)
        if (high != null && localizacaoConfiavel(high.time, high.accuracy)) {
            val dentro = estaDentroDoRaio(high.latitude, high.longitude)
            Log.i(TAG, "Leitura GPS (acc=${high.accuracy}m): dentro=$dentro")
            return dentro
        }

        Log.i(TAG, "Localização confiável indisponível no momento.")
        return false
    }

    private suspend fun obterLocalizacao(
        context: Context,
        priority: Int,
        maxAgeMs: Long,
        durationMs: Long
    ): Location? = suspendCancellableCoroutine { cont ->
        val fusedClient = LocationServices.getFusedLocationProviderClient(context)
        val req = CurrentLocationRequest.Builder()
            .setPriority(priority)
            .setMaxUpdateAgeMillis(maxAgeMs)
            .setDurationMillis(durationMs)
            .build()

        try {
            fusedClient.getCurrentLocation(req, null)
                .addOnSuccessListener { loc -> if (cont.isActive) cont.resume(loc) }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                .addOnCanceledListener { if (cont.isActive) cont.resume(null) }
        } catch (_: SecurityException) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
