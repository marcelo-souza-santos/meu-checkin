package br.com.meucheckin.data.local

import android.content.Context
import android.content.SharedPreferences
import br.com.meucheckin.domain.model.LocationCheckin
import org.json.JSONObject

/**
 * Persistência local da configuração de check-in por localização.
 * Realiza auto-migração das coordenadas anteriores e garante raio mínimo de 200 metros.
 */
class LocationCheckinStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences("location_checkin_prefs", Context.MODE_PRIVATE)
    )

    fun get(): LocationCheckin {
        val raw = prefs.getString("location_checkin", null)
            ?: return LocationCheckin.padrao()
        return try {
            val loaded = LocationCheckin.fromJson(JSONObject(raw))
            // Atualiza automaticamente caso o usuário estivesse com as coordenadas antigas ou raio < 200m
            if (loaded.latitude == -7.0232313 || loaded.raioMetros < 200) {
                loaded.copy(
                    latitude = -7.0233312,
                    longitude = -37.2846139,
                    raioMetros = 200
                ).also { save(it) }
            } else {
                loaded
            }
        } catch (_: Exception) {
            LocationCheckin.padrao()
        }
    }

    fun save(checkin: LocationCheckin) {
        prefs.edit().putString("location_checkin", checkin.toJson().toString()).apply()
    }

    fun isEnabled(): Boolean = get().enabled

    fun setEnabled(enabled: Boolean) {
        save(get().copy(enabled = enabled))
    }
}
