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
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Gerencia o monitoramento por localização orientado aos treinos configurados pelo usuário:
 * - Validação (Geofence + GPS) fica ativa SOMENTE entre [início - 15 min] e [fim + 15 min]
 *   dos treinos selecionados e ativados.
 * - Leituras ativas de localização reaproveitam posição recente (≤ 2 min) em BALANCED_POWER_ACCURACY
 *   antes de acionar GPS (teto de 4 leituras ativas por janela).
 * - Nunca usa localização antiga em cache; se leitura não for confiável, falha em silêncio.
 * - Notificações de chegada / retentativa / erro só ocorrem com chegada confirmada no perímetro
 *   e dentro da janela do treino.
 */
object GeofenceManager {
    private const val TAG = "GeofenceManager"
    private const val GEOFENCE_ID = "academia_checkin_geofence"
    private const val LOITERING_DELAY_MS = 45 * 1000
    private const val GEOFENCE_RESPONSIVENESS_MS = 120 * 1000 // 2 min (economia de bateria)
    private const val MAX_GPS_READS_PER_WINDOW = 4
    private const val MAX_RETRIES = 3
    private const val RETRY_DELAY_MS = 2 * 60_000L

    const val ACTION_GEOFENCE_EVENT = "br.com.meucheckin.ACTION_GEOFENCE_EVENT"
    const val ACTION_WINDOW_START = "br.com.meucheckin.ACTION_LOCATION_WINDOW_START"
    const val ACTION_WINDOW_END = "br.com.meucheckin.ACTION_LOCATION_WINDOW_END"
    const val ACTION_EXECUTE_LOCATION_CHECKIN = "br.com.meucheckin.ACTION_EXECUTE_LOCATION_CHECKIN"

    private const val REQ_WINDOW_START = 7101
    private const val REQ_WINDOW_END = 7102
    private const val REQ_HUMANIZED_EXEC = 7103
    private const val BACKUP_WORK_NAME = "LocationHumanizedCheckinBackupWork"

    /**
     * Avalia a janela atual considerando apenas os treinos configurados pelo usuário.
     * Desliga completamente o Geofence fora do horário ou se não houver treinos ativos.
     */
    fun sincronizarMonitoramentoPorJanela(
        context: Context,
        agoraMillis: Long = System.currentTimeMillis()
    ) {
        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()
        val treinosAtivos = checkin.treinos.filter { it.enabled }

        if (!checkin.enabled || treinosAtivos.isEmpty() || !temPermissaoLocalizacao(context)) {
            cancelarTudo(context)
            return
        }

        val slots = TreinoScheduleStore(context).getSlots()
        val completedKeys = locationStore.getCompletedSlotKeys()
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            slots = slots,
            agoraMillis = agoraMillis,
            completedSlotKeys = completedKeys,
            configs = checkin.treinos
        )
        val ativas = TreinoJanelaHelper.janelasAtivasAgora(janelas, agoraMillis)

