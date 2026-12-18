package com.example.engine

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ScanActionType {
  ACCEPTED,
  COUNTEROFFER,
  REJECTED,
  LOCKOUT,
  RESUMED,
  INFO
}

data class ScanLogEntry(
  val id: Long,
  val timestampText: String,
  val actionType: ScanActionType,
  val title: String,
  val detail: String
)

data class SessionStats(
  val scanned: Int = 0,
  val accepted: Int = 0,
  val counterOffered: Int = 0,
  val rejected: Int = 0,
  val lockouts: Int = 0
)

class NoDisponibleLockoutController(
  private val lockoutDurationMs: Long = DEFAULT_LOCKOUT_MS,
  private val debounceDurationMs: Long = DEFAULT_DEBOUNCE_MS,
  private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
  private var lockoutUntilMs: Long = 0L
  private var lastActionAtMs: Long = 0L
  private var lastOfferFingerprint: String = ""
  private var lastFingerprintAtMs: Long = 0L

  fun triggerNoDisponibleLockout(): Long {
    val now = clockMs()
    lockoutUntilMs = now + lockoutDurationMs
    return lockoutDurationMs
  }

  fun remainingLockoutMs(): Long {
    val remaining = lockoutUntilMs - clockMs()
    return if (remaining > 0L) remaining else 0L
  }

  fun isLockedOut(): Boolean = remainingLockoutMs() > 0L

  fun clearLockout() {
    lockoutUntilMs = 0L
  }

  fun shouldDebounce(fingerprint: String): Boolean {
    val now = clockMs()
    if (now - lastActionAtMs < debounceDurationMs) {
      return true
    }
    if (fingerprint.isNotBlank() &&
      fingerprint == lastOfferFingerprint &&
      now - lastFingerprintAtMs < FINGERPRINT_COOLDOWN_MS
    ) {
      return true
    }
    return false
  }

  fun markActionExecuted(fingerprint: String) {
    val now = clockMs()
    lastActionAtMs = now
    lastOfferFingerprint = fingerprint
    lastFingerprintAtMs = now
  }

  fun resetDebounce() {
    lastActionAtMs = 0L
    lastOfferFingerprint = ""
    lastFingerprintAtMs = 0L
  }

  companion object {
    const val DEFAULT_LOCKOUT_MS = 30_000L
    const val DEFAULT_DEBOUNCE_MS = 350L
    const val FINGERPRINT_COOLDOWN_MS = 4_500L
  }
}

class TripAcceptanceGuard(
  private val debounceDurationMs: Long = DEFAULT_DEBOUNCE_MS,
  private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
  private var locked: Boolean = false
  private var lastTriggeredAtMs: Long = Long.MIN_VALUE

  @Synchronized
  fun tryAcquire(): Boolean {
    if (locked) return false
    val now = clockMs()
    if (lastTriggeredAtMs != Long.MIN_VALUE && now - lastTriggeredAtMs < debounceDurationMs) {
      return false
    }
    locked = true
    lastTriggeredAtMs = now
    return true
  }

  @Synchronized
  fun reset(clearDebounce: Boolean = true) {
    locked = false
    if (clearDebounce) {
      lastTriggeredAtMs = Long.MIN_VALUE
    }
  }

  companion object {
    const val DEFAULT_DEBOUNCE_MS = 10_000L
  }
}

object PilotRuntimeState {
  const val STATUS_PAUSED_FOR_TRIP = "PAUSADO_POR_VIAJE"

  val lockoutController = NoDisponibleLockoutController()
  val acceptanceGuard = TripAcceptanceGuard()

  private val _scannerActive = MutableStateFlow(false)
  val scannerActive: StateFlow<Boolean> = _scannerActive.asStateFlow()

  private val _pausedForTrip = MutableStateFlow(false)
  val pausedForTrip: StateFlow<Boolean> = _pausedForTrip.asStateFlow()

  private val _bubbleRunning = MutableStateFlow(false)
  val bubbleRunning: StateFlow<Boolean> = _bubbleRunning.asStateFlow()

  private val _accessibilityConnected = MutableStateFlow(false)
  val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

  private val _lockoutRemainingMs = MutableStateFlow(0L)
  val lockoutRemainingMs: StateFlow<Long> = _lockoutRemainingMs.asStateFlow()

  private val _statusHeadline = MutableStateFlow("En espera")
  val statusHeadline: StateFlow<String> = _statusHeadline.asStateFlow()

