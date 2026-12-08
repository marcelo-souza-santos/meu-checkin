package br.com.meucheckin

import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.domain.model.LocationCheckin
import br.com.meucheckin.domain.model.LocationTreinoConfig
import br.com.meucheckin.domain.model.TreinoOpcao
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocationTreinoConfigTest {

    @Test
    fun retrocompatibilidade_jsonSemCampoTreinos_retornaListaVazia() {
        val jsonV22 = JSONObject("""
        {
            "id": "loc-v22",
            "nome": "CT Pablo Forlan BJJ",
            "latitude": -7.0233312,
            "longitude": -37.2846139,
            "raioMetros": 200,
            "enabled": true
        }
        """.trimIndent())

        val parsed = LocationCheckin.fromJson(jsonV22)
        assertTrue(parsed.enabled)
        assertTrue(parsed.treinos.isEmpty())
    }

    @Test
    fun serializacao_preservaTreinosConfigurados() {
        val cfg = LocationTreinoConfig(
            id = "cfg-1",
            titulo = "Gi",
            horarioInicio = "20:00",
            horarioFim = "21:30",
            diasSemana = setOf(1, 3, 5),
            enabled = true
        )
        val original = LocationCheckin(enabled = true, treinos = listOf(cfg))
        val restored = LocationCheckin.fromJson(original.toJson())

        assertEquals(1, restored.treinos.size)
        assertEquals("cfg-1", restored.treinos[0].id)
        assertEquals("20:00", restored.treinos[0].horarioInicio)
        assertEquals(setOf(1, 3, 5), restored.treinos[0].diasSemana)
    }

    @Test
    fun inicializarTreinosPadrao_preSelecionaTodosAgrupados_eNaoRecriaAposExclusao() {
        val store = LocationCheckinStore(FakeSharedPreferences())
        val grade = listOf(
            TreinoOpcao(3, "Gi", "20:00", "21:30", 1),
            TreinoOpcao(3, "Gi", "20:00", "21:30", 3),
            TreinoOpcao(3, "Gi", "20:00", "21:30", 5),
            TreinoOpcao(2, "Gi", "09:00", "10:30", 1)
        )

        val inicializados = store.inicializarTreinosPadraoSeNecessario(grade)
        assertEquals(2, inicializados.size)
        assertEquals("09:00", inicializados[0].horarioInicio)
        assertEquals("20:00", inicializados[1].horarioInicio)
        assertEquals(setOf(1, 3, 5), inicializados[1].diasSemana)
        assertTrue(inicializados.all { it.enabled })

        // Usuário exclui todos manualmente
        inicializados.forEach { store.deleteTreino(it.id) }
        assertTrue(store.getTreinos().isEmpty())

        // Não deve recriar automaticamente
        val segundaChamada = store.inicializarTreinosPadraoSeNecessario(grade)
        assertTrue(segundaChamada.isEmpty())
    }

    @Test
    fun gpsBudget_limitaPorJanelaEResetaAoTrocarDeJanela() {
        val store = LocationCheckinStore(FakeSharedPreferences())
        assertEquals(0, store.getGpsReadsInWindow("2026-12-08_20:00"))
        assertEquals(1, store.incrementGpsReadsInWindow("2026-12-08_20:00"))
        assertEquals(2, store.incrementGpsReadsInWindow("2026-12-08_20:00"))
        assertEquals(3, store.incrementGpsReadsInWindow("2026-12-08_20:00"))
        assertEquals(4, store.incrementGpsReadsInWindow("2026-12-08_20:00"))
        assertEquals(4, store.getGpsReadsInWindow("2026-12-08_20:00"))

        // Nova janela zera o contador
        assertEquals(0, store.getGpsReadsInWindow("2026-12-09_20:00"))
        assertEquals(1, store.incrementGpsReadsInWindow("2026-12-09_20:00"))
    }

    @Test
    fun chegadaConfirmada_eFlagGuiaV23_funcionamCorretamente() {
        val store = LocationCheckinStore(FakeSharedPreferences())
        assertFalse(store.isChegadaConfirmada())
        store.setChegadaConfirmada(true)
        assertTrue(store.isChegadaConfirmada())
        store.clearPendingCheckin()
        assertFalse(store.isChegadaConfirmada())

        assertFalse(store.isGuiaV23Visto())
        store.setGuiaV23Visto(true)
        assertTrue(store.isGuiaV23Visto())
    }
}
