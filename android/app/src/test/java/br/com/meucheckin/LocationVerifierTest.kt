package br.com.meucheckin

import br.com.meucheckin.automation.LocationVerifier
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import kotlin.math.*

class LocationVerifierTest {

    private fun calAt(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 11, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun localizacaoConfiavel_rejeitaCacheAntigoEImprecisao() {
        val agora = calAt(20, 0)
        assertFalse(LocationVerifier.localizacaoConfiavel(agora - 10 * 60_000L, 20f, agora))
        assertFalse(LocationVerifier.localizacaoConfiavel(agora - 15_000L, 250f, agora))
        assertFalse(LocationVerifier.localizacaoConfiavel(0L, 15f, agora))
        assertTrue(LocationVerifier.localizacaoConfiavel(agora - 30_000L, 25f, agora))
    }

    @Test
    fun calculoRaioAcademia_diferenciaDentroEForaDe200Metros() {
        fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return r * 2 * atan2(sqrt(a), sqrt(1 - a))
        }

        val dentro = dist(LocationVerifier.ACADEMIA_LAT, LocationVerifier.ACADEMIA_LNG, -7.0235, -37.2842)
        val fora = dist(LocationVerifier.ACADEMIA_LAT, LocationVerifier.ACADEMIA_LNG, -7.0250, -37.2710)

        assertTrue(dentro <= LocationVerifier.RAIO_METROS)
        assertTrue(fora > LocationVerifier.RAIO_METROS)
    }
}