  private val _stats = MutableStateFlow(SessionStats())
  val stats: StateFlow<SessionStats> = _stats.asStateFlow()

  private val _logs = MutableStateFlow<List<ScanLogEntry>>(emptyList())
  val logs: StateFlow<List<ScanLogEntry>> = _logs.asStateFlow()

  private var logSequence = 0L

  fun setScannerActive(active: Boolean) {
    if (active) {
      _pausedForTrip.value = false
      acceptanceGuard.reset()
      lockoutController.resetDebounce()
      _scannerActive.value = true
      _statusHeadline.value = "Escaneando ofertas"
    } else {
      _scannerActive.value = false
      if (!_pausedForTrip.value) {
        _statusHeadline.value = "Escáner pausado"
      }
    }
  }

  fun pauseForTrip(detail: String = "Esperando autorización manual para reanudar") {
    _pausedForTrip.value = true
    _scannerActive.value = false
    _statusHeadline.value = STATUS_PAUSED_FOR_TRIP
    appendLog(ScanActionType.INFO, STATUS_PAUSED_FOR_TRIP, detail)
  }

  fun toggleScanner(): Boolean {
    val next = !_scannerActive.value
    setScannerActive(next)
    return next
  }

  fun setBubbleRunning(running: Boolean) {
    _bubbleRunning.value = running
    if (!running) {
      _pausedForTrip.value = false
      acceptanceGuard.reset()
      _scannerActive.value = false
      _statusHeadline.value = "Burbuja detenida"
    }
  }

  fun setAccessibilityConnected(connected: Boolean) {
    _accessibilityConnected.value = connected
  }

  fun triggerNoDisponibleLockout(): Long {
    val ms = lockoutController.triggerNoDisponibleLockout()
    _lockoutRemainingMs.value = ms
    _statusHeadline.value = "NO DISPONIBLE · Pausa 30s"
    _stats.value = _stats.value.copy(lockouts = _stats.value.lockouts + 1)
    appendLog(
      ScanActionType.LOCKOUT,
      "NO DISPONIBLE detectado",
      "Bloqueo automático de 30000 ms activo"
    )
    return ms
  }

  fun refreshLockoutRemaining(): Long {
    val remaining = lockoutController.remainingLockoutMs()
    _lockoutRemainingMs.value = remaining
    if (remaining == 0L && _scannerActive.value && _statusHeadline.value.startsWith("NO DISPONIBLE")) {
      _statusHeadline.value = "Escaneando ofertas"
    }
    return remaining
  }

  fun recordDecision(decision: EvaluationDecision, confirmedDetail: String) {
    val currentStats = _stats.value
    when (decision) {
      is EvaluationDecision.AcceptQuickClick -> {
        _stats.value = currentStats.copy(
          scanned = currentStats.scanned + 1,
          accepted = currentStats.accepted + 1
        )
        _statusHeadline.value = "Viaje aceptado"
        appendLog(ScanActionType.ACCEPTED, "Aceptado · $${decision.metrics.fare}", confirmedDetail)
      }

      is EvaluationDecision.CounterOffer -> {
        _stats.value = currentStats.copy(
          scanned = currentStats.scanned + 1,
          counterOffered = currentStats.counterOffered + 1
        )
        _statusHeadline.value = "Contraoferta $${decision.targetFare}"
        appendLog(
          ScanActionType.COUNTEROFFER,
          "Contraoferta $${decision.targetFare}",
          confirmedDetail
        )
      }

      is EvaluationDecision.Reject -> {
        _stats.value = currentStats.copy(
          scanned = currentStats.scanned + 1,
          rejected = currentStats.rejected + 1
        )
        _statusHeadline.value = "Oferta descartada"
        appendLog(ScanActionType.REJECTED, "Descartado · $${decision.metrics.fare}", confirmedDetail)
      }
    }
  }

  fun recordResumeAfterRating() {
    if (_pausedForTrip.value) return
    lockoutController.clearLockout()
    _lockoutRemainingMs.value = 0L
    _scannerActive.value = true
    _statusHeadline.value = "Escaneo reanudado"
    appendLog(
      ScanActionType.RESUMED,
      "Viaje finalizado y calificado",
      "Escaneo automático reanudado"
    )
  }

  fun appendLog(type: ScanActionType, title: String, detail: String) {
    val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    val entry = ScanLogEntry(
      id = ++logSequence,
      timestampText = formatter.format(Date()),
      actionType = type,
      title = title,
      detail = detail
    )
    _logs.value = (listOf(entry) + _logs.value).take(40)
  }
}
