package com.example.engine

import com.example.data.PilotConfig
import com.example.data.TariffMode
import java.text.Normalizer
import java.util.Calendar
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
  val rawSummary: String = "",
  val hasMultipleStops: Boolean = false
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
    val reason: String,
    val minimumFloor: Int = 0,
    val seekMaxCap: Boolean = false,
    val mandatoryMaxCap: Boolean = false,
    val isMultipleStops: Boolean = false,
    val isShortTrip: Boolean = false
  ) : EvaluationDecision()

  data class Reject(
    override val metrics: RideMetrics,
    val reason: String
  ) : EvaluationDecision()
}

data class EffectiveTariff(
  val mode: TariffMode,
  val isAutoPeak: Boolean,
  val activeSlotLabel: String?,
  val baseMinimumFloor: Int,
  val minimumFloor: Int,
  val seekMaxCap: Boolean
)

data class CorridorMinimum(val label: String, val amount: Int)

object RideEvaluator {

  private val DELIVERY_KEYWORDS = listOf(
    "envio", "envios", "paquete", "paqueteria", "mensajeria", "domicilio",
    "encomienda", "entrega", "flete", "carga", "delivery", "package", "courier"
  )

  private val AIRPORT_KEYWORDS = listOf(
    "aeropuerto", "airport", "terminal aerea", "eldorado", "el dorado",
    "jose maria cordova", "alfonso bonilla", "ernesto cortissoz",
    "palonegro", "palo negro", "aeropuerto de bucaramanga", "aeropuerto bucaramanga"
  )

  private val STOP_KEYWORDS = listOf(
    "parada", "paradas", "stop", "stops", "escala", "escalas", "punto intermedio"
  )

  private val PIEDECUESTA_KEYWORDS = listOf("piedecuesta")
  private val GIRON_KEYWORDS = listOf("giron")
  private val BUCARAMANGA_KEYWORDS = listOf("bucaramanga", "bga", "cabecera", "provenza", "real de minas", "sotomayor")
  private val FLORIDA_KEYWORDS = listOf("floridablanca", "florida", "canaveral")

