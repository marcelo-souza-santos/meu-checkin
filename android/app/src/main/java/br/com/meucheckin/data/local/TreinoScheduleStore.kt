package br.com.meucheckin.data.local

import android.content.Context
import android.content.SharedPreferences
import br.com.meucheckin.domain.model.TreinoSlotCache
import org.json.JSONArray
import org.json.JSONObject

/**
 * Cache local da grade de horários da academia obtida da API (/api/checkins-treino).
 * Permite avaliar janelas de monitoramento em segundo plano sem depender de GPS ou chamadas repetidas.
 */
class TreinoScheduleStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences("treino_schedule_cache", Context.MODE_PRIVATE)
    )

    fun saveFromPainel(painel: JSONObject, syncMillis: Long = System.currentTimeMillis()) {
        val list = mutableListOf<TreinoSlotCache>()

        fun extrair(obj: JSONObject?) {
            if (obj == null) return
            val ini = obj.optString("horario_inicio")
            if (ini.isBlank()) return
            val jaFeito = !obj.isNull("checkin") || obj.optString("status") == "realizado"
            list.add(
                TreinoSlotCache(
                    scheduleId = obj.optInt("schedule_id"),
                    tipoTreino = obj.optString("tipo_treino", "Gi"),
                    horarioInicio = ini,
                    horarioFim = obj.optString("horario_fim", ""),
                    diaSemana = obj.optInt("dia_semana", 1),
                    dataTreino = obj.optString("data_treino", "").takeIf { it.isNotBlank() },
                    cancelled = obj.optBoolean("cancelled", false),
                    jaRealizado = jaFeito
                )
            )
        }

        extrair(painel.optJSONObject("main")?.optJSONObject("slot"))
        val upcoming = painel.optJSONArray("upcoming")
        if (upcoming != null) {
            for (i in 0 until upcoming.length()) {
                extrair(upcoming.optJSONObject(i))
            }
        }

        if (list.isNotEmpty()) {
            saveSlots(list, syncMillis)
        }
    }

    fun saveSlots(slots: List<TreinoSlotCache>, syncMillis: Long = System.currentTimeMillis()) {
        val arr = JSONArray()
        slots.forEach { arr.put(it.toJson()) }
        prefs.edit()
            .putString("cached_slots", arr.toString())
            .putLong("last_sync_millis", syncMillis)
            .apply()
    }

    fun getSlots(): List<TreinoSlotCache> {
        val raw = prefs.getString("cached_slots", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<TreinoSlotCache>()
            for (i in 0 until arr.length()) {
                list.add(TreinoSlotCache.fromJson(arr.getJSONObject(i)))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getLastSyncMillis(): Long = prefs.getLong("last_sync_millis", 0L)

    fun needsSync(agoraMillis: Long = System.currentTimeMillis(), maxAgeMs: Long = 4 * 60 * 60_000L): Boolean {
        val last = getLastSyncMillis()
        return last == 0L || (agoraMillis - last) > maxAgeMs
    }
}
