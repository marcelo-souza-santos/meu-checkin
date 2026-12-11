package br.com.meucheckin.domain.model

import java.util.Calendar

/**
 * Helper puro para verificar se há algum alarme por horário dentro da janela ativa agora.
 * Evita que o CheckinWorker acorde a API fora dos horários configurados pelo usuário.
 */
object AlarmWindowHelper {
    private const val ANTECEDENCIA_MS = 5 * 60_000L
    private const val TOLERANCIA_POS_MS = 30 * 60_000L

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

    fun existeAlarmeNaJanelaAgora(
        alarmesAtivos: List<TrainingAlarm>,
        agoraMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (alarmesAtivos.isEmpty()) return false

        val calAgora = Calendar.getInstance().apply { timeInMillis = agoraMillis }
        val hojeIso = toIsoDayOfWeek(calAgora.get(Calendar.DAY_OF_WEEK))

        for (alarme in alarmesAtivos) {
            if (!alarme.enabled || !alarme.diasSemana.contains(hojeIso)) continue
            val partes = alarme.horarioTreino.split(":")
            val hora = partes.getOrNull(0)?.toIntOrNull() ?: continue
            val minuto = partes.getOrNull(1)?.toIntOrNull() ?: continue

            val calAlvo = (calAgora.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, hora)
                set(Calendar.MINUTE, minuto + alarme.offsetMinutos)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val alvoMillis = calAlvo.timeInMillis
            if (agoraMillis in (alvoMillis - ANTECEDENCIA_MS)..(alvoMillis + TOLERANCIA_POS_MS)) {
                return true
            }
        }
        return false
    }
}
