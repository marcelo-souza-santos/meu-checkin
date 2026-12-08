package br.com.meucheckin.domain.model

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

/**
 * Slot de treino armazenado no cache local para cálculo de janelas de monitoramento.
 */
data class TreinoSlotCache(
    val scheduleId: Int,
    val tipoTreino: String,
    val horarioInicio: String,
    val horarioFim: String,
    val diaSemana: Int, // 1=Seg ... 7=Dom
    val dataTreino: String? = null, // "yyyy-MM-dd" quando vindo da API
    val cancelled: Boolean = false,
    val jaRealizado: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schedule_id", scheduleId)
        put("tipo_treino", tipoTreino)
        put("horario_inicio", horarioInicio)
        put("horario_fim", horarioFim)
        put("dia_semana", diaSemana)
        if (dataTreino != null) put("data_treino", dataTreino)
        put("cancelled", cancelled)
        put("ja_realizado", jaRealizado)
    }

    companion object {
        fun fromJson(json: JSONObject): TreinoSlotCache = TreinoSlotCache(
            scheduleId = json.optInt("schedule_id", 0),
            tipoTreino = json.optString("tipo_treino", "Gi"),
            horarioInicio = json.optString("horario_inicio", ""),
            horarioFim = json.optString("horario_fim", ""),
            diaSemana = json.optInt("dia_semana", 1),
            dataTreino = json.optString("data_treino", "").takeIf { it.isNotBlank() },
            cancelled = json.optBoolean("cancelled", false),
            jaRealizado = json.optBoolean("ja_realizado", false)
        )
    }
}

/**
 * Representa a janela de monitoramento (validação ±15 min) e o prazo do treino (início..fim).
 */
data class TreinoJanela(
    val scheduleId: Int,
    val tipoTreino: String,
    val horarioInicio: String,
    val horarioFim: String,
    val diaSemana: Int,
    val dataTreino: String,
    val treinoInicioMillis: Long,
    val treinoFimMillis: Long,
    val validacaoInicioMillis: Long,
    val validacaoFimMillis: Long
) {
    val slotKey: String get() = "${scheduleId}_$dataTreino"
    val windowKey: String get() = "${dataTreino}_${horarioInicio}"

    fun estaNaJanelaValidacao(agoraMillis: Long): Boolean =
        agoraMillis in validacaoInicioMillis..validacaoFimMillis

    fun estaNoPrazoDoTreino(agoraMillis: Long): Boolean =
        agoraMillis in treinoInicioMillis..treinoFimMillis
}

object TreinoJanelaHelper {
    const val MARGEM_VALIDACAO_MS = 15 * 60_000L
    const val DURACAO_PADRAO_TREINO_MS = 90 * 60_000L
    const val MIN_DELAY_HUMANIZADO_MS = 1 * 60_000L
    const val MAX_DELAY_HUMANIZADO_MS = 15 * 60_000L
    const val MAX_LOCATION_AGE_MS = 3 * 60_000L
    const val MAX_LOCATION_ACCURACY_METERS = 100f

    /**
     * Valida se uma leitura de localização é recente e precisa o suficiente para confirmar chegada.
     * Evita falsos positivos de posições antigas em cache ou sinais imprecisos de torre celular.
     */
    fun localizacaoConfiavel(
        fixTimeMillis: Long,
        accuracyMeters: Float,
        agoraMillis: Long = System.currentTimeMillis(),
        maxAgeMs: Long = MAX_LOCATION_AGE_MS,
        maxAccuracyMeters: Float = MAX_LOCATION_ACCURACY_METERS
    ): Boolean {
        if (fixTimeMillis <= 0L) return false
        val idade = agoraMillis - fixTimeMillis
        if (idade < -30_000L || idade > maxAgeMs) return false
        if (accuracyMeters <= 0f || accuracyMeters > maxAccuracyMeters) return false
        return true
    }

    /**
     * Horários padrão da academia (fallback quando ainda não há cache da API).
     */
    fun fallbackSlots(): List<TreinoSlotCache> = listOf(
        TreinoSlotCache(26, "Gi", "06:00", "07:30", 2),
        TreinoSlotCache(2, "Gi", "09:00", "10:30", 1),
        TreinoSlotCache(11, "Treino Extra", "16:00", "17:30", 6),
        TreinoSlotCache(4, "Gi", "17:00", "18:30", 2),
        TreinoSlotCache(3, "Gi", "20:00", "21:30", 1),
        TreinoSlotCache(1, "No-Gi", "20:00", "21:30", 3)
    )