  private val DISTANCE_TOKEN_REGEX = Regex(
    """(\d+(?:[.,]\d+)?)\s*(?:kms?|kil[oó]metros?)\b|(\d{1,3}(?:[.,]\d{3})+|\d+(?:[.,]\d+)?)\s*m(?:ts?|trs|etros?)?\b"""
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
    requireTripDistance: Boolean = false,
    nowMinuteOfDay: Int = currentMinuteOfDay()
  ): EvaluationDecision {
    val metrics = calculateMetrics(offer.pickupMeters, offer.tripMeters, offer.offeredFare)
    val combinedRouteText = "${offer.pickupText} ${offer.destinationText} ${offer.rawSummary}"

    // 0. Tope absoluto de recogida: nunca mirar, ofertar ni aceptar > 2000 m
    if (metrics.pickupMeters > HARD_MAX_PICKUP_M) {
      return EvaluationDecision.Reject(
        metrics,
        "Recogida ${metrics.pickupMeters} m > tope absoluto $HARD_MAX_PICKUP_M m"
      )
    }

    // 1. Blocked zones check (siempre primero, incluso sobre destinos prioritarios)
    val matchedZone = findBlockedZone(offer, config)
    if (matchedZone != null) {
      return EvaluationDecision.Reject(metrics, "Zona bloqueada: $matchedZone")
    }

    // 1b. Optional target sector / destination heading filter
    if (config.targetSector.isNotBlank() && !matchesTargetSector(offer, config.targetSector)) {
      return EvaluationDecision.Reject(metrics, "Destino fuera de sector: ${config.targetSector.trim()}")
    }

    // 2. Passenger-only (exclude delivery/packages)
    if (config.soloPersonas && (offer.isDeliveryOrPackage || containsDeliveryKeyword(combinedRouteText))) {
      return EvaluationDecision.Reject(metrics, "Solo personas (envío o paquete)")
    }

    val hasMultipleStops = offer.hasMultipleStops || offer.stopsCount >= 1

    // 3. Exclude trips with stops
    if (config.excluirParadas && (hasMultipleStops || containsStopKeyword(offer.rawSummary))) {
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

    val isPriorityDest = matchesPriorityZone(offer, config)
    val isAirportDestination = isAirportDestination(offer)
    val corridorMin = resolveCorridorMinimum(offer, config)
    val corridorFloor = corridorMin?.amount ?: 0
    val priorityFloor = if (isPriorityDest) config.priorityMinFare.coerceAtLeast(0) else 0
    val rawPriorityDirectMin = if (isPriorityDest) config.priorityDirectAcceptMin.coerceAtLeast(0) else 0
    val priorityDirectAcceptMin = if (rawPriorityDirectMin > 0) maxOf(rawPriorityDirectMin, priorityFloor) else 0
    val isHighValueAirport =
      (offer.offeredFare >= config.tarifaEspecialAeropuerto ||
        (containsAirportKeyword(combinedRouteText) && offer.offeredFare >= config.tarifaEspecialAeropuerto)) &&
        offer.offeredFare >= maxOf(corridorFloor, priorityFloor)

    // 8. Distance limits: tope absoluto 2.000 m y barrera dinámica min(2000, X + 1000)
    val maxPickupMeters = computeMaxPickupMeters(offer, config)
    if (metrics.pickupMeters > maxPickupMeters) {
      return EvaluationDecision.Reject(
        metrics,
        if (isPriorityDest) {
          "Recogida prioritaria ${metrics.pickupMeters} m > $maxPickupMeters m"
        } else {
          "Recogida ${metrics.pickupMeters} m > $maxPickupMeters m"
        }
      )
    }
    if (!isHighValueAirport && !isAirportDestination && !isPriorityDest) {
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

    val isShortTrip = isShortTripMaxCap(metrics.tripMeters)

    if (isHighValueAirport && !hasMultipleStops) {
      return EvaluationDecision.AcceptQuickClick(
        metrics = metrics,
        isHighValueAirport = true,
        reason = "Tarifa especial aeropuerto/alto valor ($${offer.offeredFare})"
      )
    }

    // 9b. Destino prioritario: si monto >= aceptar_directo_min acepta directo (salvo paradas o viaje corto <=1.5 km)
    if (isPriorityDest &&
      priorityDirectAcceptMin > 0 &&
      offer.offeredFare >= priorityDirectAcceptMin &&
      !hasMultipleStops &&
      !isShortTrip
    ) {
      return EvaluationDecision.AcceptQuickClick(
        metrics = metrics,
        isHighValueAirport = isAirportDestination,
        reason = "Destino prioritario: acepta directo ($${offer.offeredFare} ≥ $${priorityDirectAcceptMin})"
      )
    }

    // 10. Piso base (<=1000 m: solo dejada; >1000 m hasta 2000 m: recogida + dejada), Pico/Valle y mínimos de corredor
    val tariff = computeEffectiveTariff(
      tripMeters = metrics.tripMeters,
      config = config,
      nowMinuteOfDay = nowMinuteOfDay,
      pickupMeters = metrics.pickupMeters
    )
    val requiredByKm = tariff.baseMinimumFloor
    val multipleStopsFloor = if (hasMultipleStops) config.minFareMultipleStops.coerceAtLeast(0) else 0
    val effectiveMinimumFloor = maxOf(tariff.minimumFloor, corridorFloor, priorityFloor, multipleStopsFloor)
    val targetFare = roundUpToHundred(maxOf(requiredByKm, effectiveMinimumFloor))

    // Omitir sin ofertar solo cuando la oferta está muy por debajo del margen mínimo (> maxUnderbidSkipPercent, def. 20%)
    // En viajes cortos y corredores/aeropuerto/prioritarios se prioriza contraoferta al mayor valor permitido.
    val skipPercent = config.maxUnderbidSkipPercent.coerceIn(0, 90)
    if (skipPercent > 0 &&
      targetFare > 0 &&
      !isShortTrip &&
      corridorFloor == 0 &&
      priorityFloor == 0 &&
      !hasMultipleStops
    ) {
      val minAcceptableForCounter = roundUpToHundred(
        ((effectiveMinimumFloor.takeIf { it > 0 } ?: targetFare) * ((100 - skipPercent) / 100.0)).roundToInt()
      )
      if (offer.offeredFare < minAcceptableForCounter) {
        return EvaluationDecision.Reject(
          metrics,
          "Oferta muy baja ($${offer.offeredFare} < $${minAcceptableForCounter}, -$skipPercent% del margen)"
        )
      }
    }

    val isMandatoryPeakShort = isMandatoryPeakShortPickup(metrics.pickupMeters, tariff.mode) &&
      corridorFloor == 0 &&
      priorityFloor == 0 &&
      !hasMultipleStops
    val forceMandatoryMaxCap = (isShortTrip || isMandatoryPeakShort) &&
      corridorFloor == 0 &&
      priorityFloor == 0 &&
      !hasMultipleStops

    return when {
      offer.offeredFare < targetFare -> {
        val reason = when {
          hasMultipleStops && multipleStopsFloor > 0 && effectiveMinimumFloor == multipleStopsFloor ->
            "Múltiples paradas: mín $${multipleStopsFloor}, buscar tope máx"
          hasMultipleStops ->
            "Múltiples paradas: contraoferta máx (obj $${targetFare})"
          corridorMin != null && targetFare == corridorFloor ->
            "Contraoferta ${corridorMin.label} mín $${targetFare}"
          isPriorityDest && priorityFloor > 0 && targetFare == priorityFloor ->
            "Destino prioritario mín $${targetFare} (buscar tope máx)"
          isShortTrip ->
            "Viaje corto ≤${SHORT_TRIP_MAX_M} m: tope máx (obj $${targetFare})"
          isMandatoryPeakShort ->
            "Pico ≤${PRIORITY_SHORT_PICKUP_M} m obligatorio: tope máx (obj $${targetFare})"
          effectiveMinimumFloor > 0 ->
            "Contraoferta $${targetFare} (piso $${effectiveMinimumFloor} · ${metrics.valuePerKm.roundToInt()} $/km)"
          else ->
            "Contraoferta $${targetFare} (${metrics.valuePerKm.roundToInt()} < ${config.valorMinimoKm} $/km)"
        }
        EvaluationDecision.CounterOffer(
          metrics = metrics,
          targetFare = targetFare,
          reason = reason,
          minimumFloor = effectiveMinimumFloor,
          seekMaxCap = true,
          mandatoryMaxCap = forceMandatoryMaxCap,
          isMultipleStops = hasMultipleStops,
          isShortTrip = isShortTrip
        )
      }
      isShortTrip || hasMultipleStops || (tariff.seekMaxCap && !isHighValueAirport) -> {
        val peakTarget = maxOf(targetFare, offer.offeredFare)
        EvaluationDecision.CounterOffer(
          metrics = metrics,
          targetFare = peakTarget,
          reason = when {
            hasMultipleStops && effectiveMinimumFloor > 0 ->
              "Múltiples paradas: buscar tope máx ≥ $${effectiveMinimumFloor}"
            hasMultipleStops ->
              "Múltiples paradas: buscar tope máx"
            isShortTrip ->
              "Viaje corto ≤${SHORT_TRIP_MAX_M} m: contraoferta a tope máx"
            isMandatoryPeakShort ->
              "Pico ≤${PRIORITY_SHORT_PICKUP_M} m obligatorio: buscar tope máx"
            else ->
              "Pico/Lluvia: buscar tope ≥ $${effectiveMinimumFloor}"
          },
          minimumFloor = effectiveMinimumFloor,
          seekMaxCap = true,
          mandatoryMaxCap = forceMandatoryMaxCap,
          isMultipleStops = hasMultipleStops,
          isShortTrip = isShortTrip
        )
      }
      else -> {
        EvaluationDecision.AcceptQuickClick(
          metrics = metrics,
          isHighValueAirport = isAirportDestination || isPriorityDest,
          reason = if (corridorMin != null) {
            "Cumple mínimo ${corridorMin.label} ($${offer.offeredFare})"
          } else if (isPriorityDest) {
            "Cumple piso prioritario ($${offer.offeredFare})"
          } else if (isAirportDestination) {
            "Cumple tarifa aeropuerto ($${offer.offeredFare})"
          } else {
            "Cumple tarifa (${metrics.valuePerKm.roundToInt()} $/km)"
          }
        )
      }
    }
  }

  fun currentMinuteOfDay(): Int {
    val cal = Calendar.getInstance()
    return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
  }

  fun computeEffectiveTariff(
    tripMeters: Int,
    config: PilotConfig,
    nowMinuteOfDay: Int = currentMinuteOfDay(),
    pickupMeters: Int = 0
  ): EffectiveTariff {
    val safeTrip = tripMeters.coerceAtLeast(0)
    val safePickup = pickupMeters.coerceAtLeast(0)
    val billableMeters = if (safePickup > BILLABLE_PICKUP_THRESHOLD_M) safePickup + safeTrip else safeTrip
    val baseFloor = if (safeTrip > 0) {
      ((billableMeters.toDouble() / 1000.0) * config.valorMinimoKm.toDouble()).roundToInt()
    } else {
      0
    }
    val matchingSlot = if (config.autoPeakScheduleEnabled) {
      config.peakSlots.firstOrNull { it.enabled && it.containsMinute(nowMinuteOfDay) }
    } else {
      null
    }
    val isPeak = config.tariffMode == TariffMode.PEAK_RAIN || matchingSlot != null
    val isAutoPeak = config.tariffMode != TariffMode.PEAK_RAIN && matchingSlot != null
    val effectiveFloor = if (baseFloor <= 0) {
      0
    } else {
      when {
        isPeak -> (baseFloor * ((100 + config.peakExtraPercent.coerceIn(0, 100)) / 100.0)).roundToInt()
        config.valleyToleranceEnabled && config.valleyToleranceCop > 0 ->
          (baseFloor - config.valleyToleranceCop.coerceAtLeast(0)).coerceAtLeast(1000)
        config.valleyToleranceEnabled ->
          (baseFloor * ((100 - config.valleyTolerancePercent.coerceIn(0, 50)) / 100.0)).roundToInt().coerceAtLeast(1000)
        else -> baseFloor
      }
    }
    return EffectiveTariff(
      mode = if (isPeak) TariffMode.PEAK_RAIN else TariffMode.VALLEY,
      isAutoPeak = isAutoPeak,
      activeSlotLabel = matchingSlot?.label,
      baseMinimumFloor = baseFloor,
      minimumFloor = effectiveFloor,
      seekMaxCap = isPeak
    )
  }

  fun isMandatoryPeakShortPickup(pickupMeters: Int, mode: TariffMode): Boolean {
    return mode == TariffMode.PEAK_RAIN && pickupMeters in 0..PRIORITY_SHORT_PICKUP_M
  }

  fun isShortTripMaxCap(tripMeters: Int): Boolean {
    return tripMeters in 1..SHORT_TRIP_MAX_M
  }

  fun computeMinAllowedCap(
    minimumFloor: Int,
    offeredFare: Int,
    mandatoryMaxCap: Boolean = false
  ): Int {
    if (mandatoryMaxCap) return maxOf(1000, offeredFare)
    return if (minimumFloor > 0) {
      maxOf(1000, minimumFloor, offeredFare)
    } else {
      maxOf(1000, offeredFare + 1)
    }
  }

  fun canFallbackToDirectAccept(
    decision: EvaluationDecision.CounterOffer,
    blockedByFloor: Boolean
  ): Boolean {
    if (decision.isMultipleStops || decision.isShortTrip || blockedByFloor) return false
    return decision.minimumFloor > 0 && decision.metrics.fare >= decision.minimumFloor
  }

  private const val DEFAULT_MAX_CAP_PROBE_FARE = 300_000L

  fun computeMaxCapProbeFare(targetFare: Int, offeredFare: Int): Int {
    val base = maxOf(targetFare, offeredFare, 5000).toLong()
    return roundUpToHundred(maxOf(base * 3L, DEFAULT_MAX_CAP_PROBE_FARE).coerceAtMost(500_000L).toInt())
  }

  fun matchesTargetSector(offer: RideOffer, targetSector: String): Boolean {
    val tokens = targetSector
      .split(',', ';')
      .map { normalizeText(it) }
      .filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return true
    val destinationScope = if (offer.destinationText.isNotBlank()) {
      normalizeText(offer.destinationText)
    } else {
      normalizeText("${offer.pickupText} ${offer.rawSummary}")
    }
    return tokens.any { token -> destinationScope.contains(token) }
  }

  fun findBlockedZone(offer: RideOffer, config: PilotConfig): String? {
    if (config.blockedZones.isEmpty()) return null
    val normalizedCombined = normalizeText("${offer.pickupText} ${offer.destinationText} ${offer.rawSummary}")
    return config.blockedZones.firstOrNull { zone ->
      val normZone = normalizeText(zone)
      normZone.isNotEmpty() && normalizedCombined.contains(normZone)
    }
  }

  fun matchesPriorityZone(offer: RideOffer, config: PilotConfig): Boolean {
    if (config.priorityZones.isEmpty()) return false
    val destinationScope = if (offer.destinationText.isNotBlank()) {
      normalizeText(offer.destinationText)
    } else {
      normalizeText(offer.rawSummary)
    }
    if (destinationScope.isBlank()) return false
    return config.priorityZones.any { raw ->
      val token = normalizeText(raw)
      if (token.isEmpty()) return@any false
      if (token == "aeropuerto" && containsAirportKeyword(destinationScope)) {
        true
      } else {
        destinationScope.contains(token)
      }
    }
  }

  fun isAirportDestination(offer: RideOffer): Boolean {
    return containsAirportKeyword(offer.destinationText) ||
      (offer.destinationText.isBlank() && containsAirportKeyword(offer.rawSummary))
  }

  private fun containsAnyWord(normalizedText: String, keywords: List<String>): Boolean {
    if (normalizedText.isBlank()) return false
    return keywords.any { kw -> Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(normalizedText) }
  }

  fun resolveCorridorMinimum(offer: RideOffer, config: PilotConfig): CorridorMinimum? {
    if (isAirportDestination(offer)) {
      val isDestMode = config.targetSector.isNotBlank()
      val fare = if (isDestMode) config.airportMinFareDestination else config.airportMinFareNormal
      return fare.takeIf { it > 0 }?.let {
        CorridorMinimum(if (isDestMode) "Aeropuerto (A destino)" else "Aeropuerto", it)
      }
    }
    val pickupNorm = normalizeText(offer.pickupText)
    val destNorm = normalizeText(offer.destinationText)
    val summaryNorm = normalizeText(offer.rawSummary)
    val noEndpointText = pickupNorm.isBlank() && destNorm.isBlank()

    val hasGironPickup = containsAnyWord(pickupNorm, GIRON_KEYWORDS)
    val hasGironDest = containsAnyWord(destNorm, GIRON_KEYWORDS)
    if ((hasGironPickup xor hasGironDest) || (noEndpointText && containsAnyWord(summaryNorm, GIRON_KEYWORDS))) {
      return config.minFareGiron.takeIf { it > 0 }?.let { CorridorMinimum("Girón", it) }
    }

    val hasPiedecuestaPickup = containsAnyWord(pickupNorm, PIEDECUESTA_KEYWORDS)
    val hasPiedecuestaDest = containsAnyWord(destNorm, PIEDECUESTA_KEYWORDS)
    val hasBga = containsAnyWord(pickupNorm, BUCARAMANGA_KEYWORDS) ||
      containsAnyWord(destNorm, BUCARAMANGA_KEYWORDS) ||
      (noEndpointText && containsAnyWord(summaryNorm, BUCARAMANGA_KEYWORDS))
    val hasFlorida = containsAnyWord(pickupNorm, FLORIDA_KEYWORDS) ||
      containsAnyWord(destNorm, FLORIDA_KEYWORDS) ||
      (noEndpointText && containsAnyWord(summaryNorm, FLORIDA_KEYWORDS))
    if (((hasPiedecuestaPickup xor hasPiedecuestaDest) ||
        (noEndpointText && containsAnyWord(summaryNorm, PIEDECUESTA_KEYWORDS))) &&
      (hasBga || !hasFlorida)
    ) {
      return config.minFarePiedecuestaBga.takeIf { it > 0 }?.let { CorridorMinimum("Piedecuesta ↔ BGA", it) }
    }
    return null
  }

  fun computeMaxPickupMeters(offer: RideOffer, config: PilotConfig): Int {
    val barrier = config.recogidaMaximaM.coerceAtLeast(0)
    val dynamicMax = minOf(HARD_MAX_PICKUP_M, barrier + EXTRA_PICKUP_MARGIN_M)
    if (matchesPriorityZone(offer, config)) {
      return minOf(config.priorityMaxPickupM.coerceAtLeast(0), HARD_MAX_PICKUP_M)
    }
    if (offer.offeredFare >= config.tarifaEspecialAeropuerto) {
      return HARD_MAX_PICKUP_M
    }
    return dynamicMax
  }

  fun isV2DistanceException(offer: RideOffer, config: PilotConfig): Boolean {
    val matchesSector = config.targetSector.isNotBlank() &&
      matchesTargetSector(offer, config.targetSector)
    return matchesPriorityZone(offer, config) || isAirportDestination(offer) || matchesSector
  }

  const val PRIORITY_SHORT_PICKUP_M = 700
  const val BILLABLE_PICKUP_THRESHOLD_M = 1000
  const val SHORT_PICKUP_M = 1500
  const val SHORT_TRIP_MAX_M = 1500
  const val HARD_MAX_PICKUP_M = 2000
  const val EXTRA_PICKUP_MARGIN_M = 1000
  const val FEED_SCROLL_STOP_PICKUP_M = 4000
  const val MAX_FEED_DOWN_SCROLL_STEPS = 3

  fun shouldSilentlySkipFeedPickup(offer: RideOffer, config: PilotConfig): Boolean {
    if (offer.pickupMeters > HARD_MAX_PICKUP_M) return true
    if (findBlockedZone(offer, config) != null) return true
    if (config.targetSector.isNotBlank() && !matchesTargetSector(offer, config.targetSector)) {
      return true
    }
    val maxPickup = computeMaxPickupMeters(offer, config)
    return offer.pickupMeters > maxPickup
  }

  fun shouldStopDownwardScroll(
    visiblePickupMeters: List<Int>,
    downScrollSteps: Int,
    maxDownScrollSteps: Int = MAX_FEED_DOWN_SCROLL_STEPS,
    hasVisibleAirportDestination: Boolean = false
  ): Boolean {
    if (downScrollSteps >= maxDownScrollSteps) return true
    if (hasVisibleAirportDestination) return false
    val validPickups = visiblePickupMeters.filter { it > 0 }
    if (validPickups.isEmpty()) return false
    return validPickups.any { it > FEED_SCROLL_STOP_PICKUP_M }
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
    val currencyRegex = Regex("""(?:col\s*\$|cop\s*\$?|\$)?\s*(\d{1,3}(?:[.,]\d{3})+|\d{4,7})""", RegexOption.IGNORE_CASE)
    val searchTexts = texts + texts.zipWithNext { a, b -> "$a $b" }
    for (raw in searchTexts) {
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
