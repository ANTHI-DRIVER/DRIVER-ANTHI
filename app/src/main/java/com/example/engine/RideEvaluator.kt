package com.example.engine

import com.example.data.PilotConfig
import java.text.Normalizer
import kotlin.math.ceil
import kotlin.math.roundToInt

data class RideOffer(
  val idFingerprint: String,
  val pickupMeters: Int,
  val tripMeters: Int,
  val offeredFare: Int,
  val rating: Double? = null,
  val passengerTrips: Int? = null,
  val stopsCount: Int = 0,
  val noteText: String? = null,
  val isDeliveryOrPackage: Boolean = false,
  val pickupText: String = "",
  val destinationText: String = "",
  val rawSummary: String = ""
)

data class RideMetrics(
  val pickupMeters: Int,
  val tripMeters: Int,
  val totalMeters: Int,
  val fare: Int,
  val valuePerKm: Double
)

sealed class EvaluationDecision {
  abstract val metrics: RideMetrics

  data class AcceptQuickClick(
    override val metrics: RideMetrics,
    val isHighValueAirport: Boolean,
    val reason: String
  ) : EvaluationDecision()

  data class CounterOffer(
    override val metrics: RideMetrics,
    val targetFare: Int,
    val reason: String
  ) : EvaluationDecision()

  data class Reject(
    override val metrics: RideMetrics,
    val reason: String
  ) : EvaluationDecision()
}

object RideEvaluator {

  private val DELIVERY_KEYWORDS = listOf(
    "envio", "envios", "paquete", "paqueteria", "mensajeria", "domicilio",
    "encomienda", "entrega", "flete", "carga", "delivery", "package", "courier"
  )

  private val AIRPORT_KEYWORDS = listOf(
    "aeropuerto", "airport", "terminal aerea", "eldorado", "el dorado",
    "jose maria cordova", "alfonso bonilla", "ernesto cortissoz", "palonegro"
  )

  private val STOP_KEYWORDS = listOf(
    "parada", "paradas", "stop", "stops", "escala", "escalas", "punto intermedio"
  )

  fun calculateMetrics(pickupMeters: Int, tripMeters: Int, fare: Int): RideMetrics {
    val safePickup = pickupMeters.coerceAtLeast(0)
    val safeTrip = tripMeters.coerceAtLeast(0)
    val totalMeters = safePickup + safeTrip
    val valuePerKm = if (totalMeters > 0) {
      (fare.toDouble() / totalMeters.toDouble()) * 1000.0
    } else {
      0.0
    }
    return RideMetrics(
      pickupMeters = safePickup,
      tripMeters = safeTrip,
      totalMeters = totalMeters,
      fare = fare.coerceAtLeast(0),
      valuePerKm = valuePerKm
    )
  }

  /**
   * Parses distance strings like "1.5 km", "1,5 km", "850 m", "1200m" into meters (km * 1000).
   */
  fun parseDistanceToMeters(raw: String): Int? {
    val normalized = raw.trim().lowercase().replace(',', '.')
    val kmMatch = Regex("""(\d+(?:\.\d+)?)\s*k(?:m|il[oó]metros?)?\b""").find(normalized)
    if (kmMatch != null) {
      val km = kmMatch.groupValues[1].toDoubleOrNull() ?: return null
      return (km * 1000.0).roundToInt()
    }
    val mMatch = Regex("""(\d+(?:\.\d+)?)\s*m(?:ts|etros)?\b""").find(normalized)
    if (mMatch != null) {
      val meters = mMatch.groupValues[1].toDoubleOrNull() ?: return null
      return meters.roundToInt()
    }
    return null
  }

  /**
   * Parses currency strings like "$12.500", "COP 15,000", "120000" into integer currency units.
   */
  fun parseCurrency(raw: String): Int? {
    val cleaned = raw.replace(Regex("""[^\d]"""), "")
    if (cleaned.isEmpty()) return null
    return cleaned.toIntOrNull()
  }

