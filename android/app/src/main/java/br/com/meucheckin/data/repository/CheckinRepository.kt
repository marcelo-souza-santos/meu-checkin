package br.com.meucheckin.data.repository

import br.com.meucheckin.domain.model.AlunoPerfil
import br.com.meucheckin.domain.model.CheckinLog
import br.com.meucheckin.domain.model.LocationCheckin
import br.com.meucheckin.domain.model.LocationTreinoConfig
import br.com.meucheckin.domain.model.TrainingAlarm
import br.com.meucheckin.domain.model.TreinoOpcao

interface CheckinRepository {
    fun hasSavedCredentials(): Boolean
    fun login(email: String, pass: String)
    fun logout()
    fun getAlunoPerfil(): AlunoPerfil?
    fun getTreinosDisponiveis(): List<TreinoOpcao>
    fun getAlarms(): List<TrainingAlarm>
    fun saveAlarm(alarm: TrainingAlarm)
    fun deleteAlarm(id: String)
    fun toggleAlarm(id: String, enabled: Boolean)
    fun getLogs(): List<CheckinLog>

    // Location check-in (geofence)
    fun getLocationCheckin(): LocationCheckin
    fun saveLocationCheckin(checkin: LocationCheckin)
    fun isLocationCheckinEnabled(): Boolean
    fun setLocationCheckinEnabled(enabled: Boolean)
    fun getLocationTreinos(): List<LocationTreinoConfig>
    fun saveLocationTreino(config: LocationTreinoConfig)
    fun deleteLocationTreino(id: String)
    fun toggleLocationTreino(id: String, enabled: Boolean)
    fun inicializarLocationTreinosPadrao(grade: List<TreinoOpcao>): List<LocationTreinoConfig>
}
