package br.com.meucheckin.automation

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.*
import br.com.meucheckin.alarm.GeofenceBroadcastReceiver
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.SecureSessionStore
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import br.com.meucheckin.data.local.TreinoScheduleStore
import br.com.meucheckin.domain.model.LocationCheckin
import br.com.meucheckin.domain.model.TreinoJanela
import br.com.meucheckin.domain.model.TreinoJanelaHelper
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Gerencia o monitoramento por localização orientado a janelas de treino:
 * - Validação (Geofence + GPS) fica ativa SOMENTE entre [início - 15 min] e [fim + 15 min].
 * - Check-in ocorre de forma humanizada (sorteio de 1 a 15 min após detecção) e
 *   SEMPRE dentro do prazo do treino [início, fim].
 * - Ao concluir o check-in da janela atual, desliga o monitoramento até a próxima janela.
 */
object GeofenceManager {
    private const val TAG = "GeofenceManager"
    private const val GEOFENCE_ID = "academia_checkin_geofence"
    private const val LOITERING_DELAY_MS = 45 * 1000 // 45s para confirmar permanência (DWELL)
    private const val MAX_RETRIES = 3
    private const val RETRY_DELAY_MS = 2 * 60_000L // 2 min entre retentativas

    const val ACTION_GEOFENCE_EVENT = "br.com.meucheckin.ACTION_GEOFENCE_EVENT"
    const val ACTION_WINDOW_START = "br.com.meucheckin.ACTION_LOCATION_WINDOW_START"
    const val ACTION_WINDOW_END = "br.com.meucheckin.ACTION_LOCATION_WINDOW_END"
    const val ACTION_EXECUTE_LOCATION_CHECKIN = "br.com.meucheckin.ACTION_EXECUTE_LOCATION_CHECKIN"

    private const val REQ_WINDOW_START = 7101
    private const val REQ_WINDOW_END = 7102
    private const val REQ_HUMANIZED_EXEC = 7103
    private const val BACKUP_WORK_NAME = "LocationHumanizedCheckinBackupWork"