  fun normalizeText(input: String): String {
    val decomposed = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
    return decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "").trim()
  }

  fun containsDeliveryKeyword(text: String): Boolean {
    val norm = normalizeText(text)
    return DELIVERY_KEYWORDS.any { keyword ->
      Regex("""\b${Regex.escape(keyword)}\b""").containsMatchIn(norm)
    }
  }

  fun containsAirportKeyword(text: String): Boolean {
    val norm = normalizeText(text)
    return AIRPORT_KEYWORDS.any { norm.contains(it) }
  }

  fun containsStopKeyword(text: String): Boolean {
    val norm = normalizeText(text)
    return STOP_KEYWORDS.any { keyword ->
      Regex("""\b${Regex.escape(keyword)}\b""").containsMatchIn(norm)
    }
  }

  fun evaluate(offer: RideOffer, config: PilotConfig): EvaluationDecision {
    val metrics = calculateMetrics(offer.pickupMeters, offer.tripMeters, offer.offeredFare)
    val combinedRouteText = "${offer.pickupText} ${offer.destinationText} ${offer.rawSummary}"

    // 1. Blocked zones check
    val normalizedCombined = normalizeText(combinedRouteText)
    val matchedZone = config.blockedZones.firstOrNull { zone ->
      val normZone = normalizeText(zone)
      normZone.isNotEmpty() && normalizedCombined.contains(normZone)
    }
    if (matchedZone != null) {
      return EvaluationDecision.Reject(metrics, "Zona bloqueada: $matchedZone")
    }

    // 2. Passenger-only (exclude delivery/packages)
    if (config.soloPersonas && (offer.isDeliveryOrPackage || containsDeliveryKeyword(combinedRouteText))) {
      return EvaluationDecision.Reject(metrics, "Solo personas (envío o paquete)")
    }

    // 3. Exclude trips with stops
    if (config.excluirParadas && (offer.stopsCount > 0 || containsStopKeyword(offer.rawSummary))) {
      return EvaluationDecision.Reject(metrics, "Viaje con paradas")
    }

    // 4. Exclude trips with passenger note/description
    if (config.excluirNota && !offer.noteText.isNullOrBlank()) {
      return EvaluationDecision.Reject(metrics, "Incluye nota del pasajero")
    }

    // 5. Minimum passenger rating
    if (offer.rating != null && offer.rating < config.calificacionMinima) {
      return EvaluationDecision.Reject(
        metrics,
        "Calificación ${"%.1f".format(offer.rating)} < ${"%.1f".format(config.calificacionMinima)}"
      )
    }

    // 6. Minimum passenger trips
    if (offer.passengerTrips != null && offer.passengerTrips < config.minimoViajesPasajero) {
      return EvaluationDecision.Reject(
        metrics,
        "Viajes pasajero ${offer.passengerTrips} < ${config.minimoViajesPasajero}"
      )
    }

    val isHighValueAirport =
      offer.offeredFare >= config.tarifaEspecialAeropuerto ||
        (containsAirportKeyword(combinedRouteText) && offer.offeredFare >= config.tarifaEspecialAeropuerto)

    // 7. Distance limits (bypassed if special high-value / airport fare is met)
    if (!isHighValueAirport) {
      if (metrics.pickupMeters > config.recogidaMaximaM) {
        return EvaluationDecision.Reject(
          metrics,
          "Recogida ${metrics.pickupMeters} m > ${config.recogidaMaximaM} m"
        )
      }
      if (metrics.tripMeters > config.trayectoMaximoM) {
        return EvaluationDecision.Reject(
          metrics,
          "Trayecto ${metrics.tripMeters} m > ${config.trayectoMaximoM} m"
        )
      }
    }

    // 8. Valid fare check (solo rechazar si la tarifa no es válida para contraofertar)
    if (offer.offeredFare <= 0) {
      return EvaluationDecision.Reject(
        metrics,
        "Tarifa inválida ($${offer.offeredFare})"
      )
    }

    // 9. Priorizar contraoferta si la tarifa está por debajo del rango objetivo ($/km o mínima)
    val requiredByKm = if (metrics.totalMeters > 0) {
      ceil((metrics.totalMeters.toDouble() / 1000.0) * config.valorMinimoKm.toDouble()).toInt()
    } else {
      config.tarifaMinima
    }
    val targetFare = roundUpToHundred(maxOf(config.tarifaMinima, requiredByKm))

    if (isHighValueAirport) {
      return EvaluationDecision.AcceptQuickClick(
        metrics = metrics,
        isHighValueAirport = true,
        reason = "Tarifa especial aeropuerto/alto valor ($${offer.offeredFare})"
      )
    }

    return if (offer.offeredFare < targetFare) {
      EvaluationDecision.CounterOffer(
        metrics = metrics,
        targetFare = targetFare,
        reason = "Contraoferta $${targetFare} (${metrics.valuePerKm.roundToInt()} < ${config.valorMinimoKm} $/km)"
      )
    } else {
      EvaluationDecision.AcceptQuickClick(
        metrics = metrics,
        isHighValueAirport = false,
        reason = "Cumple tarifa (${metrics.valuePerKm.roundToInt()} $/km)"
      )
    }
  }

  private fun roundUpToHundred(value: Int): Int {
    if (value <= 0) return 0
    val remainder = value % 100
    return if (remainder == 0) value else value + (100 - remainder)
  }
}
