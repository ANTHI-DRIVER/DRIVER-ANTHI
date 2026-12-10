package com.example.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PilotPreferences(context: Context) {

  private val prefs: SharedPreferences =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private val _config = MutableStateFlow(loadConfig())
  val config: StateFlow<PilotConfig> = _config.asStateFlow()

  private val _activation = MutableStateFlow(loadActivation())
  val activation: StateFlow<ActivationState> = _activation.asStateFlow()

  private fun loadConfig(): PilotConfig {
    val modeName = prefs.getString(KEY_VEHICLE_MODE, VehicleMode.CARRO.name)
    val vehicleMode = runCatching {
      VehicleMode.valueOf(modeName ?: VehicleMode.CARRO.name)
    }.getOrDefault(VehicleMode.CARRO)

    val zonesRaw = prefs.getStringSet(KEY_BLOCKED_ZONES, emptySet()) ?: emptySet()

    return PilotConfig(
      vehicleMode = vehicleMode,
      recogidaMaximaM = prefs.getInt(KEY_RECOGIDA_MAX_M, PilotConfig.DEFAULT_RECOGIDA_MAX_M),
      trayectoMaximoM = prefs.getInt(KEY_TRAYECTO_MAX_M, PilotConfig.DEFAULT_TRAYECTO_MAX_M),
      valorMinimoKm = prefs.getInt(KEY_VALOR_MIN_KM, PilotConfig.DEFAULT_VALOR_MIN_KM),
      tarifaMinima = prefs.getInt(KEY_TARIFA_MINIMA, PilotConfig.DEFAULT_TARIFA_MINIMA),
      calificacionMinima = prefs.getFloat(
        KEY_CALIFICACION_MINIMA,
        PilotConfig.DEFAULT_CALIFICACION_MINIMA.toFloat()
      ).toDouble(),
      minimoViajesPasajero = prefs.getInt(KEY_MINIMO_VIAJES, PilotConfig.DEFAULT_MINIMO_VIAJES),
      tarifaEspecialAeropuerto = prefs.getInt(
        KEY_TARIFA_AEROPUERTO,
        PilotConfig.DEFAULT_TARIFA_AEROPUERTO
      ),
      excluirParadas = prefs.getBoolean(KEY_EXCLUIR_PARADAS, true),
      excluirNota = prefs.getBoolean(KEY_EXCLUIR_NOTA, false),
      soloPersonas = prefs.getBoolean(KEY_SOLO_PERSONAS, true),
      vozTtsActiva = prefs.getBoolean(KEY_VOZ_TTS, true),
      blockedZones = zonesRaw.toSet()
    )
  }

  private fun loadActivation(): ActivationState {
    val isActivated = prefs.getBoolean(KEY_IS_ACTIVATED, false)
    val code = prefs.getString(KEY_ACTIVATION_CODE, "").orEmpty()
    val timestamp = prefs.getLong(KEY_ACTIVATED_AT, 0L)
    return ActivationState(
      isActivated = isActivated && code.isNotBlank(),
      activationCode = code,
      activatedAtMillis = timestamp
    )
  }

  fun saveConfig(updated: PilotConfig) {
    prefs.edit()
      .putString(KEY_VEHICLE_MODE, updated.vehicleMode.name)
      .putInt(KEY_RECOGIDA_MAX_M, updated.recogidaMaximaM.coerceAtLeast(100))
      .putInt(KEY_TRAYECTO_MAX_M, updated.trayectoMaximoM.coerceAtLeast(500))
      .putInt(KEY_VALOR_MIN_KM, updated.valorMinimoKm.coerceAtLeast(100))
      .putInt(KEY_TARIFA_MINIMA, updated.tarifaMinima.coerceAtLeast(1000))
      .putFloat(KEY_CALIFICACION_MINIMA, updated.calificacionMinima.coerceIn(1.0, 5.0).toFloat())
      .putInt(KEY_MINIMO_VIAJES, updated.minimoViajesPasajero.coerceAtLeast(0))
      .putInt(KEY_TARIFA_AEROPUERTO, updated.tarifaEspecialAeropuerto.coerceAtLeast(10000))
      .putBoolean(KEY_EXCLUIR_PARADAS, updated.excluirParadas)
      .putBoolean(KEY_EXCLUIR_NOTA, updated.excluirNota)
      .putBoolean(KEY_SOLO_PERSONAS, updated.soloPersonas)
      .putBoolean(KEY_VOZ_TTS, updated.vozTtsActiva)
      .putStringSet(KEY_BLOCKED_ZONES, updated.blockedZones.toSet())
      .apply()
    _config.value = loadConfig()
  }

  fun updateConfig(transform: (PilotConfig) -> PilotConfig) {
    saveConfig(transform(_config.value))
  }

  fun resetDefaults() {
    val preservedZones = _config.value.blockedZones
    saveConfig(PilotConfig(blockedZones = preservedZones))
  }

  fun addBlockedZone(zone: String) {
    val cleaned = zone.trim()
    if (cleaned.isEmpty()) return
    updateConfig { it.copy(blockedZones = it.blockedZones + cleaned) }
  }

  fun removeBlockedZone(zone: String) {
    updateConfig { it.copy(blockedZones = it.blockedZones - zone) }
  }

  fun saveActivation(code: String) {
    val now = System.currentTimeMillis()
    prefs.edit()
      .putBoolean(KEY_IS_ACTIVATED, true)
      .putString(KEY_ACTIVATION_CODE, code.trim())
      .putLong(KEY_ACTIVATED_AT, now)
      .apply()
    _activation.value = ActivationState(
      isActivated = true,
      activationCode = code.trim(),
      activatedAtMillis = now
    )
  }

  fun clearActivation() {
    prefs.edit()
      .putBoolean(KEY_IS_ACTIVATED, false)
      .remove(KEY_ACTIVATION_CODE)
      .remove(KEY_ACTIVATED_AT)
      .apply()
    _activation.value = ActivationState()
  }

  companion object {
    private const val PREFS_NAME = "rutapilot_prefs"
    private const val KEY_VEHICLE_MODE = "vehicle_mode"
    private const val KEY_RECOGIDA_MAX_M = "recogida_maxima_m"
    private const val KEY_TRAYECTO_MAX_M = "trayecto_maximo_m"
    private const val KEY_VALOR_MIN_KM = "valor_minimo_km"
    private const val KEY_TARIFA_MINIMA = "tarifa_minima"
    private const val KEY_CALIFICACION_MINIMA = "calificacion_minima"
    private const val KEY_MINIMO_VIAJES = "minimo_viajes_pasajero"
    private const val KEY_TARIFA_AEROPUERTO = "tarifa_especial_aeropuerto"
    private const val KEY_EXCLUIR_PARADAS = "excluir_paradas"
    private const val KEY_EXCLUIR_NOTA = "excluir_nota"
    private const val KEY_SOLO_PERSONAS = "solo_personas"
    private const val KEY_VOZ_TTS = "voz_tts_activa"
    private const val KEY_BLOCKED_ZONES = "blocked_zones"
    private const val KEY_IS_ACTIVATED = "is_activated"
    private const val KEY_ACTIVATION_CODE = "activation_code"
    private const val KEY_ACTIVATED_AT = "activated_at"
  }
}
