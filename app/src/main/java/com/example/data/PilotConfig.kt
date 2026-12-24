package com.example.data

enum class VehicleMode(val label: String) {
  CARRO("Carro"),
  MOTO("Moto")
}

enum class TariffMode(val label: String, val shortLabel: String) {
  PEAK_RAIN("Pico / Lluvia", "PICO"),
  VALLEY("Hora Valle", "VALLE")
}

data class PeakTimeSlot(
  val id: String,
  val label: String,
  val startHour: Int,
  val startMinute: Int,
  val endHour: Int,
  val endMinute: Int,
  val enabled: Boolean = true
) {
  fun startTotalMinutes(): Int = startHour.coerceIn(0, 23) * 60 + startMinute.coerceIn(0, 59)
  fun endTotalMinutes(): Int = endHour.coerceIn(0, 23) * 60 + endMinute.coerceIn(0, 59)

  fun containsMinute(minuteOfDay: Int): Boolean {
    val start = startTotalMinutes()
    val end = endTotalMinutes()
    if (start == end) return false
    return if (start < end) {
      minuteOfDay in start until end
    } else {
      minuteOfDay >= start || minuteOfDay < end
    }
  }

  fun formatStart(): String = "%02d:%02d".format(startHour.coerceIn(0, 23), startMinute.coerceIn(0, 59))
  fun formatEnd(): String = "%02d:%02d".format(endHour.coerceIn(0, 23), endMinute.coerceIn(0, 59))
}

data class PilotConfig(
  val vehicleMode: VehicleMode = VehicleMode.CARRO,
  val recogidaMaximaM: Int = DEFAULT_RECOGIDA_MAX_M,
  val trayectoMaximoM: Int = DEFAULT_TRAYECTO_MAX_M,
  val valorMinimoKm: Int = DEFAULT_VALOR_MIN_KM,
  val calificacionMinima: Double = DEFAULT_CALIFICACION_MINIMA,
  val minimoViajesPasajero: Int = DEFAULT_MINIMO_VIAJES,
  val tarifaEspecialAeropuerto: Int = DEFAULT_TARIFA_AEROPUERTO,
  val excluirParadas: Boolean = true,
  val excluirNota: Boolean = false,
  val soloPersonas: Boolean = true,
  val vozTtsActiva: Boolean = true,
  val blockedZones: Set<String> = emptySet(),
  val targetSector: String = "",
  val tariffMode: TariffMode = TariffMode.VALLEY,
  val peakExtraPercent: Int = DEFAULT_PEAK_EXTRA_PERCENT,
  val valleyToleranceEnabled: Boolean = false,
  val valleyTolerancePercent: Int = DEFAULT_VALLEY_TOLERANCE_PERCENT,
  val valleyToleranceCop: Int = DEFAULT_VALLEY_TOLERANCE_COP,
  val autoPeakScheduleEnabled: Boolean = false,
  val peakSlots: List<PeakTimeSlot> = defaultPeakSlots(),
  val minFarePiedecuestaBga: Int = DEFAULT_MIN_FARE_PIEDECUESTA_BGA,
  val minFareGiron: Int = DEFAULT_MIN_FARE_GIRON,
  val airportMinFareNormal: Int = DEFAULT_AIRPORT_MIN_FARE_NORMAL,
  val airportMinFareDestination: Int = DEFAULT_AIRPORT_MIN_FARE_DESTINATION,
  val minFareMultipleStops: Int = DEFAULT_MIN_FARE_MULTIPLE_STOPS,
  val priorityZones: Set<String> = DEFAULT_PRIORITY_ZONES,
  val priorityMaxPickupM: Int = DEFAULT_PRIORITY_MAX_PICKUP_M,
  val priorityMinFare: Int = DEFAULT_PRIORITY_MIN_FARE,
  val priorityDirectAcceptMin: Int = DEFAULT_PRIORITY_DIRECT_ACCEPT_MIN,
  val maxUnderbidSkipPercent: Int = DEFAULT_MAX_UNDERBID_SKIP_PERCENT
) {
  companion object {
    const val DEFAULT_RECOGIDA_MAX_M = 1000
    const val DEFAULT_TRAYECTO_MAX_M = 20000
    const val DEFAULT_VALOR_MIN_KM = 2500
    const val DEFAULT_CALIFICACION_MINIMA = 4.0
    const val DEFAULT_MINIMO_VIAJES = 10
    const val DEFAULT_TARIFA_AEROPUERTO = 120000
    const val DEFAULT_AIRPORT_COUNTER_OFFER = 55000
    const val DEFAULT_AIRPORT_MIN_FARE_NORMAL = 55000
    const val DEFAULT_AIRPORT_MIN_FARE_DESTINATION = 45000
    const val DEFAULT_MIN_FARE_PIEDECUESTA_BGA = 35000
    const val DEFAULT_MIN_FARE_GIRON = 25000
    const val DEFAULT_MIN_FARE_MULTIPLE_STOPS = 0
    val DEFAULT_PRIORITY_ZONES: Set<String> = setOf("aeropuerto")
    const val DEFAULT_PRIORITY_MAX_PICKUP_M = 2000
    const val DEFAULT_PRIORITY_MIN_FARE = 40000
    const val DEFAULT_PRIORITY_DIRECT_ACCEPT_MIN = 45000
    const val DEFAULT_PEAK_EXTRA_PERCENT = 0
    const val DEFAULT_VALLEY_TOLERANCE_PERCENT = 10
    const val DEFAULT_VALLEY_TOLERANCE_COP = 0
    const val DEFAULT_MAX_UNDERBID_SKIP_PERCENT = 20

    fun defaultPeakSlots(): List<PeakTimeSlot> = listOf(
      PeakTimeSlot("morning", "Mañana", 6, 0, 9, 0, enabled = true),
      PeakTimeSlot("noon", "Mediodía", 11, 30, 14, 0, enabled = true),
      PeakTimeSlot("evening", "Tarde / Noche", 17, 0, 20, 30, enabled = true)
    )
  }
}

data class ActivationState(
  val isActivated: Boolean = false,
  val activationCode: String = "",
  val activationPhone: String = "",
  val appScope: String = "",
  val expiresAtMillis: Long = 0L,
  val activatedAtMillis: Long = 0L,
  val isExpiredOrLocked: Boolean = false,
  val lockReason: String = ""
)
