package br.com.meucheckin.data.local

import android.content.Context
import android.content.SharedPreferences
import br.com.meucheckin.domain.model.LocationCheckin
import br.com.meucheckin.domain.model.LocationTreinoConfig
import br.com.meucheckin.domain.model.TreinoOpcao
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistência local da configuração de check-in por localização,
 * treinos monitorados, coordenação do agendamento humanizado e orçamento de GPS.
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

    // --- Treinos configurados no modo localização ---

    fun getTreinos(): List<LocationTreinoConfig> =
        get().treinos.sortedBy { it.horarioInicio }

    fun saveTreino(config: LocationTreinoConfig) {
        val current = get()
        val lista = current.treinos.toMutableList()
        val idx = lista.indexOfFirst { it.id == config.id }
        if (idx >= 0) lista[idx] = config else lista.add(config)
        save(current.copy(treinos = lista))
        markTreinosInicializados()
    }

    fun deleteTreino(id: String) {
        val current = get()
        save(current.copy(treinos = current.treinos.filter { it.id != id }))
        markTreinosInicializados()
    }

    fun toggleTreino(id: String, enabled: Boolean) {
        val current = get()
        val lista = current.treinos.map { if (it.id == id) it.copy(enabled = enabled) else it }
        save(current.copy(treinos = lista))
        markTreinosInicializados()
    }

    fun isTreinosInicializados(): Boolean =
        prefs.getBoolean("location_treinos_initialized", false)

    private fun markTreinosInicializados() {
        prefs.edit().putBoolean("location_treinos_initialized", true).apply()
    }

    /**
     * Na primeira ativação (ou migração da v2.2), pré-seleciona todos os treinos da grade.
     * Executa uma única vez; se o usuário excluir todos depois, a lista permanece vazia.
     */
    fun inicializarTreinosPadraoSeNecessario(grade: List<TreinoOpcao>): List<LocationTreinoConfig> {
        val current = get()
        if (isTreinosInicializados() || current.treinos.isNotEmpty()) {
            if (!isTreinosInicializados()) markTreinosInicializados()
            return current.treinos.sortedBy { it.horarioInicio }
        }
        val padroes = LocationTreinoConfig.agruparDaGrade(grade)
        save(current.copy(treinos = padroes))
        markTreinosInicializados()
        return padroes
    }

    // --- Coordenação do timer humanizado e confirmação de chegada ---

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

    fun isChegadaConfirmada(): Boolean = prefs.getBoolean("pending_arrival_confirmed", false)

    fun setChegadaConfirmada(confirmed: Boolean) {
        prefs.edit().putBoolean("pending_arrival_confirmed", confirmed).apply()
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
            .remove("pending_arrival_confirmed")
            .remove("pending_retry_count")
            .apply()
    }

    // --- Orçamento de leituras ativas de GPS por janela (máx 4) ---

    fun getGpsReadsInWindow(windowKey: String): Int {
        val savedKey = prefs.getString("gps_reads_window_key", null)
        return if (savedKey == windowKey) prefs.getInt("gps_reads_count", 0) else 0
    }

    fun incrementGpsReadsInWindow(windowKey: String): Int {
        val next = getGpsReadsInWindow(windowKey) + 1
        prefs.edit()
            .putString("gps_reads_window_key", windowKey)
            .putInt("gps_reads_count", next)
            .apply()
        return next
    }

    // --- Controle de slots já concluídos ---

    fun markSlotCheckedIn(slotKey: String) {
        val current = getCompletedSlotKeys().toMutableList()
        if (!current.contains(slotKey)) {
            current.add(slotKey)
        }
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

    // --- Guia informativo v2.3 ---

    fun isGuiaV23Visto(): Boolean = prefs.getBoolean("guia_v23_visto", false)

    fun setGuiaV23Visto(visto: Boolean = true) {
        prefs.edit().putBoolean("guia_v23_visto", visto).apply()
    }
}
