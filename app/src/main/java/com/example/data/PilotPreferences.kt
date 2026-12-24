package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.engine.RideEvaluator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class SimulatorInputs(
  val expanded: Boolean = false,
  val pickupKm: String = "0.9",
  val tripKm: String = "5.2",
  val fare: String = "12000",
  val rating: String = "4.8",
  val trips: String = "24",
  val zoneText: String = "Bucaramanga",
  val hasStops: Boolean = false,
  val hasNote: Boolean = false,
  val isPackage: Boolean = false
)

data class RideAnalysisRecord(
  val id: Long,
  val timestampMillis: Long,
  val pickupMeters: Int,
  val tripMeters: Int,
  val initialFare: Int,
  val targetFare: Int?,
  val valuePerKm: Int,
  val decision: String,
  val detail: String
)

class PilotPreferences(context: Context) {

  private val prefs: SharedPreferences =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private val _config = MutableStateFlow(loadConfig())
  val config: StateFlow<PilotConfig> = _config.asStateFlow()

  private val _activation = MutableStateFlow(loadActivation())
  val activation: StateFlow<ActivationState> = _activation.asStateFlow()

  private val _selectedTab = MutableStateFlow(loadSelectedTab())
  val selectedTab: StateFlow<String> = _selectedTab.asStateFlow()

  private val _simulatorInputs = MutableStateFlow(loadSimulatorInputs())
  val simulatorInputs: StateFlow<SimulatorInputs> = _simulatorInputs.asStateFlow()

  private val _analysisHistory = MutableStateFlow(loadAnalysisHistory())
  val analysisHistory: StateFlow<List<RideAnalysisRecord>> = _analysisHistory.asStateFlow()

