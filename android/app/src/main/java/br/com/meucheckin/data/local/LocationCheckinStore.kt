package br.com.meucheckin.data.local

import android.content.Context
import android.content.SharedPreferences
import br.com.meucheckin.domain.model.LocationCheckin
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistência local da configuração de check-in por localização e
 * coordenação do agendamento humanizado / slots já concluídos.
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
        if (!enabled) {
            clearPendingCheckin()
        }
    }

    // --- Coordenação do timer humanizado ---

    fun getPendingCheckinTargetTime(): Long = prefs.getLong("pending_checkin_target_time", 0L)

    fun getPendingCheckinSlotKey(): String? = prefs.getString("pending_checkin_slot_key", null)

    fun setPendingCheckin(targetTimeMillis: Long, slotKey: String) {
        prefs.edit()
            .putLong("pending_checkin_target_time", targetTimeMillis)
            .putString("pending_checkin_slot_key", slotKey)
            .apply()
    }

    fun isDwellConfirmed(): Boolean = prefs.getBoolean("pending_dwell_confirmed", false)

    fun setDwellConfirmed(confirmed: Boolean) {
        prefs.edit().putBoolean("pending_dwell_confirmed", confirmed).apply()
    }

    fun getRetryCount(): Int = prefs.getInt("pending_retry_count", 0)

    fun setRetryCount(count: Int) {
        prefs.edit().putInt("pending_retry_count", count).apply()
    }

    fun clearPendingCheckin() {
        prefs.edit()
            .remove("pending_checkin_target_time")
            .remove("pending_checkin_slot_key")
            .remove("pending_dwell_confirmed")
            .remove("pending_retry_count")
            .apply()
    }

    // --- Controle de slots já concluídos ---

    fun markSlotCheckedIn(slotKey: String) {
        val current = getCompletedSlotKeys().toMutableList()
        if (!current.contains(slotKey)) {
            current.add(slotKey)
        }
        // Mantém no máximo os últimos 30 registros para evitar crescimento infinito
        val trimmed = if (current.size > 30) current.takeLast(30) else current
        val arr = JSONArray(trimmed)
        prefs.edit().putString("completed_slot_keys", arr.toString()).apply()
    }

    fun getCompletedSlotKeys(): Set<String> {
        val raw = prefs.getString("completed_slot_keys", null) ?: return emptySet()
        return try {
            val arr = JSONArray(raw)
            val set = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                set.add(arr.getString(i))
            }
            set
        } catch (_: Exception) {
            emptySet()
        }
    }
}
