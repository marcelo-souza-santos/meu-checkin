package br.com.meucheckin.automation

import android.content.Context
import androidx.work.*
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.SecureSessionStore
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import br.com.meucheckin.domain.model.AlarmWindowHelper
import java.util.concurrent.TimeUnit

/**
 * Worker periódico de segurança (a cada 60 minutos).
 * - Não faz chamadas à API nem ao GPS quando não há alarmes ativos na janela.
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
        if (alarmesAtivos.isEmpty()) return Result.success()

        // 1. Reagenda alarmes exatos (operação puramente local)
        CheckinManager.reagendarAlarmes(context)

        // 2. Só chama a API (e localização, se o alarme exigir) dentro da janela do alarme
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
