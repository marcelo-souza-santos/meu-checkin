package br.com.meucheckin

import br.com.meucheckin.data.local.TreinoScheduleStore
import br.com.meucheckin.domain.model.LocationTreinoConfig
import br.com.meucheckin.domain.model.TreinoJanelaHelper
import br.com.meucheckin.domain.model.TreinoSlotCache
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class TreinoJanelaTest {

    private fun calAt(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun janelaValidacao_exatamente15MinAntesEDepoisDoTreino() {
        // Terça-feira, 01/12/2026: treino 20:00 às 22:00
        val slots = listOf(
            TreinoSlotCache(
                scheduleId = 10,
                tipoTreino = "Gi",
                horarioInicio = "20:00",
                horarioFim = "22:00",
                diaSemana = 2,
                dataTreino = "2026-12-01"
            )
        )

        val antesDaJanela = calAt(2026, Calendar.DECEMBER, 1, 19, 44, 59)
        val inicioExatoJanela = calAt(2026, Calendar.DECEMBER, 1, 19, 45, 0)
        val duranteTreino = calAt(2026, Calendar.DECEMBER, 1, 21, 0, 0)
        val fimExatoJanela = calAt(2026, Calendar.DECEMBER, 1, 22, 15, 0)
        val aposJanela = calAt(2026, Calendar.DECEMBER, 1, 22, 15, 1)

        val janelas = TreinoJanelaHelper.construirJanelasPendentes(slots, antesDaJanela)
        assertTrue(janelas.isNotEmpty())
        val j = janelas.first()

        assertFalse("19:44:59 deve estar fora da janela", j.estaNaJanelaValidacao(antesDaJanela))
        assertTrue("19:45:00 deve abrir a janela", j.estaNaJanelaValidacao(inicioExatoJanela))
        assertTrue("21:00:00 deve estar dentro da janela", j.estaNaJanelaValidacao(duranteTreino))
        assertTrue("22:15:00 deve ainda estar na janela", j.estaNaJanelaValidacao(fimExatoJanela))
        assertFalse("22:15:01 deve fechar a janela", j.estaNaJanelaValidacao(aposJanela))

        // Prazo estrito do check-in: 20:00 às 22:00
        assertFalse("19:45 não está no prazo de check-in do treino", j.estaNoPrazoDoTreino(inicioExatoJanela))
        assertTrue("21:00 está no prazo do treino", j.estaNoPrazoDoTreino(duranteTreino))
        assertFalse("22:10 já passou do prazo do treino", j.estaNoPrazoDoTreino(calAt(2026, Calendar.DECEMBER, 1, 22, 10, 0)))
    }

    @Test
    fun treinoConcluidoOuCancelado_naoMantemJanelaPendente() {
        val agora = calAt(2026, Calendar.DECEMBER, 1, 20, 10)
        val slots = listOf(
            TreinoSlotCache(10, "Gi", "20:00", "22:00", 2, "2026-12-01", cancelled = false, jaRealizado = true),
            TreinoSlotCache(11, "No-Gi", "21:00", "22:00", 2, "2026-12-01", cancelled = true, jaRealizado = false)
        )

        val janelas = TreinoJanelaHelper.construirJanelasPendentes(slots, agora)
        val ativas = TreinoJanelaHelper.janelasAtivasAgora(janelas, agora)
        assertTrue("Treinos concluídos ou cancelados não devem manter validação ativa", ativas.isEmpty())
        assertTrue(TreinoJanelaHelper.existeTreinoConcluidoNoMomento(slots, agora))
    }

    @Test
    fun completedSlotKeys_desligaMonitoramentoDaJanelaAtual() {
        val agora = calAt(2026, Calendar.DECEMBER, 1, 20, 10)
        val slots = listOf(
            TreinoSlotCache(10, "Gi", "20:00", "22:00", 2, "2026-12-01")
        )

        // Sem conclusão local: ativa
        val antes = TreinoJanelaHelper.construirJanelasPendentes(slots, agora, emptySet())
        assertEquals(1, TreinoJanelaHelper.janelasAtivasAgora(antes, agora).size)

        // Após marcar como concluído localmente: desliga imediatamente
        val depois = TreinoJanelaHelper.construirJanelasPendentes(slots, agora, setOf("10_2026-12-01"))
        assertTrue(TreinoJanelaHelper.janelasAtivasAgora(depois, agora).isEmpty())
        assertTrue(TreinoJanelaHelper.existeTreinoConcluidoNoMomento(slots, agora, setOf("10_2026-12-01")))
    }

    @Test
    fun proximaJanela_identificaCorretamenteProximoHorarioDoDia() {
        val agora = calAt(2026, Calendar.DECEMBER, 1, 14, 0)
        val slots = listOf(
            TreinoSlotCache(4, "Gi", "17:00", "18:30", 2, "2026-12-01"),
            TreinoSlotCache(10, "Gi", "20:00", "22:00", 2, "2026-12-01")
        )

        val janelas = TreinoJanelaHelper.construirJanelasPendentes(slots, agora)
        assertTrue(TreinoJanelaHelper.janelasAtivasAgora(janelas, agora).isEmpty())

        val proxima = TreinoJanelaHelper.proximaJanela(janelas, agora)
        assertNotNull(proxima)
        assertEquals("17:00", proxima?.horarioInicio)
        assertEquals(calAt(2026, Calendar.DECEMBER, 1, 16, 45), proxima?.validacaoInicioMillis)
    }

    @Test
    fun scheduleStore_salvaECarregaDoPainelApi() {
        val store = TreinoScheduleStore(FakeSharedPreferences())
        assertTrue(store.needsSync())

        val painel = JSONObject("""
        {
            "main": {
                "slot": {
                    "schedule_id": 3,
                    "tipo_treino": "Gi",
                    "horario_inicio": "20:00",
                    "horario_fim": "22:00",
                    "data_treino": "2026-12-01",
                    "dia_semana": 2,
                    "cancelled": false,
                    "checkin": null
                }
            },
            "upcoming": [
                {
                    "schedule_id": 4,
                    "tipo_treino": "Gi",
                    "horario_inicio": "17:00",
                    "horario_fim": "18:30",
                    "data_treino": "2026-12-02",
                    "dia_semana": 3,
                    "cancelled": false,
                    "status": "realizado"
                }
            ]
        }
        """.trimIndent())

        val agora = calAt(2026, Calendar.DECEMBER, 1, 10, 0)
        store.saveFromPainel(painel, agora)

        assertFalse(store.needsSync(agora + 60_000L))
        assertTrue(store.needsSync(agora + 5 * 60 * 60_000L))

        val loaded = store.getSlots()
        assertEquals(2, loaded.size)
        assertEquals("20:00", loaded[0].horarioInicio)
        assertEquals("22:00", loaded[0].horarioFim)
        assertFalse(loaded[0].jaRealizado)
        assertTrue(loaded[1].jaRealizado)
    }

    @Test
    fun construirJanelas_comConfigs_respeitaTreinosEDiasSelecionados() {
        val agora = calAt(2026, Calendar.DECEMBER, 8, 19, 50) // Terça (diaSemana=2)
        val configs = listOf(
            LocationTreinoConfig(id = "1", titulo = "Gi", horarioInicio = "20:00", horarioFim = "22:00", diasSemana = setOf(2), enabled = true),
            LocationTreinoConfig(id = "2", titulo = "Manhã", horarioInicio = "09:00", horarioFim = "10:30", diasSemana = setOf(2), enabled = false),
            LocationTreinoConfig(id = "3", titulo = "Extra", horarioInicio = "16:00", horarioFim = "17:30", diasSemana = setOf(6), enabled = true)
        )

        val janelas = TreinoJanelaHelper.construirJanelasPendentes(emptyList(), agora, configs = configs)
        val ativas = TreinoJanelaHelper.janelasAtivasAgora(janelas, agora)
        assertEquals(1, ativas.size)
        assertEquals("20:00", ativas[0].horarioInicio)

        // Lista vazia ou tudo desligado -> zero janelas
        assertTrue(TreinoJanelaHelper.construirJanelasPendentes(emptyList(), agora, configs = emptyList()).isEmpty())
    }

    @Test
    fun localizacaoConfiavel_rejeitaCacheAntigoEImprecisao() {
        val agora = calAt(2026, Calendar.DECEMBER, 8, 20, 0)
        // Fix de 10 min atrás -> inválido
        assertFalse(TreinoJanelaHelper.localizacaoConfiavel(agora - 10 * 60_000L, 20f, agora))
        // Precisão de 300m -> inválido
        assertFalse(TreinoJanelaHelper.localizacaoConfiavel(agora - 15_000L, 300f, agora))
        // Fix de 30s atrás e precisão de 25m -> válido
        assertTrue(TreinoJanelaHelper.localizacaoConfiavel(agora - 30_000L, 25f, agora))
    }
}
