package br.com.meucheckin

import br.com.meucheckin.automation.CheckinElegibilidade
import br.com.meucheckin.automation.CheckinManager
import br.com.meucheckin.data.ApiClient
import br.com.meucheckin.data.local.CheckinLogStore
import br.com.meucheckin.data.local.LocationCheckinStore
import br.com.meucheckin.data.local.TrainingAlarmStore
import br.com.meucheckin.domain.model.LocationCheckin
import br.com.meucheckin.domain.model.TrainingAlarm
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.*

class LocationCheckinScenariosTest {

    private lateinit var server: MockWebServer
    private lateinit var sessionStore: FakeStore
    private lateinit var api: ApiClient
    private lateinit var alarmStore: TrainingAlarmStore
    private lateinit var logStore: CheckinLogStore
    private lateinit var locationStore: LocationCheckinStore
    private lateinit var fakePrefs: FakeSharedPreferences

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        sessionStore = FakeStore().apply {
            accessToken = "valid_token"
            email = "marcelo@test.com"
            password = "test_password"
        }
        api = ApiClient(sessionStore, server.url("/").toString().trimEnd('/'))
        fakePrefs = FakeSharedPreferences()
        alarmStore = TrainingAlarmStore(fakePrefs)
        logStore = CheckinLogStore(fakePrefs)
        locationStore = LocationCheckinStore(fakePrefs)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun mockSlot(
        scheduleId: Int = 11,
        dataTreino: String = "2026-11-28",
        diaSemana: Int = 6, // Sábado
        horarioInicio: String = "16:00",
        tipoTreino: String = "Treino extra",
        canCheckin: Boolean = true,
        checkin: String? = null,
        cancelled: Boolean = false,
        status: String = "disponivel"
    ): JSONObject {
        return JSONObject().apply {
            put("schedule_id", scheduleId)
            put("data_treino", dataTreino)
            put("dia_semana", diaSemana)
            put("horario_inicio", horarioInicio)
            put("tipo_treino", tipoTreino)
            put("can_checkin", canCheckin)
            if (checkin != null) put("checkin", JSONObject("""{"id":"$checkin"}""")) else put("checkin", JSONObject.NULL)
            put("cancelled", cancelled)
            put("status", status)
        }
    }

    @Test
    fun cenario1_usuarioChegaNaAcademia_treinoExtraDisponivel_fazCheckinMesmoSemAlarmesConfigurados() {
        // Usuário chega no treino de Sábado 16:00 (Treino extra) e NÃO possui alarmes de horário configurados
        val slot = mockSlot(
            scheduleId = 11,
            dataTreino = "2026-11-28",
            diaSemana = 6,
            horarioInicio = "16:00",
            tipoTreino = "Treino extra",
            canCheckin = true
        )
        val alarmesVazios = emptyList<TrainingAlarm>()

        // No modo por localização, forcarSeHouverTreino = true
        val result = CheckinManager.avaliarElegibilidade(slot, alarmesVazios, forcarSeHouverTreino = true)

        assertTrue("Deveria estar pronto para check-in no modo por localização", result is CheckinElegibilidade.ProntoParaCheckin)
        val pronto = result as CheckinElegibilidade.ProntoParaCheckin
        assertEquals(11, pronto.scheduleId)
        assertEquals("2026-11-28", pronto.dataTreino)
        assertTrue(pronto.desc.contains("Treino extra 16:00"))
    }

    @Test
    fun cenario2_usuarioChegaNaAcademia_treinoJaFeito_retornaJaRealizadoEvitandoDuplicidade() {
        // Usuário já realizou check-in para o treino de sábado
        val slot = mockSlot(
            scheduleId = 11,
            dataTreino = "2026-11-28",
            checkin = "chk-already-done",
            status = "realizado"
        )
        val result = CheckinManager.avaliarElegibilidade(slot, emptyList(), forcarSeHouverTreino = true)

        assertTrue(result is CheckinElegibilidade.JaRealizado)
        val jaFeito = result as CheckinElegibilidade.JaRealizado
        assertTrue(jaFeito.mensagem.contains("já foi realizado"))
    }

    @Test
    fun cenario3_usuarioChegaNaAcademia_janelaFechada_retornaJanelaFechadaSemFalhar() {
        // Usuário chega mas a API ainda não abriu a janela do treino (can_checkin = false)
        val slot = mockSlot(
            scheduleId = 11,
            canCheckin = false
        )
        val result = CheckinManager.avaliarElegibilidade(slot, emptyList(), forcarSeHouverTreino = true)

        assertTrue(result is CheckinElegibilidade.JanelaFechada)
        val fechada = result as CheckinElegibilidade.JanelaFechada
        assertTrue(fechada.motivo.contains("janela de check-in não está aberta"))
    }

