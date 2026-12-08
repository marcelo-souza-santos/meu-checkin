package br.com.meucheckin.domain.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Configuração de check-in automático por localização (geofence).
 * Coordenadas exatas da academia CT Pablo Forlan BJJ:
 * -7.0233312, -37.2846139
 * Raio de 200 metros para garantir detecção confiável dentro do galpão/tatame.
 */
data class LocationCheckin(
    val id: String = UUID.randomUUID().toString(),
    val nome: String = "CT Pablo Forlan BJJ",
    val latitude: Double = -7.0233312,
    val longitude: Double = -37.2846139,
    val raioMetros: Int = 200,
    val enabled: Boolean = false,
    val treinos: List<LocationTreinoConfig> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("nome", nome)
        put("latitude", latitude)
        put("longitude", longitude)
        put("raioMetros", raioMetros)
        put("enabled", enabled)
        put("treinos", JSONArray().apply { treinos.forEach { put(it.toJson()) } })
    }

    companion object {
        /** Instância padrão com coordenadas exatas da academia */
        fun padrao() = LocationCheckin()

        fun fromJson(json: JSONObject): LocationCheckin {
            val treinosList = mutableListOf<LocationTreinoConfig>()
            val arr = json.optJSONArray("treinos")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { treinosList.add(LocationTreinoConfig.fromJson(it)) }
                }
            }
            return LocationCheckin(
                id = json.optString("id", UUID.randomUUID().toString()),
                nome = json.optString("nome", "CT Pablo Forlan BJJ"),
                latitude = json.optDouble("latitude", -7.0233312),
                longitude = json.optDouble("longitude", -37.2846139),
                raioMetros = json.optInt("raioMetros", 200),
                enabled = json.optBoolean("enabled", false),
                treinos = treinosList
            )
        }
    }
}