    fun toIsoDayOfWeek(calendarDayOfWeek: Int): Int = when (calendarDayOfWeek) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        Calendar.SUNDAY -> 7
        else -> 1
    }

    /**
     * Constrói as janelas pendentes (não canceladas e não concluídas) para um horizonte de dias.
     * Se [configs] for informado, gera janelas SOMENTE para os treinos configurados e ativados pelo usuário.
     */
    fun construirJanelasPendentes(
        slots: List<TreinoSlotCache>,
        agoraMillis: Long = System.currentTimeMillis(),
        completedSlotKeys: Set<String> = emptySet(),
        diasHorizonte: Int = 7,
        configs: List<LocationTreinoConfig>? = null
    ): List<TreinoJanela> {
        val resultado = mutableListOf<TreinoJanela>()
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        if (configs != null) {
            val ativos = configs.filter { it.enabled }
            if (ativos.isEmpty()) return emptyList()

            for (offsetDia in 0..diasHorizonte) {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = agoraMillis
                    add(Calendar.DAY_OF_YEAR, offsetDia)
                }
                val dateStr = sdf.format(cal.time)
                val isoDia = toIsoDayOfWeek(cal.get(Calendar.DAY_OF_WEEK))

                for (cfg in ativos) {
                    if (!cfg.diasSemana.contains(isoDia)) continue

                    // Cruza com cache da API naquela data/horário para checar cancelamento ou realização
                    val apiSlot = slots.find {
                        it.dataTreino == dateStr && it.horarioInicio == cfg.horarioInicio
                    } ?: slots.find {
                        it.dataTreino == null && it.diaSemana == isoDia && it.horarioInicio == cfg.horarioInicio
                    }

                    if (apiSlot != null && (apiSlot.cancelled || apiSlot.jaRealizado)) continue

                    val scheduleId = apiSlot?.scheduleId ?: 0
                    val keyComId = "${scheduleId}_$dateStr"
                    val keyPorHorario = "loc_${cfg.horarioInicio}_$dateStr"
                    if (completedSlotKeys.contains(keyComId) || completedSlotKeys.contains(keyPorHorario)) continue

                    val slotSintetico = TreinoSlotCache(
                        scheduleId = scheduleId,
                        tipoTreino = cfg.titulo,
                        horarioInicio = cfg.horarioInicio,
                        horarioFim = cfg.horarioFim.ifBlank { apiSlot?.horarioFim ?: "" },
                        diaSemana = isoDia,
                        dataTreino = dateStr
                    )
                    val janela = criarJanela(slotSintetico, cal, dateStr) ?: continue
                    if (janela.validacaoFimMillis > agoraMillis) {
                        resultado.add(janela)
                    }
                }
            }
            return resultado.sortedBy { it.validacaoInicioMillis }
        }

        // Modo legado (quando configs == null)
        val baseSlots = if (slots.isEmpty()) fallbackSlots() else slots
        val fallbackList = fallbackSlots()

        for (offsetDia in 0..diasHorizonte) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = agoraMillis
                add(Calendar.DAY_OF_YEAR, offsetDia)
            }
            val dateStr = sdf.format(cal.time)
            val isoDia = toIsoDayOfWeek(cal.get(Calendar.DAY_OF_WEEK))

            val datadosDoDia = baseSlots.filter { it.dataTreino == dateStr }
            val candidatos = if (datadosDoDia.isNotEmpty()) {
                datadosDoDia
            } else {
                val templatesDoDia = baseSlots.filter { it.dataTreino == null && it.diaSemana == isoDia }
                val apiSemDataDoDia = baseSlots.filter { it.diaSemana == isoDia }
                    .distinctBy { "${it.scheduleId}_${it.horarioInicio}" }
                when {
                    templatesDoDia.isNotEmpty() -> templatesDoDia
                    apiSemDataDoDia.isNotEmpty() -> apiSemDataDoDia
                    else -> fallbackList.filter { it.diaSemana == isoDia }
                }
            }

            for (slot in candidatos) {
                if (slot.cancelled || slot.jaRealizado) continue
                val key = "${slot.scheduleId}_$dateStr"
                if (completedSlotKeys.contains(key)) continue

                val janela = criarJanela(slot, cal, dateStr) ?: continue
                if (janela.validacaoFimMillis > agoraMillis) {
                    resultado.add(janela)
                }
            }
        }

        return resultado.sortedBy { it.validacaoInicioMillis }
    }

    /**
     * Verifica se há algum treino no horário atual que já teve check-in concluído hoje.
     */
    fun existeTreinoConcluidoNoMomento(
        slots: List<TreinoSlotCache>,
        agoraMillis: Long = System.currentTimeMillis(),
        completedSlotKeys: Set<String> = emptySet(),
        configs: List<LocationTreinoConfig>? = null
    ): Boolean {
        val cal = Calendar.getInstance().apply { timeInMillis = agoraMillis }
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        val isoDia = toIsoDayOfWeek(cal.get(Calendar.DAY_OF_WEEK))

        if (configs != null) {
            return configs.filter { it.enabled && it.diasSemana.contains(isoDia) }.any { cfg ->
                val apiSlot = slots.find { it.dataTreino == dateStr && it.horarioInicio == cfg.horarioInicio }
                val scheduleId = apiSlot?.scheduleId ?: 0
                val concluido = (apiSlot?.jaRealizado == true) ||
                    completedSlotKeys.contains("${scheduleId}_$dateStr") ||
                    completedSlotKeys.contains("loc_${cfg.horarioInicio}_$dateStr")
                if (!concluido) return@any false
                val janela = criarJanela(
                    TreinoSlotCache(scheduleId, cfg.titulo, cfg.horarioInicio, cfg.horarioFim, isoDia, dateStr),
                    cal,
                    dateStr
                ) ?: return@any false
                janela.estaNaJanelaValidacao(agoraMillis)
            }
        }

        val doDia = slots.filter { it.dataTreino == dateStr || (it.dataTreino == null && it.diaSemana == isoDia) }
        return doDia.any { slot ->
            val key = "${slot.scheduleId}_$dateStr"
            val concluido = slot.jaRealizado || completedSlotKeys.contains(key)
            if (!concluido) return@any false
            val janela = criarJanela(slot, cal, dateStr) ?: return@any false
            janela.estaNaJanelaValidacao(agoraMillis)
        }
    }

    fun janelasAtivasAgora(
        janelas: List<TreinoJanela>,
        agoraMillis: Long = System.currentTimeMillis()
    ): List<TreinoJanela> = janelas.filter { it.estaNaJanelaValidacao(agoraMillis) }

    fun janelaAlvoParaCheckin(
        janelas: List<TreinoJanela>,
        agoraMillis: Long = System.currentTimeMillis()
    ): TreinoJanela? {
        val ativas = janelasAtivasAgora(janelas, agoraMillis)
        return ativas
            .filter { agoraMillis <= it.treinoFimMillis }
            .minByOrNull { it.treinoInicioMillis }
    }

    fun proximaJanela(
        janelas: List<TreinoJanela>,
        agoraMillis: Long = System.currentTimeMillis()
    ): TreinoJanela? = janelas
        .filter { it.validacaoInicioMillis > agoraMillis }
        .minByOrNull { it.validacaoInicioMillis }

    /**
     * Calcula o horário humanizado (entre 1 e 15 min após detecção),
     * garantindo que o disparo ocorra sempre dentro de [treinoInicioMillis, treinoFimMillis].
     * Retorna null se o prazo do treino já encerrou.
     */
    fun calcularHorarioHumanizado(
        agoraMillis: Long,
        treinoInicioMillis: Long,
        treinoFimMillis: Long,
        randomFactor: Double = Random.nextDouble()
    ): Long? {
        if (agoraMillis > treinoFimMillis) return null

        val base = maxOf(agoraMillis, treinoInicioMillis)
        val restante = treinoFimMillis - base

        if (restante <= MIN_DELAY_HUMANIZADO_MS) {
            return minOf(base + 5_000L, treinoFimMillis)
        }

        val maxDelay = minOf(MAX_DELAY_HUMANIZADO_MS, restante)
        val factor = randomFactor.coerceIn(0.0, 1.0)
        val delay = MIN_DELAY_HUMANIZADO_MS + ((maxDelay - MIN_DELAY_HUMANIZADO_MS) * factor).toLong()
        return minOf(base + delay, treinoFimMillis)
    }

    private fun criarJanela(slot: TreinoSlotCache, calDia: Calendar, dateStr: String): TreinoJanela? {
        val inicioParts = slot.horarioInicio.split(":")
        val iniH = inicioParts.getOrNull(0)?.toIntOrNull() ?: return null
        val iniM = inicioParts.getOrNull(1)?.toIntOrNull() ?: return null

        val calInicio = (calDia.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, iniH)
            set(Calendar.MINUTE, iniM)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val treinoInicioMillis = calInicio.timeInMillis

        val fimParts = slot.horarioFim.split(":")
        val fimH = fimParts.getOrNull(0)?.toIntOrNull()
        val fimM = fimParts.getOrNull(1)?.toIntOrNull()

        val treinoFimMillis = if (fimH != null && fimM != null) {
            val calFim = (calDia.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, fimH)
                set(Calendar.MINUTE, fimM)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (calFim.timeInMillis > treinoInicioMillis) calFim.timeInMillis
            else treinoInicioMillis + DURACAO_PADRAO_TREINO_MS
        } else {
            treinoInicioMillis + DURACAO_PADRAO_TREINO_MS
        }

        val horarioFimStr = if (slot.horarioFim.isNotBlank()) slot.horarioFim else {
            SimpleDateFormat("HH:mm", Locale.US).format(treinoFimMillis)
        }

        return TreinoJanela(
            scheduleId = slot.scheduleId,
            tipoTreino = slot.tipoTreino,
            horarioInicio = slot.horarioInicio,
            horarioFim = horarioFimStr,
            diaSemana = slot.diaSemana,
            dataTreino = dateStr,
            treinoInicioMillis = treinoInicioMillis,
            treinoFimMillis = treinoFimMillis,
            validacaoInicioMillis = treinoInicioMillis - MARGEM_VALIDACAO_MS,
            validacaoFimMillis = treinoFimMillis + MARGEM_VALIDACAO_MS
        )
    }
}