    @Test
    fun cenario4_usuarioChegaNaAcademia_treinoCancelado_retornaCancelado() {
        val slot = mockSlot(
            scheduleId = 11,
            cancelled = true
        )
        val result = CheckinManager.avaliarElegibilidade(slot, emptyList(), forcarSeHouverTreino = true)

        assertTrue(result is CheckinElegibilidade.Cancelado)
        val cancelado = result as CheckinElegibilidade.Cancelado
        assertTrue(cancelado.motivo.contains("foi cancelado"))
    }

    @Test
    fun cenario5_migracaoAutomaticaCoordenadasERaio200m() {
        // Simula preferência salva na v2.0 com coordenadas antigas e raio de 100m
        val oldJson = JSONObject().apply {
            put("id", "loc-old-id")
            put("nome", "CT Pablo Forlan BJJ")
            put("latitude", -7.0232313)
            put("longitude", -37.2846315)
            put("raioMetros", 100)
            put("enabled", true)
        }
        fakePrefs.edit().putString("location_checkin", oldJson.toString()).apply()

        // Ao ler com o LocationCheckinStore da v2.1, deve auto-migrar
        val migrated = locationStore.get()
        assertEquals(-7.0233312, migrated.latitude, 0.000001)
        assertEquals(-37.2846139, migrated.longitude, 0.000001)
        assertEquals(200, migrated.raioMetros)
        assertTrue(migrated.enabled)
    }

    @Test
    fun cenario6_calculoDistancia_validandoRaioDe200Metros() {
        val academiaLat = -7.0233312
        val academiaLng = -37.2846139
        val raioMaximo = 200.0

        fun calcularDistanciaMetros(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0 // Raio da Terra em metros
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return r * c
        }

        // 1. Ponto no centro exato da academia
        val distCentro = calcularDistanciaMetros(academiaLat, academiaLng, academiaLat, academiaLng)
        assertEquals(0.0, distCentro, 0.1)
        assertTrue(distCentro <= raioMaximo)

        // 2. Ponto na esquina da mesma rua (~60 metros de distância)
        val esquinaLat = -7.0235000
        val esquinaLng = -37.2842000
        val distEsquina = calcularDistanciaMetros(academiaLat, academiaLng, esquinaLat, esquinaLng)
        assertTrue("Esquina deve estar dentro do raio de 200m (dist: $distEsquina)", distEsquina <= raioMaximo)

        // 3. Ponto distante no centro de Patos (~1.5 km de distância)
        val centroPatosLat = -7.0250000
        val centroPatosLng = -37.2710000
        val distCentroPatos = calcularDistanciaMetros(academiaLat, academiaLng, centroPatosLat, centroPatosLng)
        assertTrue("Centro da cidade deve estar fora do raio de 200m (dist: $distCentroPatos)", distCentroPatos > raioMaximo)
    }

    @Test
    fun cenario7_tentarCheckinPorLocalizacao_fluxoCompletoComApiMockada() {
        // Mock do painel retornando o Treino extra disponível
        val painelResponse = """
        {
            "main": {
                "slot": {
                    "schedule_id": 11,
                    "tipo_treino": "Treino extra",
                    "horario_inicio": "16:00",
                    "horario_fim": "17:30",
                    "data_treino": "2026-11-28",
                    "dia_semana": 6,
                    "can_checkin": true,
                    "status": "disponivel",
                    "cancelled": false,
                    "checkin": null
                }
            },
            "upcoming": []
        }
        """.trimIndent()

        // Mock da resposta de sucesso do POST checkin
        val postCheckinResponse = """
        {
            "message": "Check-in realizado com sucesso!",
            "upcoming": [
                {
                    "schedule_id": 11,
                    "status": "realizado",
                    "checkin": { "id": "chk-novo-11" }
                }
            ],
            "history": []
        }
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(painelResponse))
        server.enqueue(MockResponse().setResponseCode(200).setBody(postCheckinResponse))

        // Sem alarmes configurados, forcarSeHouverTreino = true
        val painel = api.get("/api/checkins-treino")
        val todosSlots = CheckinManager.extrairTodosSlots(painel)
        assertEquals(1, todosSlots.size)

        val elegibilidade = CheckinManager.avaliarElegibilidade(todosSlots[0], emptyList(), forcarSeHouverTreino = true)
        assertTrue(elegibilidade is CheckinElegibilidade.ProntoParaCheckin)

        val pronto = elegibilidade as CheckinElegibilidade.ProntoParaCheckin
        val body = JSONObject().apply {
            put("schedule_id", pronto.scheduleId)
            put("data_treino", pronto.dataTreino)
        }

        val (statusCode, responseBody) = api.postAuthenticated("/api/checkins-treino", body)
        assertEquals(200, statusCode)
        assertTrue(CheckinManager.verificarConfirmacao(responseBody, 11))

        // Grava no log store
        logStore.addLog(11, pronto.desc, true, "Check-in automático realizado com sucesso!")
        val logs = logStore.getLogs()
        assertEquals(1, logs.size)
        assertTrue(logs[0].sucesso)
        assertEquals(11, logs[0].scheduleId)
    }
}