        if (ativas.isNotEmpty()) {
            val fimConsolidado = ativas.maxOf { it.validacaoFimMillis }
            val duracaoRestante = (fimConsolidado - agoraMillis).coerceAtLeast(60_000L)
            registrarGeofenceComExpiracao(context, checkin, duracaoRestante)
            cancelarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START)
            agendarAlarme(context, ACTION_WINDOW_END, REQ_WINDOW_END, fimConsolidado)
            Log.i(TAG, "Janela ATIVA (${ativas.first().horarioInicio}–${ativas.first().horarioFim}). Geofence expira em ${duracaoRestante / 60_000} min.")
        } else {
            cancelar(context)
            cancelarAlarme(context, ACTION_WINDOW_END, REQ_WINDOW_END)

            val proxima = TreinoJanelaHelper.proximaJanela(janelas, agoraMillis)
            if (proxima != null) {
                agendarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START, proxima.validacaoInicioMillis)
                val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(proxima.validacaoInicioMillis))
                Log.i(TAG, "Fora de janela ativa. Geofence DESLIGADA. Próxima: $fmt (${proxima.tipoTreino})")
            } else {
                cancelarAlarme(context, ACTION_WINDOW_START, REQ_WINDOW_START)
                Log.i(TAG, "Fora de janela ativa e sem próximas janelas no horizonte.")
            }
        }
    }

    fun registrar(context: Context) {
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
            .setCircularRegion(checkin.latitude, checkin.longitude, checkin.raioMetros.toFloat())
            .setExpirationDuration(expirationDurationMs)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_DWELL)
            .setLoiteringDelay(LOITERING_DELAY_MS)
            .setNotificationResponsiveness(GEOFENCE_RESPONSIVENESS_MS)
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

    fun cancelar(context: Context) {
        val client = LocationServices.getGeofencingClient(context)
        client.removeGeofences(listOf(GEOFENCE_ID))
            .addOnSuccessListener { Log.i(TAG, "Geofence removida com sucesso") }
            .addOnFailureListener { e -> Log.w(TAG, "Falha ao remover geofence: ${e.message}") }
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
     * Agenda o check-in humanizado (1 a 15 min) dentro do prazo do treino [inicio, fim].
     * Só notifica chegada quando [dwellConfirmado] == true ou [leituraJaConfirmada] == true.
     * Se vier apenas de um ENTER não confirmado, confirma silenciosamente por posição recente primeiro.
     */
    fun agendarCheckinHumanizado(
        context: Context,
        dwellConfirmado: Boolean,
        leituraJaConfirmada: Boolean = dwellConfirmado,
        agoraMillis: Long = System.currentTimeMillis(),
        onFinished: (() -> Unit)? = null
    ) {
        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()
        if (!checkin.enabled || checkin.treinos.none { it.enabled }) {
            onFinished?.invoke()
            return
        }

        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            slots = TreinoScheduleStore(context).getSlots(),
            agoraMillis = agoraMillis,
            completedSlotKeys = locationStore.getCompletedSlotKeys(),
            configs = checkin.treinos
        )
        val janelaAlvo = TreinoJanelaHelper.janelaAlvoParaCheckin(janelas, agoraMillis)
        if (janelaAlvo == null) {
            Log.d(TAG, "Evento recebido fora do prazo de qualquer treino configurado.")
            onFinished?.invoke()
            return
        }

        // Se ainda não confirmamos a posição confiável nem houve DWELL, confirma silenciosamente antes de notificar
        if (!dwellConfirmado && !leituraJaConfirmada) {
            obterLocalizacaoEconomica(context, locationStore, janelaAlvo.windowKey) { loc ->
                if (loc != null && distanciaAteAcademia(loc, checkin) <= checkin.raioMetros) {
                    agendarCheckinHumanizado(
                        context = context,
                        dwellConfirmado = false,
                        leituraJaConfirmada = true,
                        agoraMillis = System.currentTimeMillis(),
                        onFinished = onFinished
                    )
                } else {
                    Log.d(TAG, "ENTER não confirmado no perímetro (leitura ausente ou fora do raio). Silêncio.")
                    onFinished?.invoke()
                }
            }
            return
        }

        if (dwellConfirmado) {
            locationStore.setDwellConfirmed(true)
        }
        locationStore.setChegadaConfirmada(true)

        val existingTarget = locationStore.getPendingCheckinTargetTime()
        val existingSlot = locationStore.getPendingCheckinSlotKey()
        if (existingTarget > agoraMillis && existingSlot == janelaAlvo.slotKey) {
            Log.d(TAG, "Agendamento humanizado já existe para ${janelaAlvo.slotKey}; mantendo horário sorteado.")
            onFinished?.invoke()
            return
        }

        val targetMillis = TreinoJanelaHelper.calcularHorarioHumanizado(
            agoraMillis = agoraMillis,
            treinoInicioMillis = janelaAlvo.treinoInicioMillis,
            treinoFimMillis = janelaAlvo.treinoFimMillis
        )
        if (targetMillis == null) {
            onFinished?.invoke()
            return
        }

        locationStore.setPendingCheckin(targetMillis, janelaAlvo.slotKey)
        locationStore.setRetryCount(0)

        agendarDisparoHumanizado(context, targetMillis, agoraMillis)

        val horaStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(targetMillis))
        val treinoDesc = "${janelaAlvo.tipoTreino} (${janelaAlvo.horarioInicio}–${janelaAlvo.horarioFim})"
        Notifier.notificarChegadaAcademia(context, horaStr, treinoDesc)
        Log.i(TAG, "Chegada confirmada! Check-in humanizado agendado para $horaStr ($treinoDesc)")
        onFinished?.invoke()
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
        if (!checkin.enabled || checkin.treinos.none { it.enabled } || !temPermissaoLocalizacao(context)) {
            locationStore.clearPendingCheckin()
            onFinished?.invoke(false, "Check-in por localização desativado ou sem permissão")
            return
        }

        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            slots = TreinoScheduleStore(context).getSlots(),
            agoraMillis = agoraMillis,
            completedSlotKeys = locationStore.getCompletedSlotKeys(),
            configs = checkin.treinos
        )
        val janelaAlvo = TreinoJanelaHelper.janelaAlvoParaCheckin(janelas, agoraMillis)
        if (janelaAlvo == null) {
            Log.i(TAG, "Prazo do treino encerrado antes da execução humanizada.")
            locationStore.clearPendingCheckin()
            Notifier.limparNotificacaoProgresso(context)
            sincronizarMonitoramentoPorJanela(context, agoraMillis)
            onFinished?.invoke(false, "Fora do prazo do treino")
            return
        }

        val dwellConfirmado = locationStore.isDwellConfirmed()

        obterLocalizacaoEconomica(context, locationStore, janelaAlvo.windowKey) { loc ->
            if (loc != null) {
                val dist = distanciaAteAcademia(loc, checkin)
                if (dist <= checkin.raioMetros) {
                    locationStore.setChegadaConfirmada(true)
                    executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
                } else {
                    Log.i(TAG, "Usuário fora do raio (${dist.toInt()}m > ${checkin.raioMetros}m) na execução. Cancelando.")
                    locationStore.clearPendingCheckin()
                    Notifier.limparNotificacaoProgresso(context)
                    onFinished?.invoke(false, "Usuário fora da academia")
                }
            } else if (dwellConfirmado) {
                // GPS indoor indisponível, mas DWELL confirmou permanência no local
                executarApiCheckinComRetentativa(context, janelaAlvo, onFinished)
            } else {
                // Sem leitura confiável e sem DWELL: aborta em silêncio (nunca notifica fora do perímetro)
                Log.i(TAG, "Sem localização confiável na execução e sem DWELL. Encerrando silenciosamente.")
                locationStore.clearPendingCheckin()
                Notifier.limparNotificacaoProgresso(context)
                onFinished?.invoke(false, "Localização indisponível")
            }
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
                if (locationStore.isChegadaConfirmada()) {
                    Notifier.notificarErroCheckin(context, "Sessão não encontrada. Faça login no aplicativo.")
                }
                onFinished?.invoke(false, "Sem credenciais salvas")
                return@launch
            }

            val alarmStore = TrainingAlarmStore(context)
            val logStore = CheckinLogStore(context)

            when (val res = CheckinManager.tentarCheckinDetalhado(
                context = context,
                api = api,
                alarmStore = alarmStore,
                logStore = logStore,
                forcarSeHouverTreino = true,
                notificarSucesso = false,
                notificarErros = false
            )) {
                is CheckinExecucaoResultado.Sucesso -> {
                    val keyId = if (res.scheduleId > 0 && res.dataTreino.isNotBlank()) {
                        "${res.scheduleId}_${res.dataTreino}"
                    } else {
                        janelaAlvo.slotKey
                    }
                    locationStore.markSlotCheckedIn(keyId)
                    locationStore.markSlotCheckedIn("loc_${janelaAlvo.horarioInicio}_${janelaAlvo.dataTreino}")
                    locationStore.clearPendingCheckin()
                    if (!res.jaRealizadoAntes) {
                        Notifier.notificarCheckinRealizado(context, res.desc)
                    } else {
                        Notifier.limparNotificacaoProgresso(context)
                    }
                    sincronizarMonitoramentoPorJanela(context)
                    onFinished?.invoke(true, res.mensagem)
                }

                is CheckinExecucaoResultado.FalhaTemporaria -> {
                    tratarFalhaLocalizacao(context, janelaAlvo, res.motivo, onFinished)
                }

                is CheckinExecucaoResultado.FalhaDefinitiva -> {
                    val confirmada = locationStore.isChegadaConfirmada()
                    locationStore.clearPendingCheckin()
                    if (confirmada) {
                        Notifier.notificarErroCheckin(context, res.motivo)
                    } else {
                        Notifier.limparNotificacaoProgresso(context)
                    }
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
        val confirmada = locationStore.isChegadaConfirmada()
        if (!confirmada) {
            locationStore.clearPendingCheckin()
            Notifier.limparNotificacaoProgresso(context)
            onFinished?.invoke(false, motivo)
            return
        }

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
     * Verificação ativa pontual (abertura do app / início de janela).
     * Economia máxima: NÃO consulta GPS fora da janela, sem treinos configurados ou acima do teto.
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
        if (!checkin.enabled || checkin.treinos.none { it.enabled }) {
            onFinished?.invoke(false, "Check-in por localização desativado ou sem treinos configurados")
            return
        }

        val agora = System.currentTimeMillis()
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(
            slots = TreinoScheduleStore(context).getSlots(),
            agoraMillis = agora,
            completedSlotKeys = locationStore.getCompletedSlotKeys(),
            configs = checkin.treinos
        )
        val janelaAlvo = TreinoJanelaHelper.janelaAlvoParaCheckin(janelas, agora)

        if (janelaAlvo == null) {
            Log.d(TAG, "[$origem] Fora da janela de validação ou sem treino configurado pendente. GPS ignorado.")
            onFinished?.invoke(false, "Fora do horário de treino")
            return
        }

        val pendingTime = locationStore.getPendingCheckinTargetTime()
        if (pendingTime > agora && locationStore.getPendingCheckinSlotKey() == janelaAlvo.slotKey) {
            Log.d(TAG, "[$origem] Check-in humanizado já agendado. GPS ignorado.")
            onFinished?.invoke(true, "Agendamento humanizado já pendente")
            return
        }

        obterLocalizacaoEconomica(context, locationStore, janelaAlvo.windowKey) { loc ->
            if (loc == null) {
                onFinished?.invoke(false, "Localização confiável indisponível")
                return@obterLocalizacaoEconomica
            }
            val dist = distanciaAteAcademia(loc, checkin)
            Log.i(TAG, "[$origem] Distância até a academia: ${dist.toInt()}m (raio: ${checkin.raioMetros}m)")
            if (dist <= checkin.raioMetros) {
                agendarCheckinHumanizado(context, dwellConfirmado = false, leituraJaConfirmada = true) {
                    onFinished?.invoke(true, "Presença confirmada; check-in humanizado agendado")
                }
            } else {
                onFinished?.invoke(false, "Usuário a ${dist.toInt()}m da academia (fora do raio)")
            }
        }
    }

    /**
     * Leitura econômica:
     * 1) Respeita o limite de 4 leituras ativas por janela.
     * 2) Pede posição em BALANCED_POWER_ACCURACY aceitando fix de até 2 min sem ligar o GPS.
     * 3) Só se precisar de maior precisão (> 100m), faz 1 leitura HIGH_ACCURACY limitada a 20s.
     * 4) Valida sempre idade e precisão via TreinoJanelaHelper.localizacaoConfiavel.
     */
    private fun obterLocalizacaoEconomica(
        context: Context,
        locationStore: LocationCheckinStore,
        windowKey: String,
        callback: (Location?) -> Unit
    ) {
        if (!temPermissaoLocalizacao(context)) {
            callback(null)
            return
        }
        if (locationStore.getGpsReadsInWindow(windowKey) >= MAX_GPS_READS_PER_WINDOW) {
            Log.d(TAG, "Orçamento de $MAX_GPS_READS_PER_WINDOW leituras de GPS atingido para janela $windowKey.")
            callback(null)
            return
        }

        locationStore.incrementGpsReadsInWindow(windowKey)
        val fusedClient = LocationServices.getFusedLocationProviderClient(context)

        val balancedReq = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            .setMaxUpdateAgeMillis(120_000L)
            .setDurationMillis(15_000L)
            .build()

        try {
            fusedClient.getCurrentLocation(balancedReq, null)
                .addOnSuccessListener { loc ->
                    val agora = System.currentTimeMillis()
                    if (loc != null && TreinoJanelaHelper.localizacaoConfiavel(loc.time, loc.accuracy, agora)) {
                        callback(loc)
                        return@addOnSuccessListener
                    }

                    // Precisão insuficiente ou nula -> 1 leitura HIGH_ACCURACY de no máximo 20s
                    val highReq = CurrentLocationRequest.Builder()
                        .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                        .setMaxUpdateAgeMillis(60_000L)
                        .setDurationMillis(20_000L)
                        .build()

                    try {
                        fusedClient.getCurrentLocation(highReq, null)
                            .addOnSuccessListener { highLoc ->
                                val agoraHigh = System.currentTimeMillis()
                                if (highLoc != null && TreinoJanelaHelper.localizacaoConfiavel(highLoc.time, highLoc.accuracy, agoraHigh)) {
                                    callback(highLoc)
                                } else {
                                    callback(null)
                                }
                            }
                            .addOnFailureListener { callback(null) }
                            .addOnCanceledListener { callback(null) }
                    } catch (_: SecurityException) {
                        callback(null)
                    }
                }
                .addOnFailureListener { callback(null) }
                .addOnCanceledListener { callback(null) }
        } catch (_: SecurityException) {
            callback(null)
        }
    }

    private fun distanciaAteAcademia(loc: Location, checkin: LocationCheckin): Float {
        val results = FloatArray(1)
        Location.distanceBetween(loc.latitude, loc.longitude, checkin.latitude, checkin.longitude, results)
        return results[0]
    }

    /**
     * Texto amigável para exibir na UI o estado exato da janela / treinos / economia de bateria.
     */
    fun descreverStatusLocalizacao(
        context: Context,
        agoraMillis: Long = System.currentTimeMillis()
    ): String {
        val locationStore = LocationCheckinStore(context)
        val checkin = locationStore.get()
        if (!checkin.enabled) return "Desativado"
        if (!temPermissaoLocalizacao(context)) return "⚠️ Permissão de localização necessária"

        val treinosAtivos = checkin.treinos.filter { it.enabled }
        if (treinosAtivos.isEmpty()) {
            return "⚠️ Adicione pelo menos um treino para ativar o monitoramento"
        }

        val pendingTarget = locationStore.getPendingCheckinTargetTime()
        if (pendingTarget > agoraMillis && locationStore.isChegadaConfirmada()) {
            val horaStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(pendingTarget))
            return "⏳ Chegada confirmada! Check-in humanizado agendado para ~$horaStr"
        }

        val slots = TreinoScheduleStore(context).getSlots()
        val completedKeys = locationStore.getCompletedSlotKeys()
        val janelas = TreinoJanelaHelper.construirJanelasPendentes(slots, agoraMillis, completedKeys, configs = checkin.treinos)
        val ativas = TreinoJanelaHelper.janelasAtivasAgora(janelas, agoraMillis)

        if (ativas.isNotEmpty()) {
            val j = ativas.first()
            val iniStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(j.validacaoInicioMillis))
            val fimStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(j.validacaoFimMillis))
            return "📡 Janela ativa ($iniStr–$fimStr) • ${j.tipoTreino}"
        }

        if (TreinoJanelaHelper.existeTreinoConcluidoNoMomento(slots, agoraMillis, completedKeys, configs = checkin.treinos)) {
            return "✅ Check-in concluído nesta janela • Economia de bateria ativa"
        }

        val proxima = TreinoJanelaHelper.proximaJanela(janelas, agoraMillis)
        return if (proxima != null) {
            val calAgora = Calendar.getInstance().apply { timeInMillis = agoraMillis }
            val calProx = Calendar.getInstance().apply { timeInMillis = proxima.validacaoInicioMillis }
            val mesmoDia = calAgora.get(Calendar.DAY_OF_YEAR) == calProx.get(Calendar.DAY_OF_YEAR) &&
                calAgora.get(Calendar.YEAR) == calProx.get(Calendar.YEAR)
            val fmt = if (mesmoDia) {
                "hoje às " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(proxima.validacaoInicioMillis))
            } else {
                SimpleDateFormat("EEE HH:mm", Locale("pt", "BR")).format(Date(proxima.validacaoInicioMillis))
            }
            "💤 Em espera (economia de bateria) • Próxima: $fmt"
        } else {
            "💤 Em espera (economia de bateria)"
        }
    }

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