    /**
     * Avalia a janela atual e sincroniza o Geofence + Alarmes de início/fim de janela.
     * Desliga completamente o Geofence quando fora do horário de treino.
     */
    fun sincronizarMonitoramentoPorJanela(
        context: Context,
        agoraMillis: Long = System.currentTimeMillis()
    ) {
        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()

        if (!checkin.enabled || !temPermissaoLocalizacao(context)) {
            cancelarTudo(context)
            return
        }

        val scheduleStore = TreinoScheduleStore(context)
        val slots = scheduleStore.getSlots()
        val completedKeys = locationStore.getCompletedSlotKeys()
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(slots, agoraMillis, completedKeys)
        val ativas = TreinoJanelaHelper.janelasAtivasAgora(janelas, agoraMillis)

        if (ativas.isNotEmpty()) {
            val fimConsolidado = ativas.maxOf { it.validacaoFimMillis }
            val duracaoRestante = (fimConsolidado - agoraMillis).coerceAtLeast(60_000L)
            registrarGeofenceComExpiracao(context, checkin, duracaoRestante)
            cancelarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START)
            agendarAlarme(context, ACTION_WINDOW_END, REQ_WINDOW_END, fimConsolidado)
            Log.i(TAG, "Janela de validação ATIVA (${ativas.first().horarioInicio}–${ativas.first().horarioFim}). Geofence expira em ${duracaoRestante / 60_000} min.")
        } else {
            // Fora de qualquer janela pendente: desliga Geofence para economizar bateria
            cancelar(context)
            cancelarAlarme(context, ACTION_WINDOW_END, REQ_WINDOW_END)

            val proxima = TreinoJanelaHelper.proximaJanela(janelas, agoraMillis)
            if (proxima != null) {
                agendarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START, proxima.validacaoInicioMillis)
                val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(proxima.validacaoInicioMillis))
                Log.i(TAG, "Fora de janela ativa. Geofence DESLIGADA. Próxima validação: $fmt (${proxima.tipoTreino})")
            } else {
                cancelarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START)
                Log.i(TAG, "Fora de janela ativa e sem próximas janelas no horizonte.")
            }
        }
    }

    /**
     * Registra Geofence para o período da janela ativa.
     */
    fun registrar(context: Context, checkin: LocationCheckin = LocationCheckin.padrao()) {
        sincronizarMonitoramentoPorJanela(context)
    }

    private fun registrarGeofenceComExpiracao(
        context: Context,
        checkin: LocationCheckin,
        expirationDurationMs: Long
    ) {
        if (!temPermissaoLocalizacao(context)) return

        val geofence = Geofence.Builder()
            .setRequestId(GEOFENCE_ID)
            .setCircularRegion(
                checkin.latitude,
                checkin.longitude,
                checkin.raioMetros.toFloat()
            )
            .setExpirationDuration(expirationDurationMs)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_DWELL)
            .setLoiteringDelay(LOITERING_DELAY_MS)
            .build()

        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_DWELL)
            .addGeofence(geofence)
            .build()

        val client = LocationServices.getGeofencingClient(context)
        try {
            client.addGeofences(request, criarGeofencePendingIntent(context))
                .addOnSuccessListener {
                    Log.i(TAG, "Geofence registrada (${checkin.nome}) raio=${checkin.raioMetros}m")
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

    fun cancelarTudo(context: Context) {
        cancelar(context)
        cancelarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START)
        cancelarAlarme(context, ACTION_WINDOW_END, REQ_WINDOW_END)
        cancelarAlarme(context, ACTION_EXECUTE_LOCATION_CHECKIN, REQ_HUMANIZED_EXEC)
        WorkManager.getInstance(context).cancelUniqueWork(BACKUP_WORK_NAME)
        LocationCheckinStore(context).clearPendingCheckin()
        Notifier.limparNotificacaoProgresso(context)
    }

    /**
     * Agenda o check-in humanizado (1 a 15 min) dentro do prazo do treino [inicio, fim]
     * quando o usuário é detectado no local.
     */
    fun agendarCheckinHumanizado(
        context: Context,
        dwellConfirmado: Boolean,
        agoraMillis: Long = System.currentTimeMillis()
    ) {
        val locationStore = LocationCheckinStore(context)
        if (!locationStore.isEnabled()) return

        val scheduleStore = TreinoScheduleStore(context)
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            scheduleStore.getSlots(),
            agoraMillis,
            locationStore.getCompletedSlotKeys()
        )
        val janelaAlvo = TreinoJanelaHelper.janelaAlvoParaCheckin(janelas, agoraMillis)
        if (janelaAlvo == null) {
            Log.i(TAG, "Chegada detectada, mas fora do prazo de qualquer treino pendente hoje.")
            return
        }

        if (dwellConfirmado) {
            locationStore.setDwellConfirmed(true)
        }

        // Evita sobrescrever um agendamento humanizado que já está pendente no futuro para o mesmo treino
        val existingTarget = locationStore.getPendingCheckinTargetTime()
        val existingSlot = locationStore.getPendingCheckinSlotKey()
        if (existingTarget > agoraMillis && existingSlot == janelaAlvo.slotKey) {
            Log.d(TAG, "Agendamento humanizado já existe para ${janelaAlvo.slotKey}; mantendo horário sorteado.")
            return
        }

        val targetMillis = TreinoJanelaHelper.calcularHorarioHumanizado(
            agoraMillis = agoraMillis,
            treinoInicioMillis = janelaAlvo.treinoInicioMillis,
            treinoFimMillis = janelaAlvo.treinoFimMillis
        ) ?: return

        locationStore.setPendingCheckin(targetMillis, janelaAlvo.slotKey)
        locationStore.setRetryCount(0)

        agendarDisparoHumanizado(context, targetMillis, agoraMillis)

        val horaStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(targetMillis))
        val treinoDesc = "${janelaAlvo.tipoTreino} (${janelaAlvo.horarioInicio}–${janelaAlvo.horarioFim})"
        Notifier.notificarChegadaAcademia(context, horaStr, treinoDesc)
        Log.i(TAG, "Check-in humanizado agendado para $horaStr ($treinoDesc)")
    }

    /**
     * Executa o check-in no horário sorteado após revalidar a presença no local.
     */
    fun executarCheckinHumanizado(
        context: Context,
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        val agoraMillis = System.currentTimeMillis()
        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()
        if (!checkin.enabled || !temPermissaoLocalizacao(context)) {
            locationStore.clearPendingCheckin()
            onFinished?.invoke(false, "Check-in por localização desativado ou sem permissão")
            return
        }

        val scheduleStore = TreinoScheduleStore(context)
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            scheduleStore.getSlots(),
            agoraMillis,
            locationStore.getCompletedSlotKeys()
        )
        val janelaAlvo = TreinoJanelaHelper.janelaAlvoParaCheckin(janelas, agoraMillis)
        if (janelaAlvo == null) {
            Log.i(TAG, "Prazo do treino encerrado antes da execução humanizada.")
            locationStore.clearPendingCheckin()
            sincronizarMonitoramentoPorJanela(context, agoraMillis)
            onFinished?.invoke(false, "Fora do prazo do treino")
            return
        }

        val dwellConfirmado = locationStore.isDwellConfirmed()
        val fusedClient = LocationServices.getFusedLocationProviderClient(context)

        try {
            fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        processarLocalizacaoParaExecucao(context, loc, checkin, janelaAlvo, onFinished)
                    } else {
                        fusedClient.lastLocation
                            .addOnSuccessListener { lastLoc ->
                                if (lastLoc != null) {
                                    processarLocalizacaoParaExecucao(context, lastLoc, checkin, janelaAlvo, onFinished)
                                } else if (dwellConfirmado) {
                                    // GPS indoor indisponível, mas DWELL confirmou permanência
                                    executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
                                } else {
                                    tratarFalhaLocalizacao(context, janelaAlvo, "Sinal de GPS indisponível no local.", onFinished)
                                }
                            }
                            .addOnFailureListener {
                                if (dwellConfirmado) {
                                    executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
                                } else {
                                    tratarFalhaLocalizacao(context, janelaAlvo, "Sinal de GPS indisponível no local.", onFinished)
                                }
                            }
                    }
                }
                .addOnFailureListener { e ->
                    if (dwellConfirmado) {
                        executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
                    } else {
                        tratarFalhaLocalizacao(context, janelaAlvo, "Erro ao verificar localização: ${e.message}", onFinished)
                    }
                }
                .addOnCanceledListener {
                    if (dwellConfirmado) {
                        executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
                    } else {
                        tratarFalhaLocalizacao(context, janelaAlvo, "Consulta de localização cancelada.", onFinished)
                    }
                }
        } catch (e: SecurityException) {
            locationStore.clearPendingCheckin()
            onFinished?.invoke(false, "Permissão de localização revogada")
        }
    }

    private fun processarLocalizacaoParaExecucao(
        context: Context,
        loc: Location,
        checkin: LocationCheckin,
        janelaAlvo: TreinoJanela,
        onFinished: ((Boolean, String) -> Unit)?
    ) {
        val results = FloatArray(1)
        Location.distanceBetween(loc.latitude, loc.longitude, checkin.latitude, checkin.longitude, results)
        val distancia = results[0]

        if (distancia <= checkin.raioMetros) {
            executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
        } else {
            // Usuário saiu antes do horário sorteado (ex: passou na rua) -> descarta sem check-in falso
            Log.i(TAG, "Usuário fora do raio (${distancia.toInt()}m > ${checkin.raioMetros}m) no momento da execução. Descartando falso positivo.")
            LocationCheckinStore(context).clearPendingCheckin()
            Notifier.limparNotificacaoProgresso(context)
            onFinished?.invoke(false, "Usuário saiu da área da academia antes do check-in")
        }
    }

    private fun executarApiCheckinComRetentativa(
        context: Context,
        janelaAlvo: TreinoJanela,
        onFinished: ((Boolean, String) -> Unit)?
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            val secureStore = SecureSessionStore(context)
            val api = ApiClient(secureStore)
            val locationStore = LocationCheckinStore(context)

            if (!api.hasSavedCredentials()) {
                locationStore.clearPendingCheckin()
                Notifier.notificarErroCheckin(context, "Sessão não encontrada. Faça login no aplicativo.")
                onFinished?.invoke(false, "Sem credenciais salvas")
                return@launch
            }

            val alarmStore = TrainingAlarmStore(context)
            val logStore = CheckinLogStore(context)

            when (val res = CheckinManager.tentarCheckinDetalhado(
                context, api, alarmStore, logStore,
                forcarSeHouverTreino = true,
                notificar = false
            )) {
                is CheckinExecucaoResultado.Sucesso -> {
                    val key = if (res.scheduleId > 0 && res.dataTreino.isNotBlank()) {
                        "${res.scheduleId}_${res.dataTreino}"
                    } else {
                        janelaAlvo.slotKey
                    }
                    locationStore.markSlotCheckedIn(key)
                    locationStore.clearPendingCheckin()
                    if (!res.jaRealizadoAntes) {
                        Notifier.notificarCheckinRealizado(context, res.desc)
                    } else {
                        Notifier.limparNotificacaoProgresso(context)
                    }
                    // Atualiza monitoramento: desliga Geofence se não houver mais treino pendente nesta janela
                    sincronizarMonitoramentoPorJanela(context)
                    onFinished?.invoke(true, res.mensagem)
                }

                is CheckinExecucaoResultado.FalhaTemporaria -> {
                    tratarFalhaLocalizacao(context, janelaAlvo, res.motivo, onFinished)
                }

                is CheckinExecucaoResultado.FalhaDefinitiva -> {
                    locationStore.clearPendingCheckin()
                    Notifier.notificarErroCheckin(context, res.motivo)
                    onFinished?.invoke(false, res.motivo)
                }
            }
        }
    }

    private fun tratarFalhaLocalizacao(
        context: Context,
        janelaAlvo: TreinoJanela,
        motivo: String,
        onFinished: ((Boolean, String) -> Unit)?
    ) {
        val locationStore = LocationCheckinStore(context)
        val agora = System.currentTimeMillis()
        val retryAtual = locationStore.getRetryCount() + 1
        val proximoAlvo = agora + RETRY_DELAY_MS

        if (retryAtual <= MAX_RETRIES && proximoAlvo <= janelaAlvo.treinoFimMillis) {
            locationStore.setRetryCount(retryAtual)
            locationStore.setPendingCheckin(proximoAlvo, janelaAlvo.slotKey)
            agendarDisparoHumanizado(context, proximoAlvo, agora)
            Notifier.notificarTentandoNovamente(context, motivo, retryAtual, MAX_RETRIES)
            onFinished?.invoke(false, "Retentativa $retryAtual/$MAX_RETRIES agendada: $motivo")
        } else {
            locationStore.clearPendingCheckin()
            Notifier.notificarErroCheckin(context, motivo)
            onFinished?.invoke(false, motivo)
        }
    }

    /**
     * Verificação ativa (WorkManager / AppOpen).
     * Economia máxima: NÃO consulta GPS se estiver fora da janela de validação ou se já estiver concluído/agendado.
     */
    fun verificarEExecutarSeNoLocal(
        context: Context,
        origem: String = "Manual",
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        if (!temPermissaoLocalizacao(context)) {
            onFinished?.invoke(false, "Sem permissão de localização")
            return
        }

        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()
        if (!checkin.enabled) {
            onFinished?.invoke(false, "Check-in por localização desativado")
            return
        }

        val agora = System.currentTimeMillis()
        val scheduleStore = TreinoScheduleStore(context)
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            scheduleStore.getSlots(),
            agora,
            locationStore.getCompletedSlotKeys()
        )
        val janelaAlvo = TreinoJanelaHelper.janelaAlvoParaCheckin(janelas, agora)

        if (janelaAlvo == null) {
            Log.d(TAG, "[$origem] Fora da janela de validação ou sem treino pendente. GPS ignorado (economia de bateria).")
            onFinished?.invoke(false, "Fora do horário de treino")
            return
        }

        // Se já existe um agendamento humanizado no futuro, não precisa re-consultar GPS
        val pendingTime = locationStore.getPendingCheckinTargetTime()
        if (pendingTime > agora && locationStore.getPendingCheckinSlotKey() == janelaAlvo.slotKey) {
            Log.d(TAG, "[$origem] Check-in humanizado já agendado. GPS ignorado.")
            onFinished?.invoke(true, "Agendamento humanizado já pendente")
            return
        }

        val fusedClient = LocationServices.getFusedLocationProviderClient(context)
        try {
            fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        avaliarDistanciaEAgendar(context, loc, checkin, origem, onFinished)
                    } else {
                        fusedClient.lastLocation
                            .addOnSuccessListener { lastLoc ->
                                if (lastLoc != null) {
                                    avaliarDistanciaEAgendar(context, lastLoc, checkin, origem, onFinished)
                                } else {
                                    onFinished?.invoke(false, "Localização GPS indisponível")
                                }
                            }
                            .addOnFailureListener {
                                onFinished?.invoke(false, "Localização GPS indisponível")
                            }
                    }
                }
                .addOnFailureListener { e ->
                    onFinished?.invoke(false, "Erro ao obter localização: ${e.message}")
                }
                .addOnCanceledListener {
                    onFinished?.invoke(false, "Consulta de localização cancelada")
                }
        } catch (e: SecurityException) {
            onFinished?.invoke(false, "Permissão de localização revogada")
        }
    }

    private fun avaliarDistanciaEAgendar(
        context: Context,
        loc: Location,
        checkin: LocationCheckin,
        origem: String,
        onFinished: ((Boolean, String) -> Unit)?
    ) {
        val results = FloatArray(1)
        Location.distanceBetween(loc.latitude, loc.longitude, checkin.latitude, checkin.longitude, results)
        val distanciaMetros = results[0]
        Log.i(TAG, "[$origem] Distância até a academia: ${distanciaMetros.toInt()}m (raio: ${checkin.raioMetros}m)")

        if (distanciaMetros <= checkin.raioMetros) {
            agendarCheckinHumanizado(context, dwellConfirmado = false)
            onFinished?.invoke(true, "Presença detectada; check-in humanizado agendado")
        } else {
            onFinished?.invoke(false, "Usuário a ${distanciaMetros.toInt()}m da academia (fora do raio)")
        }
    }

    /**
     * Texto amigável para exibir na UI o estado exato da janela / agendamento / economia de bateria.
     */
    fun descreverStatusLocalizacao(
        context: Context,
        agoraMillis: Long = System.currentTimeMillis()
    ): String {
        val locationStore = LocationCheckinStore(context)
        if (!locationStore.isEnabled()) return "Desativado"
        if (!temPermissaoLocalizacao(context)) return "⚠️ Permissão de localização necessária"

        val pendingTarget = locationStore.getPendingCheckinTargetTime()
        if (pendingTarget > agoraMillis) {
            val horaStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(pendingTarget))
            return "⏳ Chegada detectada! Check-in humanizado agendado para ~$horaStr"
        }

        val slots = TreinoScheduleStore(context).getSlots()
        val completedKeys = locationStore.getCompletedSlotKeys()
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(slots, agoraMillis, completedKeys)
        val ativas = TreinoJanelaHelper.janelasAtivasAgora(janelas, agoraMillis)

        if (ativas.isNotEmpty()) {
            val j = ativas.first()
            val iniStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(j.validacaoInicioMillis))
            val fimStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(j.validacaoFimMillis))
            return "📡 Janela ativa ($iniStr–$fimStr) • Monitorando chegada"
        }

        if (TreinoJanelaHelper.existeTreinoConcluidoNoMomento(slots, agoraMillis, completedKeys)) {
            return "✅ Check-in concluído nesta janela • Economia de bateria ativa"
        }

        val proxima = TreinoJanelaHelper.proximaJanela(janelas, agoraMillis)
        return if (proxima != null) {
            val calAgora = java.util.Calendar.getInstance().apply { timeInMillis = agoraMillis }
            val calProx = java.util.Calendar.getInstance().apply { timeInMillis = proxima.validacaoInicioMillis }
            val mesmoDia = calAgora.get(java.util.Calendar.DAY_OF_YEAR) == calProx.get(java.util.Calendar.DAY_OF_YEAR) &&
                calAgora.get(java.util.Calendar.YEAR) == calProx.get(java.util.Calendar.YEAR)
            val fmt = if (mesmoDia) {
                "hoje às " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(proxima.validacaoInicioMillis))
            } else {
                SimpleDateFormat("EEE HH:mm", Locale("pt", "BR")).format(Date(proxima.validacaoInicioMillis))
            }
            "💤 Em espera (economia de bateria) • Próxima janela: $fmt"
        } else {
            "💤 Em espera (economia de bateria)"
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

    private fun agendarDisparoHumanizado(context: Context, targetMillis: Long, agoraMillis: Long) {
        agendarAlarme(context, ACTION_EXECUTE_LOCATION_CHECKIN, REQ_HUMANIZED_EXEC, targetMillis)

        // Backup via WorkManager caso o aparelho restrinja alarmes em Doze
        val delayMs = (targetMillis - agoraMillis + 15_000L).coerceAtLeast(15_000L)
        val request = OneTimeWorkRequestBuilder<LocationHumanizedCheckinWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            BACKUP_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    private fun agendarAlarme(context: Context, action: String, requestCode: Int, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            this.action = action
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        }
    }

    private fun cancelarAlarme(context: Context, action: String, requestCode: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            this.action = action
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }

    private fun criarGeofencePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            action = ACTION_GEOFENCE_EVENT
        }
        return PendingIntent.getBroadcast(
            context,
            GEOFENCE_ID.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }
}
