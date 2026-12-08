package br.com.meucheckin

import br.com.meucheckin.domain.model.AlarmWindowHelper
import br.com.meucheckin.domain.model.TrainingAlarm
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class AlarmWindowHelperTest {

    private fun calAt(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 8, hour, minute, 0) // Terça-feira (ISO = 2)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun semAlarmesAtivos_retornaFalse() {
        assertFalse(AlarmWindowHelper.existeAlarmeNaJanelaAgora(emptyList(), calAt(20, 10)))
    }

    @Test
    fun alarmeDeOutroDia_retornaFalse() {
        val alarm = TrainingAlarm(horarioTreino = "20:00", diasSemana = setOf(1, 3, 5), offsetMinutos = 10, enabled = true)
        assertFalse(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(20, 10)))
    }

    @Test
    fun alarmeDeHoje_foraDaJanela_retornaFalse() {
        val alarm = TrainingAlarm(horarioTreino = "20:00", diasSemana = setOf(2), offsetMinutos = 10, enabled = true)
        // Alvo é 20:10; janela vai de 20:05 a 20:40
        assertFalse(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(10, 0)))
        assertFalse(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(20, 4)))
        assertFalse(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(20, 41)))
    }

    @Test
    fun alarmeDeHoje_dentroDaJanela_retornaTrue() {
        val alarm = TrainingAlarm(horarioTreino = "20:00", diasSemana = setOf(2), offsetMinutos = 10, enabled = true)
        assertTrue(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(20, 5)))
        assertTrue(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(20, 10)))
        assertTrue(AlarmWindowHelper.existeAlarmeNaJanelaAgora(listOf(alarm), calAt(20, 40)))
    }
}
