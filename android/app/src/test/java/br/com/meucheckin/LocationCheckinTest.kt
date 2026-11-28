package br.com.meucheckin

import br.com.meucheckin.domain.model.LocationCheckin
import org.junit.Assert.*
import org.junit.Test

class LocationCheckinTest {

    @Test
    fun defaultLocationCheckin_hasCorrectCoordinatesAndName() {
        val loc = LocationCheckin.padrao()
        assertEquals("CT Pablo Forlan BJJ", loc.nome)
        assertEquals(-7.0233312, loc.latitude, 0.000001)
        assertEquals(-37.2846139, loc.longitude, 0.000001)
        assertEquals(200, loc.raioMetros)
        assertFalse(loc.enabled)
    }

    @Test
    fun serialization_and_deserialization_preservesData() {
        val original = LocationCheckin(
            id = "test-id",
            nome = "CT Pablo Forlan BJJ",
            latitude = -7.0233312,
            longitude = -37.2846139,
            raioMetros = 200,
            enabled = true
        )

        val json = original.toJson()
        val restored = LocationCheckin.fromJson(json)

        assertEquals(original.id, restored.id)
        assertEquals(original.nome, restored.nome)
        assertEquals(original.latitude, restored.latitude, 0.000001)
        assertEquals(original.longitude, restored.longitude, 0.000001)
        assertEquals(original.raioMetros, restored.raioMetros)
        assertEquals(original.enabled, restored.enabled)
    }
}
