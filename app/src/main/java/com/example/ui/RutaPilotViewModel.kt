package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ActivationRepository
import com.example.data.ActivationResult
import com.example.data.PeakTimeSlot
import com.example.data.PilotConfig
import com.example.data.PilotPreferences
import com.example.data.SimulatorInputs
import com.example.data.TariffMode
import com.example.data.VehicleMode
import com.example.engine.EvaluationDecision
import com.example.engine.PilotRuntimeState
import com.example.engine.RideEvaluator
import com.example.engine.RideOffer
import com.example.service.FloatingBubbleService
import com.example.service.RutaPilotAccessibilityService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed class ActivationUiStatus {
  data object Idle : ActivationUiStatus()
  data object Loading : ActivationUiStatus()
  data class Error(val message: String) : ActivationUiStatus()
  data class Success(val code: String) : ActivationUiStatus()
}

data class SimulatorResultUi(
  val decision: EvaluationDecision
)

class RutaPilotViewModel(application: Application) : AndroidViewModel(application) {

  private val preferences = PilotPreferences(application)
  private val activationRepository = ActivationRepository(application, preferences)

  val config: StateFlow<PilotConfig> = preferences.config
  val activationState = preferences.activation
  val selectedTabName = preferences.selectedTab
  val simulatorInputs = preferences.simulatorInputs
  val analysisHistory = preferences.analysisHistory
  val scannerActive = PilotRuntimeState.scannerActive
  val bubbleRunning = PilotRuntimeState.bubbleRunning
  val accessibilityConnected = PilotRuntimeState.accessibilityConnected
  val lockoutRemainingMs = PilotRuntimeState.lockoutRemainingMs
  val statusHeadline = PilotRuntimeState.statusHeadline
  val stats = PilotRuntimeState.stats
  val logs = PilotRuntimeState.logs

  private val _activationUiStatus = MutableStateFlow<ActivationUiStatus>(ActivationUiStatus.Idle)
  val activationUiStatus: StateFlow<ActivationUiStatus> = _activationUiStatus.asStateFlow()

  private val _simulatorResult = MutableStateFlow<SimulatorResultUi?>(null)
  val simulatorResult: StateFlow<SimulatorResultUi?> = _simulatorResult.asStateFlow()

  fun selectTab(tabName: String) {
    preferences.saveSelectedTab(tabName)
  }

  fun updateSimulatorInputs(transform: (SimulatorInputs) -> SimulatorInputs) {
    preferences.updateSimulatorInputs(transform)
  }

  fun clearAnalysisHistory() {
    preferences.clearAnalysisHistory()
  }

  fun submitActivationCode(code: String, phone: String) {
    if (_activationUiStatus.value is ActivationUiStatus.Loading) return
    _activationUiStatus.value = ActivationUiStatus.Loading
    viewModelScope.launch {
      when (val result = activationRepository.validateAndActivate(code, phone)) {
        is ActivationResult.Activated -> {
          _activationUiStatus.value = ActivationUiStatus.Success(result.code)
        }
        is ActivationResult.Invalid -> {
          _activationUiStatus.value = ActivationUiStatus.Error(result.message)
        }
        is ActivationResult.Error -> {
          _activationUiStatus.value = ActivationUiStatus.Error(result.message)
        }
      }
    }
  }

  fun clearActivation() {
    FloatingBubbleService.stop(getApplication())
    PilotRuntimeState.setScannerActive(false)
    preferences.clearActivation()
    _activationUiStatus.value = ActivationUiStatus.Idle
  }

  fun setVehicleMode(mode: VehicleMode) {
    preferences.updateConfig { it.copy(vehicleMode = mode) }
  }

  fun setTariffMode(mode: TariffMode) {
    preferences.updateConfig { cfg ->
      val active = RideEvaluator.computeEffectiveTariff(0, cfg)
      cfg.copy(
        tariffMode = mode,
        autoPeakScheduleEnabled = if (mode == TariffMode.VALLEY && active.isAutoPeak) {
          false
        } else {
          cfg.autoPeakScheduleEnabled
        }
      )
    }
  }

  fun setPeakExtraPercent(percent: Int) {
    preferences.updateConfig { it.copy(peakExtraPercent = percent.coerceIn(0, 100)) }
  }

  fun toggleValleyTolerance(enabled: Boolean) {
    preferences.updateConfig { it.copy(valleyToleranceEnabled = enabled) }
  }

  fun setValleyTolerancePercent(percent: Int) {
    preferences.updateConfig {
      it.copy(valleyTolerancePercent = percent.coerceIn(0, 50), valleyToleranceCop = 0)
    }
  }

  fun setValleyToleranceCop(amountCop: Int) {
    preferences.updateConfig {
      it.copy(valleyToleranceCop = amountCop.coerceIn(0, 20_000), valleyTolerancePercent = 0)
    }
  }

  fun toggleAutoPeakSchedule(enabled: Boolean) {
    preferences.updateConfig { it.copy(autoPeakScheduleEnabled = enabled) }
  }

  fun updatePeakSlot(slotId: String, transform: (PeakTimeSlot) -> PeakTimeSlot) {
    preferences.updateConfig { cfg ->
      cfg.copy(peakSlots = cfg.peakSlots.map { slot -> if (slot.id == slotId) transform(slot) else slot })
    }
  }

