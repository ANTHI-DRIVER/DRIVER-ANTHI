package com.example.engine

import com.example.data.PilotConfig
import java.text.Normalizer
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

  private val DISTANCE_TOKEN_REGEX = Regex(
    """(\d+(?:[.,]\d+)?)\s*(?:km|kil[oó]metros?)\b|(\d{1,3}(?:[.,]\d{3})+|\d+(?:[.,]\d+)?)\s*m(?:ts|etros)?\b"""
  )

  private val THOUSANDS_INT_REGEX = Regex("""\d{1,3}(?:[.,]\d{3})+""")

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
   * Parses distance strings like "1.5 km", "1,5 km", "850 m", "1.500 m", "1200m" into meters.
   */
  fun parseDistanceToMeters(raw: String): Int? {
    return extractAllDistancesToMeters(raw).firstOrNull()
  }

  /**
   * Extracts all distance tokens from a single string in order of appearance.
   */
  fun extractAllDistancesToMeters(raw: String): List<Int> {
    val trimmed = raw.trim().lowercase()
    if (trimmed.isEmpty()) return emptyList()
    return DISTANCE_TOKEN_REGEX.findAll(trimmed).mapNotNull { match ->
      val kmPart = match.groupValues[1]
      if (kmPart.isNotEmpty()) {
        val km = kmPart.replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
        return@mapNotNull (km * 1000.0).roundToInt()
      }
      val mPart = match.groupValues[2]
      if (mPart.isNotEmpty()) {
        if (THOUSANDS_INT_REGEX.matches(mPart)) {
          return@mapNotNull mPart.replace(Regex("""[^\d]"""), "").toIntOrNull()
        }
        val meters = mPart.replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
        return@mapNotNull meters.roundToInt()
      }
      null
    }.toList()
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

  fun evaluate(
    offer: RideOffer,
    config: PilotConfig,
    requireTripDistance: Boolean = false
  ): EvaluationDecision {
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

    // 7. When evaluating the opened card, require destination/route distance from map/route block
    if (requireTripDistance && metrics.tripMeters <= 0) {
      return EvaluationDecision.Reject(metrics, "No se leyó distancia al destino")
    }

    val isHighValueAirport =
      offer.offeredFare >= config.tarifaEspecialAeropuerto ||
        (containsAirportKeyword(combinedRouteText) && offer.offeredFare >= config.tarifaEspecialAeropuerto)

    // 8. Distance limits (bypassed if special high-value / airport fare is met)
    if (!isHighValueAirport) {
      val maxPickupMeters = minOf(config.recogidaMaximaM, 3000)
      if (metrics.pickupMeters > maxPickupMeters) {
        return EvaluationDecision.Reject(
          metrics,
          "Recogida ${metrics.pickupMeters} m > $maxPickupMeters m"
        )
      }
      if (metrics.tripMeters > config.trayectoMaximoM ||
        (metrics.tripMeters > 0 && metrics.totalMeters > config.trayectoMaximoM)
      ) {
        val combinedOrTrip = maxOf(metrics.tripMeters, metrics.totalMeters)
        return EvaluationDecision.Reject(
          metrics,
          "Distancia $combinedOrTrip m > ${config.trayectoMaximoM} m"
        )
      }
    }

    // 9. Valid fare check
    if (offer.offeredFare <= 0) {
      return EvaluationDecision.Reject(
        metrics,
        "Tarifa inválida ($${offer.offeredFare})"
      )
    }

    if (isHighValueAirport) {
      return EvaluationDecision.AcceptQuickClick(
        metrics = metrics,
        isHighValueAirport = true,
        reason = "Tarifa especial aeropuerto/alto valor ($${offer.offeredFare})"
      )
    }

    // 10. Cálculo directo por kilómetros reales (recogida + distancia hasta el destino) * valor/km configurado
    val requiredByKm = if (metrics.totalMeters > 0) {
      ((metrics.totalMeters.toDouble() / 1000.0) * config.valorMinimoKm.toDouble()).roundToInt()
    } else {
      config.tarifaMinima
    }
    val targetFare = roundUpToHundred(maxOf(config.tarifaMinima, requiredByKm))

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

  private val MAX_FARE_LIMIT_KEYWORDS = listOf(
    "tarifa maxima", "precio maximo", "valor maximo", "monto maximo", "maximo permitido",
    "maxima permitida", "max fare", "maximum fare", "no puede superar", "no debe superar",
    "no puedes ofrecer mas", "supera el limite", "excede el limite",
    "maximo col", "maximo cop", "maximo $", "hasta col", "hasta cop", "hasta $"
  )

  fun containsMaxFareLimitHint(text: String): Boolean {
    val norm = normalizeText(text)
    if (MAX_FARE_LIMIT_KEYWORDS.any { norm.contains(it) }) return true
    return (norm.contains("max") || norm.contains("limite")) &&
      (norm.contains("tarifa") || norm.contains("precio") || norm.contains("monto") ||
        norm.contains("oferta") || norm.contains("$") || norm.contains("col") || norm.contains("cop"))
  }

  /**
   * Extracts the maximum allowed counteroffer fare from on-screen validation messages.
   * Returns a positive currency amount strictly below [targetFare] (or matching cap) if found.
   */
  fun parseMaxAllowedFare(texts: List<String>, targetFare: Int): Int? {
    val candidates = mutableListOf<Int>()
    val currencyRegex = Regex("""(?:col\s*\$|\$)?\s*(\d{1,3}(?:[.,]\d{3})+|\d{4,7})""")
    for (raw in texts) {
      if (!containsMaxFareLimitHint(raw)) continue
      currencyRegex.findAll(raw).forEach { match ->
        val parsed = parseCurrency(match.groupValues[1])
        if (parsed != null && parsed in 1000..targetFare) {
          candidates.add(parsed)
        }
      }
    }
    // Prefer the largest explicit cap < targetFare, or == targetFare if none strictly smaller
    return candidates.filter { it < targetFare }.maxOrNull() ?: candidates.maxOrNull()
  }

  private fun roundUpToHundred(value: Int): Int {
    if (value <= 0) return 0
    val remainder = value % 100
    return if (remainder == 0) value else value + (100 - remainder)
  }
}
