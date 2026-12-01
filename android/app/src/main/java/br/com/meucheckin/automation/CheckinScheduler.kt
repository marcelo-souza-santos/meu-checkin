package br.com.meucheckin.automation

import android.content.Context
import androidx.work.*
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.SecureSessionStore
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import br.com.meucheckin.data.local.TreinoScheduleStore
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class CheckinWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val secureStore = SecureSessionStore(context)
        val api = ApiClient(secureStore)
        val alarmStore = TrainingAlarmStore(context)
        val logStore = CheckinLogStore(context)

        if (!api.hasSavedCredentials()) {
            return Result.success()
        }

        // 1. Reagenda alarmes exatos de horário
        CheckinManager.reagendarAlarmes(context)

        // 2. Sincroniza grade de horários via HTTP leve apenas se o cache tiver > 4 horas (sem usar GPS)
        val scheduleStore = TreinoScheduleStore(context)
        if (scheduleStore.needsSync()) {
            runCatching {
                val painel = api.get("/api/checkins-treino")
                scheduleStore.saveFromPainel(painel)
            }
        }

        // 3. Sincroniza janela de validação (desliga Geofence fora do horário; ativa dentro)
        val locationStore = LocationCheckinStore(context)
        if (locationStore.isEnabled()) {
            GeofenceManager.sincronizarMonitoramentoPorJanela(context)
            // Só consulta GPS se estiver dentro da janela ativa e sem check-in agendado/concluído
            suspendCoroutine { cont ->
                GeofenceManager.verificarEExecutarSeNoLocal(context, "CheckinSafetyWorker") { _, _ ->
                    cont.resume(Unit)
                }
            }
        }

        // 4. Tenta check-in se estiver no dia/horário de algum alarme configurado
        CheckinManager.tentarCheckin(context, api, alarmStore, logStore, forcarSeHouverTreino = false)

        return Result.success()
    }
}

/**
 * Worker de backup para executar o check-in humanizado caso o AlarmManager
 * sofra restrições de economia de bateria em segundo plano.
 */
class LocationHumanizedCheckinWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val locationStore = LocationCheckinStore(context)
        val pendingTarget = locationStore.getPendingCheckinTargetTime()
        if (!locationStore.isEnabled() || pendingTarget <= 0L) {
            return Result.success()
        }

        suspendCoroutine { cont ->
            GeofenceManager.executarCheckinHumanizado(context) { _, _ ->
                cont.resume(Unit)
            }
        }
        return Result.success()
    }
}

object CheckinScheduler {
    private const val WORK_NAME = "PeriodicCheckinSafetyWorker"

    fun iniciarAgendamentos(context: Context) {
        val request = PeriodicWorkRequestBuilder<CheckinWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