  fun saveNumericParams(
    recogidaMaximaM: Int,
    trayectoMaximoM: Int,
    valorMinimoKm: Int,
    calificacionMinima: Double,
    minimoViajes: Int,
    tarifaEspecialAeropuerto: Int,
    minFarePiedecuestaBga: Int = preferences.config.value.minFarePiedecuestaBga,
    minFareGiron: Int = preferences.config.value.minFareGiron,
    airportMinFareNormal: Int = preferences.config.value.airportMinFareNormal,
    airportMinFareDestination: Int = preferences.config.value.airportMinFareDestination,
    minFareMultipleStops: Int = preferences.config.value.minFareMultipleStops
  ) {
    preferences.updateConfig {
      it.copy(
        recogidaMaximaM = recogidaMaximaM,
        trayectoMaximoM = trayectoMaximoM,
        valorMinimoKm = valorMinimoKm,
        calificacionMinima = calificacionMinima,
        minimoViajesPasajero = minimoViajes,
        tarifaEspecialAeropuerto = tarifaEspecialAeropuerto,
        minFarePiedecuestaBga = minFarePiedecuestaBga,
        minFareGiron = minFareGiron,
        airportMinFareNormal = airportMinFareNormal,
        airportMinFareDestination = airportMinFareDestination,
        minFareMultipleStops = minFareMultipleStops
      )
    }
  }

  fun toggleExcluirParadas(enabled: Boolean) {
    preferences.updateConfig { it.copy(excluirParadas = enabled) }
  }

  fun toggleExcluirNota(enabled: Boolean) {
    preferences.updateConfig { it.copy(excluirNota = enabled) }
  }

  fun toggleSoloPersonas(enabled: Boolean) {
    preferences.updateConfig { it.copy(soloPersonas = enabled) }
  }

  fun toggleVozTts(enabled: Boolean) {
    preferences.updateConfig { it.copy(vozTtsActiva = enabled) }
  }

  fun resetFilterDefaults() {
    preferences.resetDefaults()
  }

  fun setTargetSector(sector: String) {
    preferences.setTargetSector(sector)
  }

  fun addPriorityZone(zone: String) {
    preferences.addPriorityZone(zone)
  }

  fun removePriorityZone(zone: String) {
    preferences.removePriorityZone(zone)
  }

  fun savePriorityDestinationParams(
    priorityMaxPickupM: Int,
    priorityMinFare: Int,
    priorityDirectAcceptMin: Int
  ) {
    preferences.updateConfig {
      it.copy(
        priorityMaxPickupM = priorityMaxPickupM,
        priorityMinFare = priorityMinFare,
        priorityDirectAcceptMin = priorityDirectAcceptMin
      )
    }
  }

  fun addBlockedZone(zone: String) {
    preferences.addBlockedZone(zone)
  }

  fun removeBlockedZone(zone: String) {
    preferences.removeBlockedZone(zone)
  }

  fun toggleBubble(context: Context) {
    if (bubbleRunning.value) {
      FloatingBubbleService.stop(context)
    } else {
      FloatingBubbleService.start(context)
    }
  }

  fun toggleScanner() {
    PilotRuntimeState.toggleScanner()
  }

  fun evaluateSampleOffer(
    pickupKmInput: String,
    tripKmInput: String,
    fareInput: String,
    ratingInput: String,
    tripsInput: String,
    zoneInput: String,
    hasStops: Boolean,
    hasNote: Boolean,
    isPackage: Boolean
  ) {
    val pickupKm = pickupKmInput.replace(',', '.').toDoubleOrNull() ?: 0.0
    val tripKm = tripKmInput.replace(',', '.').toDoubleOrNull() ?: 0.0
    val pickupMeters = (pickupKm * 1000.0).toInt()
    val tripMeters = (tripKm * 1000.0).toInt()
    val fare = RideEvaluator.parseCurrency(fareInput) ?: 0
    val rating = ratingInput.replace(',', '.').toDoubleOrNull()
    val trips = tripsInput.toIntOrNull()

    val sampleOffer = RideOffer(
      idFingerprint = "sim_${System.currentTimeMillis()}",
      pickupMeters = pickupMeters,
      tripMeters = tripMeters,
      offeredFare = fare,
      rating = rating,
      passengerTrips = trips,
      stopsCount = if (hasStops) 1 else 0,
      noteText = if (hasNote) "Nota de prueba" else null,
      isDeliveryOrPackage = isPackage,
      pickupText = zoneInput,
      destinationText = zoneInput,
      rawSummary = zoneInput,
      hasMultipleStops = hasStops
    )
    val decision = RideEvaluator.evaluate(sampleOffer, config.value)
    _simulatorResult.value = SimulatorResultUi(decision)

    val (label, target, detail) = when (decision) {
      is EvaluationDecision.AcceptQuickClick -> Triple("ACEPTADO", null, decision.reason)
      is EvaluationDecision.CounterOffer -> Triple("CONTRAOFERTADO", decision.targetFare, decision.reason)
      is EvaluationDecision.Reject -> Triple("DESCARTADO", null, decision.reason)
    }
    preferences.appendAnalysisRecord(
      pickupMeters = decision.metrics.pickupMeters,
      tripMeters = decision.metrics.tripMeters,
      initialFare = decision.metrics.fare,
      targetFare = target,
      valuePerKm = decision.metrics.valuePerKm.roundToInt(),
      decision = label,
      detail = detail
    )
  }

  fun isAccessibilityServiceEnabled(context: Context): Boolean {
    if (accessibilityConnected.value) return true
    val expected = ComponentName(context, RutaPilotAccessibilityService::class.java).flattenToString()
    val enabledServices = Settings.Secure.getString(
      context.contentResolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ).orEmpty()
    return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
  }
}
