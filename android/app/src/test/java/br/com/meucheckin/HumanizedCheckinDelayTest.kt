package br.com.meucheckin

import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.domain.model.TreinoJanelaHelper
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class HumanizedCheckinDelayTest {

    private fun timeAt(hour: Int, minute: Int): Long {
        return Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun chegadaNaPreJanela_19h48_agendaSempreDentroDoHorarioDoTreino_20h00_a_20h15() {
        val inicioTreino = timeAt(20, 0)
        val fimTreino = timeAt(22, 0)
        val deteccaoCedo = timeAt(19, 48) // Dentro dos 15 min antes

        val alvoMin = TreinoJanelaHelper.calcularHorarioHumanizado(deteccaoCedo, inicioTreino, fimTreino, randomFactor = 0.0)
        val alvoMeio = TreinoJanelaHelper.calcularHorarioHumanizado(deteccaoCedo, inicioTreino, fimTreino, randomFactor = 0.5)
        val alvoMax = TreinoJanelaHelper.calcularHorarioHumanizado(deteccaoCedo, inicioTreino, fimTreino, randomFactor = 1.0)

        assertNotNull(alvoMin)
        assertNotNull(alvoMeio)
        assertNotNull(alvoMax)

        // Nunca antes do início do treino (20:00)
        assertEquals(timeAt(20, 1), alvoMin)
        assertEquals(timeAt(20, 8), alvoMeio)
        assertEquals(timeAt(20, 15), alvoMax)
    }

    @Test
    fun chegadaDuranteTreino_20h05_variaEntre1e15MinutosAposDeteccao() {
        val inicioTreino = timeAt(20, 0)
        val fimTreino = timeAt(22, 0)
        val deteccao = timeAt(20, 5)

        val alvoMin = TreinoJanelaHelper.calcularHorarioHumanizado(deteccao, inicioTreino, fimTreino, randomFactor = 0.0)
        val alvoMax = TreinoJanelaHelper.calcularHorarioHumanizado(deteccao, inicioTreino, fimTreino, randomFactor = 1.0)

        assertEquals(timeAt(20, 6), alvoMin)
        assertEquals(timeAt(20, 20), alvoMax)
    }

    @Test
    fun chegadaPertoDoFim_21h54_respeitaTetoDoTreino_22h00() {
        val inicioTreino = timeAt(20, 0)
        val fimTreino = timeAt(22, 0)
        val deteccao = timeAt(21, 54)

        val alvoMax = TreinoJanelaHelper.calcularHorarioHumanizado(deteccao, inicioTreino, fimTreino, randomFactor = 1.0)
        assertEquals(fimTreino, alvoMax)
    }

    @Test
    fun deteccaoNaCaudaPosTreino_22h05_retornaNullPoisPrazoEncerrou() {
        val inicioTreino = timeAt(20, 0)
        val fimTreino = timeAt(22, 0)
        val deteccaoPosTreino = timeAt(22, 5) // Dentro da janela de validação (até 22:15), mas fora do prazo do treino

        val alvo = TreinoJanelaHelper.calcularHorarioHumanizado(deteccaoPosTreino, inicioTreino, fimTreino, randomFactor = 0.5)
        assertNull("Não deve agendar check-in após o término do treino", alvo)
    }

    @Test
    fun locationStore_gerenciaPendenciasRetentativasESlotsConcluidos() {
        val store = LocationCheckinStore(FakeSharedPreferences())
        val target = timeAt(20, 7)

        store.setPendingCheckin(target, "3_2026-12-01")
        store.setDwellConfirmed(true)
        store.setRetryCount(2)

        assertEquals(target, store.getPendingCheckinTargetTime())
        assertEquals("3_2026-12-01", store.getPendingCheckinSlotKey())
        assertTrue(store.isDwellConfirmed())
        assertEquals(2, store.getRetryCount())

        store.markSlotCheckedIn("3_2026-12-01")
        assertTrue(store.getCompletedSlotKeys().contains("3_2026-12-01"))

        store.clearPendingCheckin()
        assertEquals(0L, store.getPendingCheckinTargetTime())
        assertNull(store.getPendingCheckinSlotKey())
        assertFalse(store.isDwellConfirmed())
        assertEquals(0, store.getRetryCount())
        // Slot concluído permanece salvo após limpar pendência
        assertTrue(store.getCompletedSlotKeys().contains("3_2026-12-01"))
    }
}