  private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
    when (key) {
      KEY_ANALYSIS_HISTORY -> _analysisHistory.value = loadAnalysisHistory()
      KEY_VEHICLE_MODE,
      KEY_RECOGIDA_MAX_M,
      KEY_TRAYECTO_MAX_M,
      KEY_VALOR_MIN_KM,
      KEY_CALIFICACION_MINIMA,
      KEY_MINIMO_VIAJES,
      KEY_TARIFA_AEROPUERTO,
      KEY_EXCLUIR_PARADAS,
      KEY_EXCLUIR_NOTA,
      KEY_SOLO_PERSONAS,
      KEY_VOZ_TTS,
      KEY_BLOCKED_ZONES,
      KEY_TARGET_SECTOR,
      KEY_TARIFF_MODE,
      KEY_PEAK_EXTRA_PERCENT,
      KEY_VALLEY_TOLERANCE_ENABLED,
      KEY_VALLEY_TOLERANCE_PERCENT,
      KEY_VALLEY_TOLERANCE_COP,
      KEY_AUTO_PEAK_SCHEDULE,
      KEY_PEAK_SLOTS,
      KEY_MIN_FARE_PIEDECUESTA_BGA,
      KEY_MIN_FARE_GIRON,
      KEY_AIRPORT_MIN_FARE_NORMAL,
      KEY_AIRPORT_MIN_FARE_DESTINATION,
      KEY_MIN_FARE_MULTIPLE_STOPS,
      KEY_PRIORITY_ZONES,
      KEY_PRIORITY_MAX_PICKUP_M,
      KEY_PRIORITY_MIN_FARE,
      KEY_PRIORITY_DIRECT_ACCEPT_MIN,
      KEY_MAX_UNDERBID_SKIP_PERCENT -> _config.value = loadConfig()
    }
  }

  init {
    prefs.registerOnSharedPreferenceChangeListener(prefsListener)
  }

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
      blockedZones = zonesRaw.toSet(),
      targetSector = prefs.getString(KEY_TARGET_SECTOR, "").orEmpty(),
      tariffMode = runCatching {
        TariffMode.valueOf(prefs.getString(KEY_TARIFF_MODE, TariffMode.VALLEY.name) ?: TariffMode.VALLEY.name)
      }.getOrDefault(TariffMode.VALLEY),
      peakExtraPercent = prefs.getInt(KEY_PEAK_EXTRA_PERCENT, PilotConfig.DEFAULT_PEAK_EXTRA_PERCENT)
        .coerceIn(0, 100),
      valleyToleranceEnabled = prefs.getBoolean(KEY_VALLEY_TOLERANCE_ENABLED, false),
      valleyTolerancePercent = prefs.getInt(KEY_VALLEY_TOLERANCE_PERCENT, PilotConfig.DEFAULT_VALLEY_TOLERANCE_PERCENT)
        .coerceIn(0, 50),
      valleyToleranceCop = prefs.getInt(KEY_VALLEY_TOLERANCE_COP, PilotConfig.DEFAULT_VALLEY_TOLERANCE_COP)
        .coerceIn(0, 20_000),
      autoPeakScheduleEnabled = prefs.getBoolean(KEY_AUTO_PEAK_SCHEDULE, false),
      peakSlots = loadPeakSlots(),
      minFarePiedecuestaBga = prefs.getInt(KEY_MIN_FARE_PIEDECUESTA_BGA, PilotConfig.DEFAULT_MIN_FARE_PIEDECUESTA_BGA).coerceAtLeast(0),
      minFareGiron = prefs.getInt(KEY_MIN_FARE_GIRON, PilotConfig.DEFAULT_MIN_FARE_GIRON).coerceAtLeast(0),
      airportMinFareNormal = prefs.getInt(KEY_AIRPORT_MIN_FARE_NORMAL, PilotConfig.DEFAULT_AIRPORT_MIN_FARE_NORMAL).coerceAtLeast(0),
      airportMinFareDestination = prefs.getInt(KEY_AIRPORT_MIN_FARE_DESTINATION, PilotConfig.DEFAULT_AIRPORT_MIN_FARE_DESTINATION).coerceAtLeast(0),
      minFareMultipleStops = prefs.getInt(KEY_MIN_FARE_MULTIPLE_STOPS, PilotConfig.DEFAULT_MIN_FARE_MULTIPLE_STOPS).coerceAtLeast(0),
      priorityZones = if (prefs.contains(KEY_PRIORITY_ZONES)) {
        (prefs.getStringSet(KEY_PRIORITY_ZONES, emptySet()) ?: emptySet()).toSet()
      } else {
        PilotConfig.DEFAULT_PRIORITY_ZONES
      },
      priorityMaxPickupM = prefs.getInt(KEY_PRIORITY_MAX_PICKUP_M, PilotConfig.DEFAULT_PRIORITY_MAX_PICKUP_M)
        .coerceIn(100, RideEvaluator.HARD_MAX_PICKUP_M),
      priorityMinFare = prefs.getInt(KEY_PRIORITY_MIN_FARE, PilotConfig.DEFAULT_PRIORITY_MIN_FARE)
        .coerceAtLeast(0),
      priorityDirectAcceptMin = prefs.getInt(KEY_PRIORITY_DIRECT_ACCEPT_MIN, PilotConfig.DEFAULT_PRIORITY_DIRECT_ACCEPT_MIN)
        .coerceAtLeast(0),
      maxUnderbidSkipPercent = prefs.getInt(KEY_MAX_UNDERBID_SKIP_PERCENT, PilotConfig.DEFAULT_MAX_UNDERBID_SKIP_PERCENT)
        .coerceIn(0, 90)
    )
  }

  private fun loadPeakSlots(): List<PeakTimeSlot> {
    val raw = prefs.getString(KEY_PEAK_SLOTS, null) ?: return PilotConfig.defaultPeakSlots()
    return runCatching {
      val array = JSONArray(raw)
      if (array.length() == 0) return PilotConfig.defaultPeakSlots()
      buildList(array.length()) {
        for (i in 0 until array.length()) {
          val obj = array.getJSONObject(i)
          add(
            PeakTimeSlot(
              id = obj.optString("id", "slot_$i"),
              label = obj.optString("label", "Franja ${i + 1}"),
              startHour = obj.optInt("sh", 6).coerceIn(0, 23),
              startMinute = obj.optInt("sm", 0).coerceIn(0, 59),
              endHour = obj.optInt("eh", 9).coerceIn(0, 23),
              endMinute = obj.optInt("em", 0).coerceIn(0, 59),
              enabled = obj.optBoolean("en", true)
            )
          )
        }
      }
    }.getOrDefault(PilotConfig.defaultPeakSlots())
  }

  private fun encodePeakSlots(slots: List<PeakTimeSlot>): String {
    val array = JSONArray()
    slots.forEach { slot ->
      array.put(
        JSONObject().apply {
          put("id", slot.id)
          put("label", slot.label)
          put("sh", slot.startHour.coerceIn(0, 23))
          put("sm", slot.startMinute.coerceIn(0, 59))
          put("eh", slot.endHour.coerceIn(0, 23))
          put("em", slot.endMinute.coerceIn(0, 59))
          put("en", slot.enabled)
        }
      )
    }
    return array.toString()
  }

  private fun loadActivation(): ActivationState {
    val isActivated = prefs.getBoolean(KEY_IS_ACTIVATED, false)
    val code = prefs.getString(KEY_ACTIVATION_CODE, "").orEmpty().trim()
    val phone = prefs.getString(KEY_ACTIVATION_PHONE, "").orEmpty().trim()
    val scope = prefs.getString(KEY_ACTIVATION_APP_SCOPE, "").orEmpty().trim().lowercase()
    val expiresAt = prefs.getLong(KEY_ACTIVATION_EXPIRES_AT, 0L)
    val timestamp = prefs.getLong(KEY_ACTIVATED_AT, 0L)
    val lastTrustedNow = prefs.getLong(KEY_LAST_TRUSTED_NOW_MS, 0L)
    val now = maxOf(System.currentTimeMillis(), lastTrustedNow)
    val hasValidExpiry = expiresAt > now
    val allowedScope = if (scope.isBlank()) {
      OuroFirebaseManager.normalizeAppScope(null, code)
    } else {
      scope
    }
    val scopeAllowed = OuroFirebaseManager.isScopeAllowedForCurrentApp(allowedScope)
    val isExpired = isActivated && code.isNotBlank() && (!hasValidExpiry || !scopeAllowed)
    val lockReason = when {
      !isExpired -> ""
      !scopeAllowed -> OuroFirebaseManager.wrongScopeMessage(allowedScope)
      expiresAt <= 0L -> "La licencia $code no tiene fecha de vencimiento válida (expiresAt)."
      else -> "Tu licencia $code venció. Renueva tu plan para continuar."
    }
    return ActivationState(
      isActivated = isActivated && code.isNotBlank() && hasValidExpiry && scopeAllowed,
      activationCode = code,
      activationPhone = phone,
      appScope = if (code.isNotBlank()) allowedScope else "",
      expiresAtMillis = expiresAt,
      activatedAtMillis = timestamp,
      isExpiredOrLocked = isExpired,
      lockReason = lockReason
    )
  }

  private fun loadSelectedTab(): String {
    return prefs.getString(KEY_SELECTED_TAB, "RADAR") ?: "RADAR"
  }

  fun saveSelectedTab(tabName: String) {
    prefs.edit().putString(KEY_SELECTED_TAB, tabName).apply()
    _selectedTab.value = tabName
  }

  private fun loadSimulatorInputs(): SimulatorInputs {
    return SimulatorInputs(
      expanded = prefs.getBoolean(KEY_SIM_EXPANDED, false),
      pickupKm = prefs.getString(KEY_SIM_PICKUP_KM, "0.9") ?: "0.9",
      tripKm = prefs.getString(KEY_SIM_TRIP_KM, "5.2") ?: "5.2",
      fare = prefs.getString(KEY_SIM_FARE, "12000") ?: "12000",
      rating = prefs.getString(KEY_SIM_RATING, "4.8") ?: "4.8",
      trips = prefs.getString(KEY_SIM_TRIPS, "24") ?: "24",
      zoneText = prefs.getString(KEY_SIM_ZONE, "Bucaramanga") ?: "Bucaramanga",
      hasStops = prefs.getBoolean(KEY_SIM_STOPS, false),
      hasNote = prefs.getBoolean(KEY_SIM_NOTE, false),
      isPackage = prefs.getBoolean(KEY_SIM_PACKAGE, false)
    )
  }

  fun updateSimulatorInputs(transform: (SimulatorInputs) -> SimulatorInputs) {
    val updated = transform(_simulatorInputs.value)
    prefs.edit()
      .putBoolean(KEY_SIM_EXPANDED, updated.expanded)
      .putString(KEY_SIM_PICKUP_KM, updated.pickupKm)
      .putString(KEY_SIM_TRIP_KM, updated.tripKm)
      .putString(KEY_SIM_FARE, updated.fare)
      .putString(KEY_SIM_RATING, updated.rating)
      .putString(KEY_SIM_TRIPS, updated.trips)
      .putString(KEY_SIM_ZONE, updated.zoneText)
      .putBoolean(KEY_SIM_STOPS, updated.hasStops)
      .putBoolean(KEY_SIM_NOTE, updated.hasNote)
      .putBoolean(KEY_SIM_PACKAGE, updated.isPackage)
      .apply()
    _simulatorInputs.value = updated
  }

  private fun loadAnalysisHistory(): List<RideAnalysisRecord> {
    val raw = prefs.getString(KEY_ANALYSIS_HISTORY, null) ?: return emptyList()
    return runCatching {
      val array = JSONArray(raw)
      buildList(array.length()) {
        for (i in 0 until array.length()) {
          val obj = array.getJSONObject(i)
          add(
            RideAnalysisRecord(
              id = obj.optLong("id", i.toLong()),
              timestampMillis = obj.optLong("ts", 0L),
              pickupMeters = obj.optInt("pm", 0),
              tripMeters = obj.optInt("tm", 0),
              initialFare = obj.optInt("ifare", 0),
              targetFare = if (obj.has("tfare") && !obj.isNull("tfare")) obj.optInt("tfare") else null,
              valuePerKm = obj.optInt("vkm", 0),
              decision = obj.optString("dec", ""),
              detail = obj.optString("det", "")
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  fun appendAnalysisRecord(
    pickupMeters: Int,
    tripMeters: Int,
    initialFare: Int,
    targetFare: Int?,
    valuePerKm: Int,
    decision: String,
    detail: String
  ) {
    val now = System.currentTimeMillis()
    val newRecord = RideAnalysisRecord(
      id = now,
      timestampMillis = now,
      pickupMeters = pickupMeters,
      tripMeters = tripMeters,
      initialFare = initialFare,
      targetFare = targetFare,
      valuePerKm = valuePerKm,
      decision = decision,
      detail = detail
    )
    val updated = (listOf(newRecord) + _analysisHistory.value).take(MAX_HISTORY_ITEMS)
    val array = JSONArray()
    updated.forEach { rec ->
      array.put(
        JSONObject().apply {
          put("id", rec.id)
          put("ts", rec.timestampMillis)
          put("pm", rec.pickupMeters)
          put("tm", rec.tripMeters)
          put("ifare", rec.initialFare)
          if (rec.targetFare != null) put("tfare", rec.targetFare)
          put("vkm", rec.valuePerKm)
          put("dec", rec.decision)
          put("det", rec.detail)
        }
      )
    }
    prefs.edit().putString(KEY_ANALYSIS_HISTORY, array.toString()).apply()
    _analysisHistory.value = updated
  }

  fun clearAnalysisHistory() {
    prefs.edit().remove(KEY_ANALYSIS_HISTORY).apply()
    _analysisHistory.value = emptyList()
  }

  fun saveConfig(updated: PilotConfig) {
    prefs.edit()
      .putString(KEY_VEHICLE_MODE, updated.vehicleMode.name)
      .putInt(KEY_RECOGIDA_MAX_M, updated.recogidaMaximaM.coerceAtLeast(100))
      .putInt(KEY_TRAYECTO_MAX_M, updated.trayectoMaximoM.coerceAtLeast(500))
      .putInt(KEY_VALOR_MIN_KM, updated.valorMinimoKm.coerceAtLeast(100))
      .putFloat(KEY_CALIFICACION_MINIMA, updated.calificacionMinima.coerceIn(1.0, 5.0).toFloat())
      .putInt(KEY_MINIMO_VIAJES, updated.minimoViajesPasajero.coerceAtLeast(0))
      .putInt(KEY_TARIFA_AEROPUERTO, updated.tarifaEspecialAeropuerto.coerceAtLeast(10000))
      .putBoolean(KEY_EXCLUIR_PARADAS, updated.excluirParadas)
      .putBoolean(KEY_EXCLUIR_NOTA, updated.excluirNota)
      .putBoolean(KEY_SOLO_PERSONAS, updated.soloPersonas)
      .putBoolean(KEY_VOZ_TTS, updated.vozTtsActiva)
      .putStringSet(KEY_BLOCKED_ZONES, updated.blockedZones.toSet())
      .putString(KEY_TARGET_SECTOR, updated.targetSector.trim())
      .putString(KEY_TARIFF_MODE, updated.tariffMode.name)
      .putInt(KEY_PEAK_EXTRA_PERCENT, updated.peakExtraPercent.coerceIn(0, 100))
      .putBoolean(KEY_VALLEY_TOLERANCE_ENABLED, updated.valleyToleranceEnabled)
      .putInt(KEY_VALLEY_TOLERANCE_PERCENT, updated.valleyTolerancePercent.coerceIn(0, 50))
      .putInt(KEY_VALLEY_TOLERANCE_COP, updated.valleyToleranceCop.coerceIn(0, 20_000))
      .putBoolean(KEY_AUTO_PEAK_SCHEDULE, updated.autoPeakScheduleEnabled)
      .putString(KEY_PEAK_SLOTS, encodePeakSlots(updated.peakSlots))
      .putInt(KEY_MIN_FARE_PIEDECUESTA_BGA, updated.minFarePiedecuestaBga.coerceAtLeast(0))
      .putInt(KEY_MIN_FARE_GIRON, updated.minFareGiron.coerceAtLeast(0))
      .putInt(KEY_AIRPORT_MIN_FARE_NORMAL, updated.airportMinFareNormal.coerceAtLeast(0))
      .putInt(KEY_AIRPORT_MIN_FARE_DESTINATION, updated.airportMinFareDestination.coerceAtLeast(0))
      .putInt(KEY_MIN_FARE_MULTIPLE_STOPS, updated.minFareMultipleStops.coerceAtLeast(0))
      .putStringSet(KEY_PRIORITY_ZONES, updated.priorityZones.toSet())
      .putInt(KEY_PRIORITY_MAX_PICKUP_M, updated.priorityMaxPickupM.coerceIn(100, RideEvaluator.HARD_MAX_PICKUP_M))
      .putInt(KEY_PRIORITY_MIN_FARE, updated.priorityMinFare.coerceAtLeast(0))
      .putInt(KEY_PRIORITY_DIRECT_ACCEPT_MIN, updated.priorityDirectAcceptMin.coerceAtLeast(0))
      .putInt(KEY_MAX_UNDERBID_SKIP_PERCENT, updated.maxUnderbidSkipPercent.coerceIn(0, 90))
      .apply()
    _config.value = loadConfig()
  }

  fun updateConfig(transform: (PilotConfig) -> PilotConfig) {
    saveConfig(transform(_config.value))
  }

  fun resetDefaults() {
    val preservedZones = _config.value.blockedZones
    val preservedSector = _config.value.targetSector
    val preservedPriorityZones = _config.value.priorityZones
    saveConfig(
      PilotConfig(
        blockedZones = preservedZones,
        targetSector = preservedSector,
        priorityZones = preservedPriorityZones
      )
    )
  }

  fun setTargetSector(sector: String) {
    updateConfig { it.copy(targetSector = sector.trim()) }
  }

  fun addPriorityZone(zone: String) {
    val cleaned = zone.trim()
    if (cleaned.isEmpty()) return
    updateConfig { it.copy(priorityZones = it.priorityZones + cleaned) }
  }

  fun removePriorityZone(zone: String) {
    updateConfig { it.copy(priorityZones = it.priorityZones - zone) }
  }

  fun addBlockedZone(zone: String) {
    val cleaned = zone.trim()
    if (cleaned.isEmpty()) return
    updateConfig { it.copy(blockedZones = it.blockedZones + cleaned) }
  }

  fun removeBlockedZone(zone: String) {
    updateConfig { it.copy(blockedZones = it.blockedZones - zone) }
  }

  fun saveActivation(
    code: String,
    phone: String = "",
    appScope: String = OuroFirebaseManager.CURRENT_APP_SCOPE,
    expiresAtMillis: Long = 0L
  ) {
    val now = System.currentTimeMillis()
    val cleanCode = code.trim().uppercase()
    val cleanPhone = phone.trim()
    val cleanScope = OuroFirebaseManager.normalizeAppScope(appScope, cleanCode)
    prefs.edit()
      .putBoolean(KEY_IS_ACTIVATED, true)
      .putString(KEY_ACTIVATION_CODE, cleanCode)
      .putString(KEY_ACTIVATION_PHONE, cleanPhone)
      .putString(KEY_ACTIVATION_APP_SCOPE, cleanScope)
      .putLong(KEY_ACTIVATION_EXPIRES_AT, expiresAtMillis)
      .putLong(KEY_ACTIVATED_AT, now)
      .apply()
    _activation.value = ActivationState(
      isActivated = true,
      activationCode = cleanCode,
      activationPhone = cleanPhone,
      appScope = cleanScope,
      expiresAtMillis = expiresAtMillis,
      activatedAtMillis = now,
      isExpiredOrLocked = false,
      lockReason = ""
    )
  }

  fun lockActivationExpired(
    code: String,
    reason: String,
    expiresAtMillis: Long = 0L
  ) {
    val cleanCode = code.trim().uppercase().ifBlank { _activation.value.activationCode }
    val phone = prefs.getString(KEY_ACTIVATION_PHONE, "").orEmpty().trim()
    val scope = prefs.getString(KEY_ACTIVATION_APP_SCOPE, "").orEmpty().trim().lowercase()
    prefs.edit()
      .putBoolean(KEY_IS_ACTIVATED, false)
      .putString(KEY_ACTIVATION_CODE, cleanCode)
      .putLong(KEY_ACTIVATION_EXPIRES_AT, expiresAtMillis)
      .apply()
    _activation.value = ActivationState(
      isActivated = false,
      activationCode = cleanCode,
      activationPhone = phone,
      appScope = scope,
      expiresAtMillis = expiresAtMillis,
      activatedAtMillis = _activation.value.activatedAtMillis,
      isExpiredOrLocked = true,
      lockReason = reason
    )
  }

  fun getLastTrustedNowMs(): Long = prefs.getLong(KEY_LAST_TRUSTED_NOW_MS, 0L)

  fun recordTrustedNowMs(nowMs: Long) {
    if (nowMs <= 0L) return
    val current = prefs.getLong(KEY_LAST_TRUSTED_NOW_MS, 0L)
    if (nowMs > current) {
      prefs.edit().putLong(KEY_LAST_TRUSTED_NOW_MS, nowMs).apply()
    }
  }

  fun clearActivation() {
    prefs.edit()
      .putBoolean(KEY_IS_ACTIVATED, false)
      .remove(KEY_ACTIVATION_CODE)
      .remove(KEY_ACTIVATION_PHONE)
      .remove(KEY_ACTIVATION_APP_SCOPE)
      .remove(KEY_ACTIVATION_EXPIRES_AT)
      .remove(KEY_ACTIVATED_AT)
      .apply()
    _activation.value = ActivationState()
  }

  companion object {
    private const val PREFS_NAME = "rutapilot_prefs"
    private const val MAX_HISTORY_ITEMS = 100
    private const val KEY_VEHICLE_MODE = "vehicle_mode"
    private const val KEY_RECOGIDA_MAX_M = "recogida_maxima_m"
    private const val KEY_TRAYECTO_MAX_M = "trayecto_maximo_m"
    private const val KEY_VALOR_MIN_KM = "valor_minimo_km"
    private const val KEY_CALIFICACION_MINIMA = "calificacion_minima"
    private const val KEY_MINIMO_VIAJES = "minimo_viajes_pasajero"
    private const val KEY_TARIFA_AEROPUERTO = "tarifa_especial_aeropuerto"
    private const val KEY_EXCLUIR_PARADAS = "excluir_paradas"
    private const val KEY_EXCLUIR_NOTA = "excluir_nota"
    private const val KEY_SOLO_PERSONAS = "solo_personas"
    private const val KEY_VOZ_TTS = "voz_tts_activa"
    private const val KEY_BLOCKED_ZONES = "blocked_zones"
    private const val KEY_TARGET_SECTOR = "target_sector"
    private const val KEY_TARIFF_MODE = "tariff_mode"
    private const val KEY_PEAK_EXTRA_PERCENT = "peak_extra_percent"
    private const val KEY_VALLEY_TOLERANCE_ENABLED = "valley_tolerance_enabled"
    private const val KEY_VALLEY_TOLERANCE_PERCENT = "valley_tolerance_percent"
    private const val KEY_VALLEY_TOLERANCE_COP = "valley_tolerance_cop"
    private const val KEY_AUTO_PEAK_SCHEDULE = "auto_peak_schedule_enabled"
    private const val KEY_PEAK_SLOTS = "peak_slots_json"
    private const val KEY_MIN_FARE_PIEDECUESTA_BGA = "min_fare_piedecuesta_bga"
    private const val KEY_MIN_FARE_GIRON = "min_fare_giron"
    private const val KEY_AIRPORT_MIN_FARE_NORMAL = "airport_min_fare_normal"
    private const val KEY_AIRPORT_MIN_FARE_DESTINATION = "airport_min_fare_destination"
    private const val KEY_MIN_FARE_MULTIPLE_STOPS = "min_fare_multiple_stops"
    private const val KEY_PRIORITY_ZONES = "priority_zones"
    private const val KEY_PRIORITY_MAX_PICKUP_M = "priority_max_pickup_m"
    private const val KEY_PRIORITY_MIN_FARE = "priority_min_fare"
    private const val KEY_PRIORITY_DIRECT_ACCEPT_MIN = "priority_direct_accept_min"
    private const val KEY_MAX_UNDERBID_SKIP_PERCENT = "max_underbid_skip_percent"
    private const val KEY_IS_ACTIVATED = "is_activated"
    private const val KEY_ACTIVATION_CODE = "activation_code"
    private const val KEY_ACTIVATION_PHONE = "activation_phone"
    private const val KEY_ACTIVATION_APP_SCOPE = "activation_app_scope"
    private const val KEY_ACTIVATION_EXPIRES_AT = "activation_expires_at"
    private const val KEY_ACTIVATED_AT = "activated_at"
    private const val KEY_LAST_TRUSTED_NOW_MS = "last_trusted_now_ms"
    private const val KEY_SELECTED_TAB = "selected_tab"
    private const val KEY_SIM_EXPANDED = "sim_expanded"
    private const val KEY_SIM_PICKUP_KM = "sim_pickup_km"
    private const val KEY_SIM_TRIP_KM = "sim_trip_km"
    private const val KEY_SIM_FARE = "sim_fare"
    private const val KEY_SIM_RATING = "sim_rating"
    private const val KEY_SIM_TRIPS = "sim_trips"
    private const val KEY_SIM_ZONE = "sim_zone"
    private const val KEY_SIM_STOPS = "sim_stops"
    private const val KEY_SIM_NOTE = "sim_note"
    private const val KEY_SIM_PACKAGE = "sim_package"
    private const val KEY_ANALYSIS_HISTORY = "analysis_history_json"
  }
}
