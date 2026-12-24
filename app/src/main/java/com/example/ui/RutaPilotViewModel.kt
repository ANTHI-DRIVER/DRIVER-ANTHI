package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ActivationRepository
import com.example.data.ActivationResult
import com.example.data.OuroFirebaseManager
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed class ActivationUiStatus {
  data object Idle : ActivationUiStatus()
  data object Loading : ActivationUiStatus()
  data class Error(val message: String) : ActivationUiStatus()
  data class Locked(
    val code: String,
    val title: String,
    val message: String,
    val showWhatsAppCta: Boolean
  ) : ActivationUiStatus()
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

  private val _activationUiStatus = MutableStateFlow<ActivationUiStatus>(
    preferences.activation.value.let { st ->
      if (st.isExpiredOrLocked) {
        ActivationUiStatus.Locked(
          code = st.activationCode,
          title = OuroFirebaseManager.EXPIRED_TITLE,
          message = st.lockReason.ifBlank { "Renueva tu licencia para continuar." },
          showWhatsAppCta = true
        )
      } else {
        ActivationUiStatus.Idle
      }
    }
  )
  val activationUiStatus: StateFlow<ActivationUiStatus> = _activationUiStatus.asStateFlow()

  private val _expiryWarningBanner = MutableStateFlow<String?>(
    preferences.activation.value.let { st ->
      if (st.isActivated && st.expiresAtMillis > 0L) {
        OuroFirebaseManager.buildExpiryWarningBanner(st.expiresAtMillis)
      } else {
        null
      }
    }
  )
  val expiryWarningBanner: StateFlow<String?> = _expiryWarningBanner.asStateFlow()

  private var isRevalidatingLicense = false
  private var licenseClockWatchJob: Job? = null
  private var licenseOnlineWatchJob: Job? = null

  private val _simulatorResult = MutableStateFlow<SimulatorResultUi?>(null)
  val simulatorResult: StateFlow<SimulatorResultUi?> = _simulatorResult.asStateFlow()

  init {
    revalidateLicenseOnResume()
  }

  fun selectTab(tabName: String) {
    preferences.saveSelectedTab(tabName)
  }

  fun updateSimulatorInputs(transform: (SimulatorInputs) -> SimulatorInputs) {
    preferences.updateSimulatorInputs(transform)
  }

  fun clearAnalysisHistory() {
    preferences.clearAnalysisHistory()
  }

  private fun stopActiveServicesForLock() {
    FloatingBubbleService.stop(getApplication())
    PilotRuntimeState.setScannerActive(false)
  }

  private fun enforceLocalExpiryNow(): Boolean {
    val current = preferences.activation.value
    if (current.activationCode.isBlank()) {
      _expiryWarningBanner.value = null
      return false
    }
    val now = OuroFirebaseManager.currentEffectiveNowMs(preferences)
    if (current.isActivated && (current.expiresAtMillis <= 0L || current.expiresAtMillis <= now)) {
      val reason = if (current.expiresAtMillis > 0L) {
        "Tu licencia venció el ${OuroFirebaseManager.formatExpiryDate(current.expiresAtMillis)}. Renueva para reactivar el acceso."
      } else {
        "Tu licencia no tiene una fecha de vencimiento válida (expiresAt)."
      }
      stopActiveServicesForLock()
      preferences.lockActivationExpired(current.activationCode, reason, current.expiresAtMillis)
      _expiryWarningBanner.value = null
      _activationUiStatus.value = ActivationUiStatus.Locked(
        code = current.activationCode,
        title = OuroFirebaseManager.EXPIRED_TITLE,
        message = reason,
        showWhatsAppCta = true
      )
      return true
    }
    if (current.isActivated && current.expiresAtMillis > now) {
      _expiryWarningBanner.value = OuroFirebaseManager.buildExpiryWarningBanner(current.expiresAtMillis, now)
    }
    return false
  }

  fun startLicenseWatchdog() {
    revalidateLicenseOnResume()
    if (licenseClockWatchJob?.isActive != true) {
      licenseClockWatchJob = viewModelScope.launch {
        while (isActive) {
          val current = preferences.activation.value
          if (current.isActivated) {
            if (enforceLocalExpiryNow()) {
              delay(OuroFirebaseManager.LICENSE_CLOCK_CHECK_INTERVAL_MS)
              continue
            }
            val now = OuroFirebaseManager.currentEffectiveNowMs(preferences)
            val remainingMs = (current.expiresAtMillis - now).coerceAtLeast(0L)
            val waitMs = remainingMs.coerceIn(1_000L, OuroFirebaseManager.LICENSE_CLOCK_CHECK_INTERVAL_MS)
            delay(waitMs)
          } else {
            delay(OuroFirebaseManager.LICENSE_CLOCK_CHECK_INTERVAL_MS)
          }
        }
      }
    }
    if (licenseOnlineWatchJob?.isActive != true) {
      licenseOnlineWatchJob = viewModelScope.launch {
        while (isActive) {
          delay(OuroFirebaseManager.LICENSE_ONLINE_REVALIDATE_INTERVAL_MS)
          if (preferences.activation.value.activationCode.isNotBlank()) {
            revalidateLicenseOnResume()
          }
        }
      }
    }
  }

  fun stopLicenseWatchdog() {
    licenseClockWatchJob?.cancel()
    licenseClockWatchJob = null
    licenseOnlineWatchJob?.cancel()
    licenseOnlineWatchJob = null
  }

  fun revalidateLicenseOnResume() {
    val current = preferences.activation.value
    if (current.activationCode.isBlank() || isRevalidatingLicense) return
    enforceLocalExpiryNow()

    isRevalidatingLicense = true
    viewModelScope.launch {
      try {
        when (val result = activationRepository.revalidateStoredLicense()) {
          is ActivationResult.Activated -> {
            _expiryWarningBanner.value = OuroFirebaseManager.buildExpiryWarningBanner(result.expiresAtMillis)
            _activationUiStatus.value = ActivationUiStatus.Success(result.code)
          }
          is ActivationResult.Locked -> {
            stopActiveServicesForLock()
            _expiryWarningBanner.value = null
            _activationUiStatus.value = ActivationUiStatus.Locked(
              code = result.code,
              title = result.title,
              message = result.message,
              showWhatsAppCta = result.showWhatsAppCta
            )
          }
          is ActivationResult.Invalid -> {
            stopActiveServicesForLock()
            _expiryWarningBanner.value = null
            _activationUiStatus.value = ActivationUiStatus.Error(result.message)
          }
          is ActivationResult.Error, null -> Unit
        }
      } finally {
        isRevalidatingLicense = false
      }
    }
  }

  fun submitActivationCode(code: String, phone: String) {
    if (_activationUiStatus.value is ActivationUiStatus.Loading) return
    _activationUiStatus.value = ActivationUiStatus.Loading
    viewModelScope.launch {
      when (val result = activationRepository.validateAndActivate(code, phone)) {
        is ActivationResult.Activated -> {
          _expiryWarningBanner.value = OuroFirebaseManager.buildExpiryWarningBanner(result.expiresAtMillis)
          _activationUiStatus.value = ActivationUiStatus.Success(result.code)
        }
        is ActivationResult.Locked -> {
          stopActiveServicesForLock()
          _expiryWarningBanner.value = null
          _activationUiStatus.value = ActivationUiStatus.Locked(
            code = result.code,
            title = result.title,
            message = result.message,
            showWhatsAppCta = result.showWhatsAppCta
          )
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
    _expiryWarningBanner.value = null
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
    val pickupMeters = kotlin.math.round(pickupKm * 1000.0).toInt()
    val tripMeters = kotlin.math.round(tripKm * 1000.0).toInt()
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
