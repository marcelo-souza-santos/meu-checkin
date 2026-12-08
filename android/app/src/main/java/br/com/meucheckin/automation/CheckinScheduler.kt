package br.com.meucheckin.automation

import android.content.Context
import androidx.work.*
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.SecureSessionStore
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import br.com.meucheckin.data.local.TreinoScheduleStore
import br.com.meucheckin.domain.model.AlarmWindowHelper
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Worker periódico de segurança (a cada 60 minutos).
 * - Não faz chamadas à API nem ao GPS quando não há alarmes/janelas ativas.
 * - Não dispara notificações de erro em segundo plano.
 */
class CheckinWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val secureStore = SecureSessionStore(context)
        val api = ApiClient(secureStore)
        if (!api.hasSavedCredentials()) return Result.success()

        val alarmStore = TrainingAlarmStore(context)
        val alarmesAtivos = alarmStore.getAlarms().filter { it.enabled }
        val locationStore = LocationCheckinStore(context)
        val locationAtivo = locationStore.isEnabled() && locationStore.getTreinos().any { it.enabled }

        // Nada ativo -> encerra sem tocar na rede ou no GPS
        if (alarmesAtivos.isEmpty() && !locationAtivo) {
            return Result.success()
        }

        // 1. Reagenda alarmes exatos de horário (operação puramente local)
        if (alarmesAtivos.isNotEmpty()) {
            CheckinManager.reagendarAlarmes(context)
        }

        // 2. Se localização ativa com treinos configurados:
        //    - Sync da grade via HTTP no máximo 1x ao dia (24h)
        //    - Sincroniza janelas de Geofence (sem leitura ativa de GPS; o Geofence é o sensor principal)
        if (locationAtivo) {
            val scheduleStore = TreinoScheduleStore(context)
            if (scheduleStore.needsSync(maxAgeMs = 24 * 60 * 60_000L)) {
                runCatching {
                    val painel = api.get("/api/checkins-treino")
                    scheduleStore.saveFromPainel(painel)
                }
            }
            GeofenceManager.sincronizarMonitoramentoPorJanela(context)
        }

        // 3. Alarmes por horário: só chama a API se agora estiver na janela do alarme (erros silenciosos)
        val agora = System.currentTimeMillis()
        if (AlarmWindowHelper.existeAlarmeNaJanelaAgora(alarmesAtivos, agora)) {
            val logStore = CheckinLogStore(context)
            CheckinManager.tentarCheckinDetalhado(
                context = context,
                api = api,
                alarmStore = alarmStore,
                logStore = logStore,
                forcarSeHouverTreino = false,
                notificarSucesso = true,
                notificarErros = false
            )
        }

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
        val request = PeriodicWorkRequestBuilder<CheckinWorker>(60, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
