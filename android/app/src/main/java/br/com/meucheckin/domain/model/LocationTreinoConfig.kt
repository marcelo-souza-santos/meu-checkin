package br.com.meucheckin.domain.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Configuração de um treino específico monitorado pelo check-in por localização.
 * Permite que o usuário escolha quais treinos e dias da semana deseja monitorar.
 */
data class LocationTreinoConfig(
    val id: String = UUID.randomUUID().toString(),
    val titulo: String,
    val horarioInicio: String,
    val horarioFim: String,
    val diasSemana: Set<Int>, // 1=Segunda ... 7=Domingo
    val enabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("titulo", titulo)
        put("horarioInicio", horarioInicio)
        put("horarioFim", horarioFim)
        put("diasSemana", JSONArray(diasSemana.sorted()))
        put("enabled", enabled)
    }

    companion object {
        fun fromJson(json: JSONObject): LocationTreinoConfig {
            val dias = mutableSetOf<Int>()
            val arr = json.optJSONArray("diasSemana")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    dias.add(arr.getInt(i))
                }
            }
            return LocationTreinoConfig(
                id = json.optString("id", UUID.randomUUID().toString()),
                titulo = json.optString("titulo", "Treino"),
                horarioInicio = json.optString("horarioInicio", "20:00"),
                horarioFim = json.optString("horarioFim", "21:30"),
                diasSemana = if (dias.isEmpty()) setOf(1, 3, 5) else dias,
                enabled = json.optBoolean("enabled", true)
            )
        }

        /**
         * Converte a grade da academia em configurações iniciais pré-selecionadas,
         * agrupando treinos com o mesmo título e horário de início em um único card.
         */
        fun agruparDaGrade(grade: List<TreinoOpcao>): List<LocationTreinoConfig> {
            val fonte = if (grade.isNotEmpty()) grade else TreinoJanelaHelper.fallbackSlots().map {
                TreinoOpcao(it.scheduleId, it.tipoTreino, it.horarioInicio, it.horarioFim, it.diaSemana)
            }
            return fonte
                .groupBy { "${it.tipoTreino.trim()}_${it.horarioInicio.trim()}" }
                .values
                .map { grupo ->
                    val primeiro = grupo.first()
                    LocationTreinoConfig(
                        titulo = primeiro.tipoTreino,
                        horarioInicio = primeiro.horarioInicio,
                        horarioFim = primeiro.horarioFim.ifBlank { "21:30" },
                        diasSemana = grupo.map { it.diaSemana }.toSet(),
                        enabled = true
                    )
                }
                .sortedBy { it.horarioInicio }
        }
    }
}
