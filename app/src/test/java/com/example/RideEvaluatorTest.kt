package com.example

import com.example.data.PeakTimeSlot
import com.example.data.PilotConfig
import com.example.data.TariffMode
import com.example.engine.EvaluationDecision
import com.example.engine.NoDisponibleLockoutController
import com.example.engine.RideEvaluator
import com.example.engine.RideOffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideEvaluatorTest {

  @Test
  fun `converts km and meters and computes metros_totales and valor_por_km`() {
    assertEquals(1500, RideEvaluator.parseDistanceToMeters("1.5 km"))
    assertEquals(1250, RideEvaluator.parseDistanceToMeters("1,25 km"))
    assertEquals(850, RideEvaluator.parseDistanceToMeters("850 m"))

    val metrics = RideEvaluator.calculateMetrics(pickupMeters = 1000, tripMeters = 3000, fare = 12000)
    assertEquals(4000, metrics.totalMeters)
    assertEquals(3000.0, metrics.valuePerKm, 0.01)
  }

  @Test
  fun `accepts quick click when fare meets configured valor_por_km`() {
    val config = PilotConfig() // 1000m, 20000m, 2500/km, 4.0*, 10 trips
    val offer = RideOffer(
      idFingerprint = "ok1",
      pickupMeters = 1000,
      tripMeters = 4000, // pickup <= 1000m -> billable 4000m -> min 10000
      offeredFare = 12000, // 2400/km >= 10000 floor
      rating = 4.9,
      passengerTrips = 25
    )

    val decision = RideEvaluator.evaluate(offer, config)
    assertTrue(decision is EvaluationDecision.AcceptQuickClick)
  }

  @Test
  fun `sends counteroffer when filters pass but fare is below valor_por_km`() {
    val config = PilotConfig() // 1000m, 2500/km, 20% max underbid skip
    val offer = RideOffer(
      idFingerprint = "co1",
      pickupMeters = 1000,
      tripMeters = 5000, // pickup <= 1000m -> billable 5000m -> target = 5 * 2500 = 12500
      offeredFare = 10500, // -16% (within 20% margin)
      rating = 4.5,
      passengerTrips = 15
    )

    val decision = RideEvaluator.evaluate(offer, config)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    val co = decision as EvaluationDecision.CounterOffer
    assertEquals(12500, co.targetFare)
    assertTrue(co.seekMaxCap)

    // >20% below expected floor (12500 * 0.80 = 10000) skips without offering
    assertTrue(RideEvaluator.evaluate(offer.copy(offeredFare = 9900), config) is EvaluationDecision.Reject)
  }

  @Test
  fun `evaluates short rides purely by valor_por_km without 8000 floor`() {
    val config = PilotConfig() // valorMinimoKm = 2500, sin piso de 8000
    assertEquals(500, RideEvaluator.parseDistanceToMeters("500 m"))

    val offer = RideOffer(
      idFingerprint = "co_short",
      pickupMeters = 500,
      tripMeters = 1500, // pickup <= 1000m -> billable 1500m -> 3750 -> rounded 3800
      offeredFare = 3500,
      rating = 4.7,
      passengerTrips = 15
    )

    val decision = RideEvaluator.evaluate(offer, config)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    assertEquals(3800, (decision as EvaluationDecision.CounterOffer).targetFare)

    val shortMaxCapOffer = offer.copy(idFingerprint = "ok_short", offeredFare = 6000)
    val shortMaxCapDecision = RideEvaluator.evaluate(shortMaxCapOffer, config) as EvaluationDecision.CounterOffer
    assertTrue(shortMaxCapDecision.seekMaxCap)
    assertTrue(shortMaxCapDecision.mandatoryMaxCap)
    assertTrue(shortMaxCapDecision.isShortTrip)

    val normalLowOffer = offer.copy(idFingerprint = "ok_1600", tripMeters = 1600, offeredFare = 6000)
    assertTrue(RideEvaluator.evaluate(normalLowOffer, config) is EvaluationDecision.AcceptQuickClick)

    val withinHardCeiling = offer.copy(idFingerprint = "margin_ok", pickupMeters = 2000)
    assertFalse(RideEvaluator.evaluate(withinHardCeiling, config.copy(recogidaMaximaM = 2000)) is EvaluationDecision.Reject)
    val overHardCeiling = offer.copy(idFingerprint = "far_pickup", pickupMeters = 2001)
    assertTrue(RideEvaluator.evaluate(overHardCeiling, config.copy(recogidaMaximaM = 2000)) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(overHardCeiling, config.copy(recogidaMaximaM = 2000)))
  }

  @Test
  fun `rejects blocked zones, packages, stops, notes, and low ratings`() {
    val config = PilotConfig(
      excluirParadas = true,
      excluirNota = true,
      soloPersonas = true,
      blockedZones = setOf("Soacha")
    )

    val zoneOffer = RideOffer("z1", 500, 3000, 15000, 4.8, 20, pickupText = "Terminal Soacha")
    assertTrue(RideEvaluator.evaluate(zoneOffer, config) is EvaluationDecision.Reject)

    val pkgOffer = RideOffer("p1", 500, 3000, 15000, 4.8, 20, rawSummary = "Envio paquete pequeño")
    assertTrue(RideEvaluator.evaluate(pkgOffer, config) is EvaluationDecision.Reject)

    val stopOffer = RideOffer("s1", 500, 3000, 15000, 4.8, 20, stopsCount = 2)
    assertTrue(RideEvaluator.evaluate(stopOffer, config) is EvaluationDecision.Reject)

    val noteOffer = RideOffer("n1", 500, 3000, 15000, 4.8, 20, noteText = "Llevo maletas")
    assertTrue(RideEvaluator.evaluate(noteOffer, config) is EvaluationDecision.Reject)

    val lowRatingOffer = RideOffer("r1", 500, 3000, 15000, 3.7, 20)
    assertTrue(RideEvaluator.evaluate(lowRatingOffer, config) is EvaluationDecision.Reject)
  }

  @Test
  fun `high value airport fare overrides distance limits`() {
    val config = PilotConfig() // trayectoMaximoM = 20000, tarifaEspecialAeropuerto = 120000, techo 2000m
    val airportOffer = RideOffer(
      idFingerprint = "air1",
      pickupMeters = 2000,
      tripMeters = 32000,
      offeredFare = 135000,
      rating = 4.9,
      passengerTrips = 18,
      destinationText = "Aeropuerto El Dorado"
    )

    val decision = RideEvaluator.evaluate(airportOffer, config)
    assertTrue(decision is EvaluationDecision.AcceptQuickClick)
    assertTrue((decision as EvaluationDecision.AcceptQuickClick).isHighValueAirport)
    assertTrue(RideEvaluator.evaluate(airportOffer.copy(pickupMeters = 2001), config) is EvaluationDecision.Reject)
  }

  @Test
  fun `no disponible triggers 30000 ms lockout and anti-debounce prevents duplicate actions`() {
    var fakeTime = 10_000L
    val controller = NoDisponibleLockoutController(clockMs = { fakeTime })

    assertFalse(controller.isLockedOut())
    controller.triggerNoDisponibleLockout()
    assertTrue(controller.isLockedOut())
    assertEquals(30_000L, controller.remainingLockoutMs())

    fakeTime += 29_999L
    assertTrue(controller.isLockedOut())
    fakeTime += 1L
    assertFalse(controller.isLockedOut())

    controller.markActionExecuted("offer_1")
    assertTrue(controller.shouldDebounce("offer_1"))
    fakeTime += 5_000L
    assertFalse(controller.shouldDebounce("offer_1"))
  }

  @Test
  fun `parses thousands meters and extracts max allowed fare cap for counteroffer fallback`() {
    assertEquals(1500, RideEvaluator.parseDistanceToMeters("1.500 m"))
    assertEquals(1200, RideEvaluator.parseDistanceToMeters("1,200 m"))

    val maxCap = RideEvaluator.parseMaxAllowedFare(
      listOf("Ofrece tu tarifa", "La tarifa máxima permitida es COL$ 13.500"),
      targetFare = 16000
    )
    assertEquals(13500, maxCap)

    assertEquals(
      17250,
      RideEvaluator.parseMaxAllowedFare(listOf("Tarifa máxima: COL$17250"), targetFare = 20000)
    )
    assertEquals(
      17250,
      RideEvaluator.parseMaxAllowedFare(listOf("Tarifa máxima:", "COL$17250"), targetFare = 20000)
    )

    val noCap = RideEvaluator.parseMaxAllowedFare(
      listOf("Solicitud de viaje", "Recogida 900 m"),
      targetFare = 12000
    )
    assertEquals(null, noCap)
  }

  @Test
  fun `calculates fare strictly from real route km without guessing municipality names`() {
    val config = PilotConfig(valorMinimoKm = 2000)

    // pickup <= 1000 m: solo dejada (9 km * $2.000/km = $18.000)
    val tenKmOffer = RideOffer(
      idFingerprint = "km10",
      pickupMeters = 1000,
      tripMeters = 9000,
      offeredFare = 16000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Calle 30 # 12-10",
      destinationText = "Carrera 27 # 45-20"
    )
    val d10 = RideEvaluator.evaluate(tenKmOffer, config, requireTripDistance = true)
    assertTrue(d10 is EvaluationDecision.CounterOffer)
    assertEquals(18000, (d10 as EvaluationDecision.CounterOffer).targetFare)

    // pickup > 1000 m (1200 m): suma recogida + dejada (12 km * $2.000/km = $24.000)
    val twelveKmOffer = RideOffer(
      idFingerprint = "km12",
      pickupMeters = 1200,
      tripMeters = 10800,
      offeredFare = 19500, // >= 19200 (-20%)
      rating = 4.9,
      passengerTrips = 30,
      pickupText = "Calle 10 # 5-12",
      destinationText = "Cabecera / Calle 10"
    )
    val d12 = RideEvaluator.evaluate(twelveKmOffer, config, requireTripDistance = true)
    assertTrue(d12 is EvaluationDecision.CounterOffer)
    assertEquals(24000, (d12 as EvaluationDecision.CounterOffer).targetFare)
    assertTrue(RideEvaluator.evaluate(twelveKmOffer.copy(offeredFare = 19000), config, requireTripDistance = true) is EvaluationDecision.Reject)

    // Si el detalle abierto no logró leer la distancia hasta el destino (tripMeters == 0), descarta
    val missingTripDetail = RideOffer(
      idFingerprint = "no_trip",
      pickupMeters = 900,
      tripMeters = 0,
      offeredFare = 15000,
      rating = 4.8,
      passengerTrips = 25
    )
    assertTrue(RideEvaluator.evaluate(missingTripDetail, config, requireTripDistance = false) !is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.evaluate(missingTripDetail, config, requireTripDistance = true) is EvaluationDecision.Reject)
  }

  @Test
  fun `distinguishes pickup distance from map destination km and ignores fake k tokens`() {
    assertEquals(listOf(850, 10400), RideEvaluator.extractAllDistancesToMeters("~3 min · 850 m — ~20 min · 10,4 km"))
    assertEquals(emptyList<Int>(), RideEvaluator.extractAllDistancesToMeters("Carrera 15 K · $20k"))

    // Mapa arriba muestra 10,4 km primero y recogida 850 m abajo; knownPickupMeters = 850 evita confusión
    val candidates = listOf(
      com.example.service.DistanceCandidate(meters = 10400, topY = 300, isPickupCue = false, isTripCue = false),
      com.example.service.DistanceCandidate(meters = 850, topY = 900, isPickupCue = false, isTripCue = false)
    )
    val (pickup, trip) = com.example.service.InDriveScreenParser.resolvePickupAndTripMeters(
      candidates = candidates,
      isDetail = true,
      knownPickupMeters = 850
    )
    assertEquals(850, pickup)
    assertEquals(10400, trip)

    // Incluso sin knownPickupMeters, no invierte 10,4 km (mapa arriba) con 850 m (recogida abajo)
    val (pickupNoHint, tripNoHint) = com.example.service.InDriveScreenParser.resolvePickupAndTripMeters(
      candidates = candidates,
      isDetail = true,
      knownPickupMeters = null
    )
    assertEquals(850, pickupNoHint)
    assertEquals(10400, tripNoHint)
  }

  @Test
  fun `airport destination defaults counteroffer to 45000 and optional sector filters heading`() {
    val baseConfig = PilotConfig()
    val airportLow = RideOffer(
      idFingerprint = "air_low",
      pickupMeters = 1000,
      tripMeters = 17000,
      offeredFare = 32000,
      rating = 4.8,
      passengerTrips = 20,
      destinationText = "Aeropuerto Palonegro"
    )
    val airportDecision = RideEvaluator.evaluate(airportLow, baseConfig, requireTripDistance = true)
    assertTrue(airportDecision is EvaluationDecision.CounterOffer)
    assertEquals(55000, (airportDecision as EvaluationDecision.CounterOffer).targetFare)
    val airportDestDecision = RideEvaluator.evaluate(
      airportLow,
      baseConfig.copy(targetSector = "Aeropuerto"),
      requireTripDistance = true
    ) as EvaluationDecision.CounterOffer
    assertEquals(45000, airportDestDecision.targetFare)

    val floridaConfig = baseConfig.copy(targetSector = "Florida")
    val toFlorida = RideOffer(
      idFingerprint = "fl1",
      pickupMeters = 800,
      tripMeters = 4200,
      offeredFare = 12000,
      rating = 4.8,
      passengerTrips = 20,
      destinationText = "Floridablanca Cañaveral"
    )
    val toGiron = toFlorida.copy(idFingerprint = "gi1", destinationText = "Girón Centro")
    assertTrue(RideEvaluator.evaluate(toFlorida, floridaConfig) is EvaluationDecision.AcceptQuickClick)
    assertTrue(RideEvaluator.evaluate(toGiron, floridaConfig) is EvaluationDecision.Reject)
    val gironNoSector = RideEvaluator.evaluate(toGiron, baseConfig) as EvaluationDecision.CounterOffer
    assertEquals(25000, gironNoSector.targetFare)
    assertTrue(RideEvaluator.evaluate(toGiron.copy(offeredFare = 25000), baseConfig) is EvaluationDecision.AcceptQuickClick)
  }

  @Test
  fun `enforces 2000m absolute cap and dynamic margin capped at 2000m`() {
    val baseConfig = PilotConfig() // recogidaMaximaM = 1000 -> min(2000, 1000 + 1000) = 2000 m

    val airportAt2000 = RideOffer(
      idFingerprint = "air_2000",
      pickupMeters = 2000,
      tripMeters = 15000,
      offeredFare = 35000,
      rating = 4.8,
      passengerTrips = 20,
      destinationText = "Aeropuerto Palonegro"
    )
    val airportDecision = RideEvaluator.evaluate(airportAt2000, baseConfig, requireTripDistance = true)
    assertTrue(airportDecision is EvaluationDecision.CounterOffer)
    assertEquals(55000, (airportDecision as EvaluationDecision.CounterOffer).targetFare)
    assertFalse(RideEvaluator.shouldSilentlySkipFeedPickup(airportAt2000, baseConfig))

    val airportOverCap = airportAt2000.copy(
      idFingerprint = "air_2001",
      pickupMeters = 2001,
      tripMeters = 18000,
      destinationText = "Palo Negro"
    )
    val overAirportDecision = RideEvaluator.evaluate(airportOverCap, baseConfig, requireTripDistance = true)
    assertTrue(overAirportDecision is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(airportOverCap, baseConfig))

    val sectorConfig = baseConfig.copy(targetSector = "Florida")
    val sectorAt2000 = RideOffer(
      idFingerprint = "fl_2000",
      pickupMeters = 2000,
      tripMeters = 4000, // pickup > 1000m -> billable 6000m * 2500 = 15000
      offeredFare = 16000,
      rating = 4.8,
      passengerTrips = 20,
      destinationText = "Floridablanca Cañaveral"
    )
    assertTrue(RideEvaluator.evaluate(sectorAt2000, sectorConfig) is EvaluationDecision.AcceptQuickClick)
    val sectorOverCap = sectorAt2000.copy(idFingerprint = "fl_2001", pickupMeters = 2001)
    assertTrue(RideEvaluator.evaluate(sectorOverCap, sectorConfig) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(sectorOverCap, sectorConfig))

    val tightConfig = baseConfig.copy(recogidaMaximaM = 500) // max = 1500 m
    val normal1500 = sectorAt2000.copy(idFingerprint = "n_1500", pickupMeters = 1500, destinationText = "Cabecera")
    assertFalse(RideEvaluator.evaluate(normal1500, tightConfig) is EvaluationDecision.Reject)
    val normal1501 = normal1500.copy(idFingerprint = "n_1501", pickupMeters = 1501)
    assertTrue(RideEvaluator.evaluate(normal1501, tightConfig) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(normal1501, tightConfig))

    val gironConfig = baseConfig.copy(targetSector = "Girón")
    val gironOverCap = normal1500.copy(idFingerprint = "gi_2100", pickupMeters = 2100, offeredFare = 25000, destinationText = "giron centro")
    assertTrue(RideEvaluator.evaluate(gironOverCap, gironConfig) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(gironOverCap, gironConfig))

    val elsewhereClose = normal1500.copy(idFingerprint = "cab_900", pickupMeters = 900, destinationText = "Cabecera")
    assertTrue(RideEvaluator.evaluate(elsewhereClose, gironConfig) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(elsewhereClose, gironConfig))
  }

  @Test
  fun `stops downward scroll once visible pickups exceed 4km or step limit`() {
    assertFalse(RideEvaluator.shouldStopDownwardScroll(listOf(800, 1900, 3400), downScrollSteps = 0))
    assertFalse(RideEvaluator.shouldStopDownwardScroll(listOf(1200, 3800, 4000), downScrollSteps = 1))
    assertTrue(RideEvaluator.shouldStopDownwardScroll(listOf(3200, 4200, 5600), downScrollSteps = 1))
    assertTrue(RideEvaluator.shouldStopDownwardScroll(listOf(4500, 6100), downScrollSteps = 0))
    assertTrue(RideEvaluator.shouldStopDownwardScroll(listOf(1500, 2500), downScrollSteps = 3))
    assertFalse(
      RideEvaluator.shouldStopDownwardScroll(
        listOf(4500, 6100),
        downScrollSteps = 0,
        hasVisibleAirportDestination = true
      )
    )
    assertTrue(
      RideEvaluator.shouldStopDownwardScroll(
        listOf(4500, 6100),
        downScrollSteps = 3,
        hasVisibleAirportDestination = true
      )
    )
  }

  @Test
  fun `pickup within dynamic margin enters counteroffer when below km rate and extracts red max cap`() {
    val config = PilotConfig() // recogidaMaximaM = 1000 (max 2000), valorMinimoKm = 2500
    val nearOffer = RideOffer(
      idFingerprint = "near_12k",
      pickupMeters = 1200, // > 1000m -> sums pickup + trip = 6000m -> target = 15000
      tripMeters = 4800,
      offeredFare = 12500, // >= 12000 (-20%)
      rating = 4.8,
      passengerTrips = 25
    )
    val decision = RideEvaluator.evaluate(nearOffer, config, requireTripDistance = true)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    assertEquals(15000, (decision as EvaluationDecision.CounterOffer).targetFare)
    assertTrue(RideEvaluator.evaluate(nearOffer.copy(offeredFare = 10000), config, requireTripDistance = true) is EvaluationDecision.Reject)

    assertEquals(
      17250,
      RideEvaluator.parseMaxAllowedFare(listOf("Tarifa máxima: COL$17250"), targetFare = 20000)
    )
  }

  @Test
  fun `honors pickup margin plus 1km and sums pickup above 1000m into minimum floor`() {
    val strictConfig = PilotConfig(recogidaMaximaM = 500, valorMinimoKm = 2500) // max 1500
    val priority700 = RideOffer(
      idFingerprint = "prio_700",
      pickupMeters = 700,
      tripMeters = 4000,
      offeredFare = 12000,
      rating = 4.9,
      passengerTrips = 30
    )
    assertFalse(RideEvaluator.evaluate(priority700, strictConfig, requireTripDistance = true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.evaluate(priority700.copy(pickupMeters = 1600), strictConfig, requireTripDistance = true) is EvaluationDecision.Reject)

    val exactOffer = priority700.copy(idFingerprint = "exact_500", pickupMeters = 500, offeredFare = 8000)
    val decision = RideEvaluator.evaluate(exactOffer, strictConfig, requireTripDistance = true)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    val co = decision as EvaluationDecision.CounterOffer
    // pickup <= 1000m: solo dejada -> 4000 / 1000 * $2500 = $10000; $8000 == -20% (permitido)
    assertEquals(10000, co.minimumFloor)
    assertEquals(10000, RideEvaluator.computeMinAllowedCap(co.minimumFloor, exactOffer.offeredFare))
    assertTrue(co.seekMaxCap)

    val wideConfig = PilotConfig(recogidaMaximaM = 2000, valorMinimoKm = 2500)
    val farPickupOffer = exactOffer.copy(idFingerprint = "far_2000", pickupMeters = 2000, offeredFare = 12000)
    val farDecision = RideEvaluator.evaluate(farPickupOffer, wideConfig, requireTripDistance = true) as EvaluationDecision.CounterOffer
    // pickup > 1000m: (2 km + 4 km) * $2500 = $15000; $12000 == -20% (permitido)
    assertEquals(15000, farDecision.minimumFloor)
    assertEquals(15000, farDecision.targetFare)
  }

  @Test
  fun `applies peak rain strict mode with extra percent and seeks max cap`() {
    val peakConfig = PilotConfig(
      recogidaMaximaM = 1000,
      valorMinimoKm = 2500,
      tariffMode = TariffMode.PEAK_RAIN,
      peakExtraPercent = 20
    )
    val offer = RideOffer(
      idFingerprint = "peak_1",
      pickupMeters = 1000, // <= 1000m -> billable 4000m -> base floor 10000, +20% = 12000
      tripMeters = 4000,
      offeredFare = 13000,
      rating = 4.8,
      passengerTrips = 20
    )
    val decision = RideEvaluator.evaluate(offer, peakConfig, requireTripDistance = true)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    val co = decision as EvaluationDecision.CounterOffer
    assertEquals(12000, co.minimumFloor)
    assertTrue(co.seekMaxCap)
    assertEquals(300_000, RideEvaluator.computeMaxCapProbeFare(co.targetFare, offer.offeredFare))
    assertEquals(450_000, RideEvaluator.computeMaxCapProbeFare(150_000, 120_000))
  }

  @Test
  fun `valley tolerance applies only when enabled and auto peak schedule overrides during slot`() {
    val slots = listOf(
      PeakTimeSlot("evening", "Tarde / Noche", 17, 0, 20, 30, enabled = true),
      PeakTimeSlot("night", "Madrugada", 22, 0, 2, 0, enabled = true)
    )
    val valleyStrict = PilotConfig(valorMinimoKm = 2500, valleyToleranceEnabled = false, valleyTolerancePercent = 15)
    assertEquals(10000, RideEvaluator.computeEffectiveTariff(4000, valleyStrict, nowMinuteOfDay = 15 * 60).minimumFloor)

    val valleyFlex = valleyStrict.copy(
      valleyToleranceEnabled = true,
      autoPeakScheduleEnabled = true,
      peakSlots = slots
    )
    val offPeak = RideEvaluator.computeEffectiveTariff(4000, valleyFlex, nowMinuteOfDay = 15 * 60)
    assertEquals(TariffMode.VALLEY, offPeak.mode)
    assertFalse(offPeak.isAutoPeak)
    assertEquals(8500, offPeak.minimumFloor)

    val valley25 = valleyStrict.copy(valleyToleranceEnabled = true, valleyTolerancePercent = 25)
    assertEquals(7500, RideEvaluator.computeEffectiveTariff(4000, valley25, nowMinuteOfDay = 15 * 60).minimumFloor)

    val valleyCop = valleyStrict.copy(valleyToleranceEnabled = true, valleyTolerancePercent = 0, valleyToleranceCop = 2000)
    assertEquals(8000, RideEvaluator.computeEffectiveTariff(4000, valleyCop, nowMinuteOfDay = 15 * 60).minimumFloor)

    val inEveningPeak = RideEvaluator.computeEffectiveTariff(4000, valleyFlex, nowMinuteOfDay = 18 * 60)
    assertEquals(TariffMode.PEAK_RAIN, inEveningPeak.mode)
    assertTrue(inEveningPeak.isAutoPeak)
    assertEquals(10000, inEveningPeak.minimumFloor)
    assertTrue(inEveningPeak.seekMaxCap)

    val inOvernightPeak = RideEvaluator.computeEffectiveTariff(4000, valleyFlex, nowMinuteOfDay = 1 * 60)
    assertEquals(TariffMode.PEAK_RAIN, inOvernightPeak.mode)
    assertTrue(inOvernightPeak.isAutoPeak)
  }

  @Test
  fun `mandatory peak short pickup up to 700m submits highest valid cap while valley keeps floor`() {
    val peakConfig = PilotConfig(
      recogidaMaximaM = 1000,
      valorMinimoKm = 2500,
      tariffMode = TariffMode.PEAK_RAIN,
      peakExtraPercent = 20
    )
    val baseOffer = RideOffer(
      idFingerprint = "pk_100",
      pickupMeters = 100, // <= 1000m -> billable 4000m -> base 10000 + 20% = 12000
      tripMeters = 4000,
      offeredFare = 10000, // >= 9600 (-20%)
      rating = 4.8,
      passengerTrips = 20
    )
    val co100 = RideEvaluator.evaluate(baseOffer, peakConfig, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertTrue(co100.seekMaxCap)
    assertTrue(co100.mandatoryMaxCap)
    assertEquals(12000, co100.minimumFloor)
    assertEquals(10000, RideEvaluator.computeMinAllowedCap(co100.minimumFloor, baseOffer.offeredFare, co100.mandatoryMaxCap))

    val co700 = RideEvaluator.evaluate(baseOffer.copy(pickupMeters = 700, offeredFare = 13000), peakConfig, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertTrue(co700.mandatoryMaxCap)
    assertTrue(co700.seekMaxCap)

    val co701 = RideEvaluator.evaluate(baseOffer.copy(pickupMeters = 701), peakConfig, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertFalse(co701.mandatoryMaxCap)
    // pickup 701m <= 1000m -> billable 4000m -> base 10000 + 20% = 12000
    assertEquals(12000, RideEvaluator.computeMinAllowedCap(co701.minimumFloor, baseOffer.offeredFare, co701.mandatoryMaxCap))

    val autoPeakConfig = PilotConfig(
      valorMinimoKm = 2500,
      tariffMode = TariffMode.VALLEY,
      autoPeakScheduleEnabled = true,
      peakSlots = listOf(PeakTimeSlot("ev", "Tarde", 17, 0, 20, 30, enabled = true))
    )
    val coAuto = RideEvaluator.evaluate(baseOffer, autoPeakConfig, requireTripDistance = true, nowMinuteOfDay = 18 * 60) as EvaluationDecision.CounterOffer
    assertTrue(coAuto.mandatoryMaxCap)

    val valleyConfig = PilotConfig(
      valorMinimoKm = 2500,
      tariffMode = TariffMode.VALLEY,
      valleyToleranceEnabled = true,
      valleyTolerancePercent = 20
    )
    val coValley = RideEvaluator.evaluate(baseOffer.copy(offeredFare = 7000), valleyConfig, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertFalse(coValley.mandatoryMaxCap)
    // billable 4000m * 2500 = 10000; valley floor -20% = 8000; 7000 >= 6400 (-20%)
    assertEquals(8000, RideEvaluator.computeMinAllowedCap(coValley.minimumFloor, 7000, coValley.mandatoryMaxCap))
  }

  @Test
  fun `enforces editable corridor minimums and blocks offers below floor`() {
    val cfg = PilotConfig(valorMinimoKm = 2000, valleyToleranceEnabled = true, valleyTolerancePercent = 20)
    val base = RideOffer("c1", pickupMeters = 500, tripMeters = 10000, offeredFare = 20000, rating = 4.9, passengerTrips = 25)

    // Piedecuesta <-> Bucaramanga: $35.000 por defecto (incluso en valle con tolerancia o calle BGA sin etiqueta)
    val pdcBga = RideEvaluator.evaluate(base.copy(pickupText = "Bucaramanga", destinationText = "Piedecuesta"), cfg, true) as EvaluationDecision.CounterOffer
    assertEquals(35000, pdcBga.minimumFloor)
    assertEquals(35000, pdcBga.targetFare)
    assertEquals(35000, RideEvaluator.computeMinAllowedCap(pdcBga.minimumFloor, base.offeredFare, pdcBga.mandatoryMaxCap))
    assertEquals(35000, (RideEvaluator.evaluate(base.copy(pickupText = "Calle 10 #5-12", destinationText = "Piedecuesta / Centro"), cfg, true) as EvaluationDecision.CounterOffer).minimumFloor)

    // En pico <= 700 m, el corredor NO baja del piso mínimo
    val peakCfg = cfg.copy(tariffMode = TariffMode.PEAK_RAIN)
    val pdcPeak = RideEvaluator.evaluate(base.copy(pickupMeters = 100, pickupText = "Piedecuesta", destinationText = "Bucaramanga"), peakCfg, true) as EvaluationDecision.CounterOffer
    assertFalse(pdcPeak.mandatoryMaxCap)
    assertEquals(35000, RideEvaluator.computeMinAllowedCap(pdcPeak.minimumFloor, base.offeredFare, pdcPeak.mandatoryMaxCap))

    // Girón <-> Bucaramanga y Piedecuesta <-> Girón: $25.000 por defecto
    assertEquals(25000, (RideEvaluator.evaluate(base.copy(pickupText = "Girón", destinationText = "Bucaramanga"), cfg, true) as EvaluationDecision.CounterOffer).minimumFloor)
    assertEquals(25000, (RideEvaluator.evaluate(base.copy(pickupText = "Piedecuesta", destinationText = "Girón"), cfg, true) as EvaluationDecision.CounterOffer).minimumFloor)
    assertTrue(RideEvaluator.evaluate(base.copy(pickupText = "Piedecuesta", destinationText = "Girón", offeredFare = 25000), cfg, true) is EvaluationDecision.AcceptQuickClick)

    // Aeropuerto normal $55.000 vs A destino (targetSector activo) $45.000
    val air = base.copy(destinationText = "Aeropuerto Palonegro", offeredFare = 40000)
    assertEquals(55000, (RideEvaluator.evaluate(air, cfg, true) as EvaluationDecision.CounterOffer).minimumFloor)
    assertEquals(45000, (RideEvaluator.evaluate(air, cfg.copy(targetSector = "Palonegro"), true) as EvaluationDecision.CounterOffer).minimumFloor)

    // Floridablanca / Cañaveral y viajes internos en el mismo municipio: sin regla fija nueva
    assertEquals(null, RideEvaluator.resolveCorridorMinimum(base.copy(pickupText = "Floridablanca", destinationText = "Cañaveral"), cfg))
    assertEquals(null, RideEvaluator.resolveCorridorMinimum(base.copy(pickupText = "Floridablanca", destinationText = "Piedecuesta"), cfg))
    assertEquals(null, RideEvaluator.resolveCorridorMinimum(base.copy(pickupText = "Piedecuesta Centro", destinationText = "Piedecuesta Norte"), cfg))
    assertEquals(null, RideEvaluator.resolveCorridorMinimum(base.copy(pickupText = "Girón Centro", destinationText = "Girón Poblado"), cfg))

    // Valores editables por el conductor
    val custom = cfg.copy(minFarePiedecuestaBga = 40000, minFareGiron = 30000, airportMinFareNormal = 60000, airportMinFareDestination = 50000)
    assertEquals(40000, RideEvaluator.resolveCorridorMinimum(base.copy(pickupText = "Bucaramanga", destinationText = "Piedecuesta"), custom)?.amount)
    assertEquals(30000, RideEvaluator.resolveCorridorMinimum(base.copy(pickupText = "Girón", destinationText = "Bucaramanga"), custom)?.amount)
    assertEquals(60000, RideEvaluator.resolveCorridorMinimum(air, custom)?.amount)
    assertEquals(50000, RideEvaluator.resolveCorridorMinimum(air, custom.copy(targetSector = "Aeropuerto"))?.amount)
  }

  @Test
  fun `detects low balance banner, wallet screen without feed false positives, and safe scroll range`() {
    val parser = com.example.service.InDriveScreenParser
    assertTrue(parser.containsLowBalanceBannerText("Tu saldo es bajo. Auméntalo"))
    assertTrue(parser.containsLowBalanceBannerText("AUMÉNTALO"))
    assertTrue(parser.containsLowBalanceBannerText("Saldo bajo"))
    assertFalse(parser.containsLowBalanceBannerText("Calle 36 #12-10 · COL$ 10.000"))

    // Sábana con banner y pestaña inferior "Cartera" (o destino Efecty) NO debe disparar recuperación
    val feedWithBanner = RideEvaluator.normalizeText("En línea | Tu saldo es bajo. Auméntalo | Solicitudes | Cartera | Ingresos")
    assertFalse(parser.isWalletOrRechargeScreen(feedWithBanner, hasWalletHeaderOrSelectedTab = false))
    val feedToEfecty = RideEvaluator.normalizeText("En línea | Efecty Cabecera | COL$ 10.000 | 800 m | Cartera")
    assertFalse(parser.isWalletOrRechargeScreen(feedToEfecty, hasWalletHeaderOrSelectedTab = false))
    val detailView = RideEvaluator.normalizeText("Solicitud de viaje | Ofrece tu tarifa | Recargar saldo")
    assertFalse(parser.isWalletOrRechargeScreen(detailView, hasWalletHeaderOrSelectedTab = false))

    // Pantallas reales de Cartera / Recarga SÍ disparan recuperación
    val rechargeScreen = RideEvaluator.normalizeText("Recargar saldo | Elige el monto | COL$ 20.000 | PSE")
    assertTrue(parser.isWalletOrRechargeScreen(rechargeScreen, hasWalletHeaderOrSelectedTab = false))
    assertFalse(parser.isOfferDetailView(rechargeScreen, emptyList()))
    val walletTab = RideEvaluator.normalizeText("Cartera | COL$ 1.200 | Auméntalo | Solicitudes")
    assertTrue(parser.isWalletOrRechargeScreen(walletTab, hasWalletHeaderOrSelectedTab = true))
    val ledgerScreen = RideEvaluator.normalizeText("Cartera | Saldo actual | Movimientos | Solicitudes")
    assertTrue(parser.isWalletOrRechargeScreen(ledgerScreen, hasWalletHeaderOrSelectedTab = true))

    // Zona segura de scroll: ~32%..75% y siempre por debajo del banner
    val defaultRange = parser.computeSafeFeedScrollRange(screenHeight = 2400f)!!
    assertEquals(768f, defaultRange.first, 0.5f)
    assertEquals(1800f, defaultRange.second, 0.5f)

    val belowBanner = parser.computeSafeFeedScrollRange(screenHeight = 2400f, bannerBottomY = 900f)!!
    assertTrue(belowBanner.first >= 948f)
    assertEquals(1800f, belowBanner.second, 0.5f)

    assertEquals(null, parser.computeSafeFeedScrollRange(screenHeight = 2400f, bannerBottomY = 1750f))
  }

  @Test
  fun `enforces single-shot trip pause, manual resume, and non-toggling Ocupado detection`() {
    var nowMs = 1_000L
    val guard = com.example.engine.TripAcceptanceGuard(debounceDurationMs = 10_000L) { nowMs }
    assertTrue(guard.tryAcquire())
    assertFalse(guard.tryAcquire())
    nowMs = 25_000L
    assertFalse(guard.tryAcquire())
    guard.reset(clearDebounce = false)
    nowMs = 5_000L
    assertFalse(guard.tryAcquire())
    nowMs = 12_000L
    assertTrue(guard.tryAcquire())
    guard.reset()
    assertTrue(guard.tryAcquire())

    val state = com.example.engine.PilotRuntimeState
    try {
      state.setBubbleRunning(true)
      state.setScannerActive(true)
      state.pauseForTrip("Viaje aceptado")
      assertTrue(state.pausedForTrip.value)
      assertFalse(state.scannerActive.value)
      assertEquals(com.example.engine.PilotRuntimeState.STATUS_PAUSED_FOR_TRIP, state.statusHeadline.value)

      // No auto-reanudar tras calificación ni sobrescribir titular con pausa redundante
      state.recordResumeAfterRating()
      state.setScannerActive(false)
      assertTrue(state.pausedForTrip.value)
      assertFalse(state.scannerActive.value)
      assertEquals("PAUSADO_POR_VIAJE", state.statusHeadline.value)

      // Reanudación únicamente manual
      state.setScannerActive(true)
      assertFalse(state.pausedForTrip.value)
      assertTrue(state.scannerActive.value)
    } finally {
      state.setBubbleRunning(false)
    }

    val parser = com.example.service.InDriveScreenParser
    assertTrue(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("Viaje aceptado | Ir al punto | Cancelar viaje")))
    assertTrue(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("El pasajero aceptó tu oferta | Detalles del viaje")))
    assertTrue(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("He llegado | Juan | Llamar al pasajero")))
    assertFalse(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("Ocupado | En línea | Solicitudes | Recoger en Cabecera | COL$ 10.000")))
    assertFalse(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("Solicitud de viaje | Ofrece tu tarifa | Aceptar COL$ 10.000")))
    assertFalse(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("Oferta rechazada | Solicitudes")))
    assertFalse(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("Recargar saldo | Elige el monto | PSE")))
    assertFalse(parser.isAcceptedOrActiveTripScreen(RideEvaluator.normalizeText("Califica al pasajero | Viaje finalizado")))

    val busy = com.example.service.DriverAvailabilityState.BUSY
    val online = com.example.service.DriverAvailabilityState.ONLINE
    val unknown = com.example.service.DriverAvailabilityState.UNKNOWN
    assertEquals(busy, parser.resolveAvailabilityFromTexts(listOf("ocupado" to true, "en linea" to false)))
    assertEquals(busy, parser.resolveAvailabilityFromTexts(listOf("ocupado" to null)))
    assertEquals(online, parser.resolveAvailabilityFromTexts(listOf("ocupado" to false, "en linea" to true)))
    assertEquals(online, parser.resolveAvailabilityFromTexts(listOf("en linea" to null)))
    assertEquals(unknown, parser.resolveAvailabilityFromTexts(listOf("ocupado" to null, "en linea" to null)))
    assertFalse(parser.shouldClickBusyControl(busy, hasDistinctBusySegment = true))
    assertTrue(parser.shouldClickBusyControl(online, hasDistinctBusySegment = false))
    assertTrue(parser.shouldClickBusyControl(unknown, hasDistinctBusySegment = true))
    assertFalse(parser.shouldClickBusyControl(unknown, hasDistinctBusySegment = false))
  }

  @Test
  fun `filters achievement, bono, promo, and XY progress banners without ride card false positives`() {
    val parser = com.example.service.InDriveScreenParser
    assertTrue(parser.containsLowBalanceBannerText("50% del logro"))
    assertTrue(parser.containsLowBalanceBannerText("Logro semanal"))
    assertTrue(parser.containsLowBalanceBannerText("Tu saldo es bajo. Auméntalo"))
    assertTrue(parser.containsLowBalanceBannerText("Gana un bono de $15.000"))
    assertTrue(parser.containsLowBalanceBannerText("Promoción activa hoy"))
    assertTrue(parser.containsLowBalanceBannerText("0/5"))
    assertTrue(parser.containsLowBalanceBannerText("3/10 viajes"))
    assertTrue(parser.containsLowBalanceBannerText("60% · 3/5"))

    assertFalse(parser.containsLowBalanceBannerText("Droguería 24/7 · Cabecera"))
    assertFalse(parser.containsLowBalanceBannerText("18/12/2026"))
    assertFalse(parser.containsLowBalanceBannerText("A 1/2 cuadra del parque"))
    assertFalse(parser.containsLowBalanceBannerText("Calle 10 # 1/2 · Bonanza"))
    assertFalse(parser.containsLowBalanceBannerText("Barrio El Milagro · COL$ 10.000"))

    // Sábana con banner superior NO dispara pantalla de logro/promo
    val feedWithLogro = RideEvaluator.normalizeText("En línea | 50% del logro | 2/5 | Solicitudes | COL$ 10.000")
    assertFalse(parser.isAchievementOrPromoScreen(feedWithLogro, hasPromoHeaderOrSelectedTab = false, hasActiveFeedHeader = true))
    assertFalse(parser.isAchievementOrPromoScreen(feedWithLogro, hasPromoHeaderOrSelectedTab = true, hasActiveFeedHeader = true))

    // Pantalla abierta de logro / promo SÍ dispara recuperación (y nunca detalle/viaje activo)
    val logroScreen = RideEvaluator.normalizeText("Logros | 2/5 viajes | 50% del logro | Faltan 3 viajes")
    assertTrue(parser.isAchievementOrPromoScreen(logroScreen, hasPromoHeaderOrSelectedTab = true, hasActiveFeedHeader = false))
    val logroDetail = RideEvaluator.normalizeText("Detalles del logro | 2/5 | Términos y condiciones")
    assertTrue(parser.isAchievementOrPromoScreen(logroDetail))
    assertFalse(parser.isOfferDetailView(logroDetail, emptyList()))
    val promoScreen = RideEvaluator.normalizeText("Promociones | Bono de $20.000")
    assertTrue(parser.isAchievementOrPromoScreen(promoScreen, hasPromoHeaderOrSelectedTab = true, hasActiveFeedHeader = false))
    assertFalse(parser.isAchievementOrPromoScreen(RideEvaluator.normalizeText("Solicitud de viaje | Detalles del logro | Aceptar")))
    assertFalse(parser.isAchievementOrPromoScreen(RideEvaluator.normalizeText("Viaje aceptado | Mis logros | Cancelar viaje")))
  }

  @Test
  fun `sanitizes and normalizes required activation phone numbers`() {
    val mgr = com.example.data.OuroFirebaseManager
    assertTrue(mgr.isPhoneEmpty(""))
    assertTrue(mgr.isPhoneEmpty("+"))
    assertTrue(mgr.isPhoneEmpty("+57"))
    assertEquals("", mgr.normalizePhone("+57"))
    assertEquals("+573001234567", mgr.sanitizePhoneInput("+57+57 300-123-4567"))
    assertEquals("+573001234567", mgr.sanitizePhoneInput("+57573001234567"))
    assertEquals("+13055551234", mgr.sanitizePhoneInput("+57+1 (305) 555-1234"))
    assertEquals("+573001234567", mgr.normalizePhone("300 123 4567"))
    assertEquals("+573001234567", mgr.normalizePhone("+573001234567"))
    assertEquals("+573001234567", mgr.normalizePhone("00573001234567"))
    assertEquals("+584121234567", mgr.normalizePhone("+584121234567"))
    assertEquals(null, mgr.normalizePhone("+5730012"))
    assertEquals(null, mgr.normalizePhone("+57300abc"))
  }

  @Test
  fun `detects multiple stops and avoids transit landmark or duplicate false positives`() {
    val parser = com.example.service.InDriveScreenParser
    fun detect(vararg texts: String) = parser.detectRouteStops(texts.map { it to "" })

    // Positivos por conteo, etiquetas, marcadores A/B/C, cadenas y 3+ direcciones
    assertTrue(detect("1 parada", "Calle 36 #12-10", "Carrera 27 #45-20").let { it.hasMultipleStops && it.stopsCount == 1 })
    assertTrue(detect("+1 parada").hasMultipleStops)
    assertTrue(detect("2 paradas adicionales").let { it.hasMultipleStops && it.stopsCount == 2 })
    assertTrue(detect("2 stops").let { it.hasMultipleStops && it.stopsCount == 2 })
    assertTrue(detect("2 destinos").let { it.hasMultipleStops && it.stopsCount == 1 })
    assertTrue(detect("Parada 1", "Parada 2").let { it.hasMultipleStops && it.stopsCount == 2 })
    assertTrue(detect("Parada intermedia").hasMultipleStops)
    assertTrue(detect("Múltiples paradas").hasMultipleStops)
    assertTrue(detect("Destino 2").hasMultipleStops)
    assertTrue(detect("Parada").hasMultipleStops)
    assertTrue(detect("A", "Calle 36 #12-10", "B", "Carrera 27 #45-20", "C", "Av 15 #10-20").let { it.hasMultipleStops && it.stopsCount == 1 })
    assertTrue(detect("Calle 36 #12-10", "Carrera 27 #45-20", "Diagonal 15 #50-30").let { it.hasMultipleStops && it.stopsCount == 1 })
    assertTrue(detect("Cabecera → Centro → Provenza").let { it.hasMultipleStops && it.stopsCount == 1 })

    // Positivos por viewId estructural y 3+ puntos de ruta
    val byMarkerId = parser.detectRouteStops(listOf("" to "sinet.startup.inDriver:id/intermediate_stop_icon"))
    assertTrue(byMarkerId.hasMultipleStops && byMarkerId.stopsCount == 1)
    val byThreeRouteIds = parser.detectRouteStops(
      listOf(
        "CC Cacique" to "pkg:id/pickup_address",
        "Parque San Pío" to "pkg:id/route_point_address",
        "CC Megamall" to "pkg:id/destination_address"
      )
    )
    assertTrue(byThreeRouteIds.hasMultipleStops && byThreeRouteIds.stopsCount == 1)

    // Negativos: viaje normal A->B, duplicados mapa/tarjeta, negaciones y paraderos de bus
    assertFalse(detect("A", "Calle 36 #12-10", "B", "Carrera 27 #45-20", "Juan Carlos", "4.9 (20 viajes)", "COL$12.000", "Efectivo").hasMultipleStops)
    assertFalse(detect("Calle 36 #12-10", "Cll 36 #12-10, Bucaramanga", "Carrera 27 #45-20", "Cra 27 #45-20, Cabecera").hasMultipleStops)
    assertFalse(detect("0 paradas").hasMultipleStops)
    assertFalse(detect("Sin paradas").hasMultipleStops)
    assertFalse(detect("Parada Metrolínea Provenza", "Carrera 27 #45-20").hasMultipleStops)
    assertFalse(detect("Parada de bus Cabecera", "Calle 36 #12-10").hasMultipleStops)
    assertFalse(detect("Barrio La Parada", "Centro").hasMultipleStops)
    assertFalse(detect("1 destino").hasMultipleStops)
    assertFalse(detect("Agregar parada").hasMultipleStops)
    assertFalse(detect("Nota: te espero en la parada frente a la Calle 45 #20-10", "Calle 36 #12-10", "Carrera 27 #45-20").hasMultipleStops)
    val twoRouteIdsWithSubtitle = parser.detectRouteStops(
      listOf(
        "CC Cacique" to "pkg:id/pickup_address",
        "Bucaramanga" to "pkg:id/pickup_subtitle",
        "CC Megamall" to "pkg:id/destination_address"
      )
    )
    assertFalse(twoRouteIdsWithSubtitle.hasMultipleStops)
  }

  @Test
  fun `disables direct accept and forces max cap counteroffer for multiple stops`() {
    val offer = RideOffer(
      idFingerprint = "ms1",
      pickupMeters = 500,
      tripMeters = 4000,
      offeredFare = 20000, // cumple ampliamente $2.000/km
      rating = 4.9,
      passengerTrips = 25,
      hasMultipleStops = true
    )

    // Con excluirParadas = true sigue rechazando incluso si stopsCount == 0
    assertTrue(RideEvaluator.evaluate(offer, PilotConfig(excluirParadas = true), true) is EvaluationDecision.Reject)

    // Con excluirParadas = false, NO acepta directo aunque cumpla km, corredor o aeropuerto especial
    val valleyCfg = PilotConfig(excluirParadas = false, tariffMode = TariffMode.VALLEY, valorMinimoKm = 2000)
    val kmDecision = RideEvaluator.evaluate(offer, valleyCfg, true) as EvaluationDecision.CounterOffer
    assertTrue(kmDecision.seekMaxCap)
    assertTrue(kmDecision.isMultipleStops)
    assertFalse(kmDecision.mandatoryMaxCap)
    assertFalse(RideEvaluator.canFallbackToDirectAccept(kmDecision, blockedByFloor = false))

    val corridorOffer = offer.copy(pickupText = "Piedecuesta", destinationText = "Girón", offeredFare = 25000)
    val corridorDecision = RideEvaluator.evaluate(corridorOffer, valleyCfg, true) as EvaluationDecision.CounterOffer
    assertTrue(corridorDecision.seekMaxCap && corridorDecision.isMultipleStops)
    assertEquals(25000, corridorDecision.minimumFloor)

    val highAirport = offer.copy(destinationText = "Aeropuerto Palonegro", offeredFare = 135000)
    val airportDecision = RideEvaluator.evaluate(highAirport, valleyCfg, true) as EvaluationDecision.CounterOffer
    assertTrue(airportDecision.seekMaxCap && airportDecision.isMultipleStops)

    // Piso configurado para paradas múltiples manda incluso en hora pico <= 700 m
    val floorCfg = PilotConfig(
      excluirParadas = false,
      tariffMode = TariffMode.PEAK_RAIN,
      valorMinimoKm = 2000,
      minFareMultipleStops = 28000
    )
    val peakMulti = RideEvaluator.evaluate(offer.copy(pickupMeters = 100, offeredFare = 15000), floorCfg, true) as EvaluationDecision.CounterOffer
    assertEquals(28000, peakMulti.minimumFloor)
    assertEquals(28000, peakMulti.targetFare)
    assertFalse(peakMulti.mandatoryMaxCap)
    assertEquals(28000, RideEvaluator.computeMinAllowedCap(peakMulti.minimumFloor, 15000, peakMulti.mandatoryMaxCap))

    // Un viaje normal en pico SÍ mantiene el fallback a aceptación directa si cumple piso y no fue bloqueado
    val normalPeak = RideEvaluator.evaluate(
      offer.copy(hasMultipleStops = false, stopsCount = 0, pickupMeters = 800, offeredFare = 12000),
      PilotConfig(excluirParadas = false, tariffMode = TariffMode.PEAK_RAIN, valorMinimoKm = 2000),
      true
    ) as EvaluationDecision.CounterOffer
    assertFalse(normalPeak.isMultipleStops)
    assertTrue(RideEvaluator.canFallbackToDirectAccept(normalPeak, blockedByFloor = false))
    assertFalse(RideEvaluator.canFallbackToDirectAccept(normalPeak, blockedByFloor = true))
  }

  @Test
  fun `normalizes distance units forces short trips to max cap and enforces hard 2km pickup ceiling`() {
    // Normalización de unidades metro/mts/kms/kilómetros sin falsos positivos con 'k'
    assertEquals(300, RideEvaluator.parseDistanceToMeters("300 metro"))
    assertEquals(1500, RideEvaluator.parseDistanceToMeters("1.500 metros"))
    assertEquals(850, RideEvaluator.parseDistanceToMeters("850 mts"))
    assertEquals(1200, RideEvaluator.parseDistanceToMeters("1200mt"))
    assertEquals(1500, RideEvaluator.parseDistanceToMeters("1,5 km"))
    assertEquals(2000, RideEvaluator.parseDistanceToMeters("2 kms"))
    assertEquals(3000, RideEvaluator.parseDistanceToMeters("3 kilómetros"))
    assertEquals(1000, RideEvaluator.parseDistanceToMeters("1 kilometro"))
    assertEquals(emptyList<Int>(), RideEvaluator.extractAllDistancesToMeters("Carrera 15 K · $20k"))

    // Separación de señales recogida vs viaje (dejar al pasajero)
    val cueCandidates = listOf(
      com.example.service.DistanceCandidate(meters = 1200, topY = 200, isPickupCue = false, isTripCue = true),
      com.example.service.DistanceCandidate(meters = 800, topY = 600, isPickupCue = true, isTripCue = false)
    )
    assertEquals(
      800 to 1200,
      com.example.service.InDriveScreenParser.resolvePickupAndTripMeters(cueCandidates, isDetail = true)
    )

    // Cortos: 1..1500 m sí; 0 m y 1501 m no
    assertFalse(RideEvaluator.isShortTripMaxCap(0))
    assertTrue(RideEvaluator.isShortTripMaxCap(300))
    assertTrue(RideEvaluator.isShortTripMaxCap(1500))
    assertFalse(RideEvaluator.isShortTripMaxCap(1501))

    val shortOffer = RideOffer(
      idFingerprint = "short_5k",
      pickupMeters = 600,
      tripMeters = 1000,
      offeredFare = 5000,
      rating = 4.8,
      passengerTrips = 20
    )
    val valleyCfg = PilotConfig(valorMinimoKm = 3000, tariffMode = TariffMode.VALLEY)
    val valleyShort = RideEvaluator.evaluate(shortOffer, valleyCfg, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertTrue(valleyShort.seekMaxCap)
    assertTrue(valleyShort.mandatoryMaxCap)
    assertTrue(valleyShort.isShortTrip)
    assertEquals(5000, RideEvaluator.computeMinAllowedCap(valleyShort.minimumFloor, shortOffer.offeredFare, valleyShort.mandatoryMaxCap))
    assertFalse(RideEvaluator.canFallbackToDirectAccept(valleyShort, blockedByFloor = false))

    val peakCfg = valleyCfg.copy(tariffMode = TariffMode.PEAK_RAIN)
    val peakShort = RideEvaluator.evaluate(shortOffer, peakCfg, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertTrue(peakShort.seekMaxCap && peakShort.mandatoryMaxCap && peakShort.isShortTrip)
    assertEquals(5000, RideEvaluator.computeMinAllowedCap(peakShort.minimumFloor, shortOffer.offeredFare, peakShort.mandatoryMaxCap))
    assertFalse(RideEvaluator.canFallbackToDirectAccept(peakShort, blockedByFloor = false))

    // Techo duro absoluto de recogida: 2000 m permitido aunque recogidaMaximaM sea 3000; > 2000 m omitido en silencio
    val wideCfg = PilotConfig(recogidaMaximaM = 3000, valorMinimoKm = 2000)
    assertEquals(2000, RideEvaluator.computeMaxPickupMeters(shortOffer, wideCfg))
    assertFalse(RideEvaluator.evaluate(shortOffer.copy(pickupMeters = 2000), wideCfg, requireTripDistance = true) is EvaluationDecision.Reject)
    val pickup2001 = shortOffer.copy(pickupMeters = 2001)
    assertTrue(RideEvaluator.evaluate(pickup2001, wideCfg, requireTripDistance = true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(pickup2001, wideCfg))
    val pickup3000 = shortOffer.copy(pickupMeters = 3000)
    assertTrue(RideEvaluator.evaluate(pickup3000, wideCfg, requireTripDistance = true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(pickup3000, wideCfg))
  }

  @Test
  fun `applies blocked zones before priority destination and caps priority pickup at 2000m`() {
    val cfg = PilotConfig(
      blockedZones = setOf("Soacha"),
      priorityZones = setOf("aeropuerto", "terminal"),
      priorityMaxPickupM = 5000, // debe limitarse al tope absoluto 2000 m
      priorityMinFare = 40000,
      priorityDirectAcceptMin = 45000,
      airportMinFareNormal = 0,
      airportMinFareDestination = 0,
      valorMinimoKm = 2000,
      tariffMode = TariffMode.PEAK_RAIN,
      excluirParadas = false
    )

    // 1. Zonas bloqueadas SIEMPRE primero, incluso sobre destino prioritario
    val blockedPriority = RideOffer(
      idFingerprint = "blk_air",
      pickupMeters = 1000,
      tripMeters = 10000,
      offeredFare = 60000,
      rating = 4.9,
      passengerTrips = 25,
      pickupText = "Soacha",
      destinationText = "Aeropuerto Palonegro"
    )
    val blockedDecision = RideEvaluator.evaluate(blockedPriority, cfg, requireTripDistance = true)
    assertTrue(blockedDecision is EvaluationDecision.Reject)
    assertTrue((blockedDecision as EvaluationDecision.Reject).reason.contains("Zona bloqueada"))
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(blockedPriority, cfg))

    // 2. Destino prioritario nunca supera el tope absoluto de 2000 m
    val terminalAt2000 = blockedPriority.copy(
      idFingerprint = "term_2000",
      pickupMeters = 2000,
      offeredFare = 45000,
      pickupText = "Cabecera",
      destinationText = "Terminal de Transporte"
    )
    assertFalse(RideEvaluator.shouldSilentlySkipFeedPickup(terminalAt2000, cfg))
    assertTrue(RideEvaluator.evaluate(terminalAt2000, cfg, requireTripDistance = true) is EvaluationDecision.AcceptQuickClick)

    val terminalAt2001 = terminalAt2000.copy(idFingerprint = "term_2001", pickupMeters = 2001)
    assertTrue(RideEvaluator.evaluate(terminalAt2001, cfg, requireTripDistance = true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(terminalAt2001, cfg))

    val terminalAt5000 = terminalAt2000.copy(idFingerprint = "term_5000", pickupMeters = 5000)
    assertTrue(RideEvaluator.evaluate(terminalAt5000, cfg, requireTripDistance = true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.shouldSilentlySkipFeedPickup(terminalAt5000, cfg))

    // 3. < piso_prioritario entra a contraoferta apuntando a piso_prioritario y buscando Tarifa máxima
    val lowPriority = terminalAt2000.copy(idFingerprint = "term_low", pickupMeters = 1800, offeredFare = 32000)
    val lowDecision = RideEvaluator.evaluate(lowPriority, cfg, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertEquals(40000, lowDecision.minimumFloor)
    assertEquals(40000, lowDecision.targetFare)
    assertTrue(lowDecision.seekMaxCap)
    assertFalse(lowDecision.mandatoryMaxCap)

    // 4. Salvaguarda: aceptar_directo_min nunca acepta por debajo de piso_prioritario
    val invertedCfg = cfg.copy(priorityMinFare = 40000, priorityDirectAcceptMin = 35000)
    val belowFloor = terminalAt2000.copy(idFingerprint = "term_inv", offeredFare = 38000)
    val belowFloorDecision = RideEvaluator.evaluate(belowFloor, invertedCfg, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertEquals(40000, belowFloorDecision.targetFare)

    // 5. Viaje corto <= 1.5 km y paradas múltiples mantienen contraoferta a tope máx
    val shortPriority = terminalAt2000.copy(idFingerprint = "term_short", tripMeters = 1200, offeredFare = 50000)
    val shortDecision = RideEvaluator.evaluate(shortPriority, cfg, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertTrue(shortDecision.isShortTrip && shortDecision.seekMaxCap)

    val multiPriority = terminalAt2000.copy(idFingerprint = "term_multi", hasMultipleStops = true, offeredFare = 50000)
    val multiDecision = RideEvaluator.evaluate(multiPriority, cfg, requireTripDistance = true) as EvaluationDecision.CounterOffer
    assertTrue(multiDecision.isMultipleStops && multiDecision.seekMaxCap)
  }

  @Test
  fun `enforces dynamic 1000m margin capped at 2000m, sums pickup above 1000m, and applies 20 percent underbid skip`() {
    val base = RideOffer("dyn", pickupMeters = 0, tripMeters = 4000, offeredFare = 12000, rating = 4.9, passengerTrips = 20)

    // Defaults: recogida 1000m, techo 2000m, 2500/km, aeropuerto 55000, underbid skip 20%
    val defaultCfg = PilotConfig()
    assertEquals(1000, defaultCfg.recogidaMaximaM)
    assertEquals(2500, defaultCfg.valorMinimoKm)
    assertEquals(55000, defaultCfg.airportMinFareNormal)
    assertEquals(2000, defaultCfg.priorityMaxPickupM)
    assertEquals(20, defaultCfg.maxUnderbidSkipPercent)

    // Barrera 1000 m -> máx 2000 m
    assertEquals(2000, RideEvaluator.computeMaxPickupMeters(base, defaultCfg))
    assertFalse(RideEvaluator.evaluate(base.copy(pickupMeters = 2000), defaultCfg, true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.evaluate(base.copy(pickupMeters = 2001), defaultCfg, true) is EvaluationDecision.Reject)

    // Barrera 500 m -> máx 1500 m
    val cfg500 = defaultCfg.copy(recogidaMaximaM = 500)
    assertEquals(1500, RideEvaluator.computeMaxPickupMeters(base, cfg500))
    assertFalse(RideEvaluator.evaluate(base.copy(pickupMeters = 1500), cfg500, true) is EvaluationDecision.Reject)
    assertTrue(RideEvaluator.evaluate(base.copy(pickupMeters = 1501), cfg500, true) is EvaluationDecision.Reject)

    // Barrera 1500 m -> tope 2000 m (no puede pasar de 2000)
    val cfg1500 = defaultCfg.copy(recogidaMaximaM = 1500)
    assertEquals(2000, RideEvaluator.computeMaxPickupMeters(base, cfg1500))
    assertTrue(RideEvaluator.evaluate(base.copy(pickupMeters = 2001), cfg1500, true) is EvaluationDecision.Reject)

    // pickup <= 1000 m NO se suma (4 km * 2500 = 10000); pickup > 1000 m hasta 2000 m SÍ se suma
    val closeOffer = base.copy(pickupMeters = 1000, tripMeters = 4000, offeredFare = 8000)
    val closeDecision = RideEvaluator.evaluate(closeOffer, defaultCfg, true) as EvaluationDecision.CounterOffer
    assertEquals(10000, closeDecision.minimumFloor)
    assertEquals(10000, closeDecision.targetFare)
    assertTrue(closeDecision.seekMaxCap)
    // -21% sobre $10.000 se omite sin ofertar en viaje largo normal
    assertTrue(RideEvaluator.evaluate(closeOffer.copy(offeredFare = 7900), defaultCfg, true) is EvaluationDecision.Reject)
    // Umbral configurable (15%): $8.500 oferta, $8.400 descarta
    val strict15 = defaultCfg.copy(maxUnderbidSkipPercent = 15)
    assertTrue(RideEvaluator.evaluate(closeOffer.copy(offeredFare = 8500), strict15, true) is EvaluationDecision.CounterOffer)
    assertTrue(RideEvaluator.evaluate(closeOffer.copy(offeredFare = 8400), strict15, true) is EvaluationDecision.Reject)
    // Viaje corto siempre contraoferta a tope máx incluso con oferta muy baja
    val veryLowShort = base.copy(pickupMeters = 800, tripMeters = 1200, offeredFare = 1500)
    val shortDecision = RideEvaluator.evaluate(veryLowShort, defaultCfg, true) as EvaluationDecision.CounterOffer
    assertTrue(shortDecision.isShortTrip && shortDecision.seekMaxCap)

    val pickupKmParsed = RideEvaluator.parseDistanceToMeters("2,0 km")!!
    assertEquals(2000, pickupKmParsed)
    val extendedOffer = base.copy(pickupMeters = pickupKmParsed, tripMeters = 3500, offeredFare = 11500)
    val extendedDecision = RideEvaluator.evaluate(extendedOffer, defaultCfg, true) as EvaluationDecision.CounterOffer
    // distanciaTotal = 2000 + 3500 = 5500 m -> 5.5 km * 2500 = 13750 -> rounded 13800
    assertEquals(5500, extendedDecision.metrics.totalMeters)
    assertEquals(13750, extendedDecision.minimumFloor)
    assertEquals(13800, extendedDecision.targetFare)

    val peak1200 = RideEvaluator.computeEffectiveTariff(
      tripMeters = 4000,
      config = defaultCfg.copy(recogidaMaximaM = 500, tariffMode = TariffMode.PEAK_RAIN, peakExtraPercent = 20),
      pickupMeters = 1200
    )
    // (1200 + 4000) / 1000 * 2500 = 13000; +20% = 15600
    assertEquals(13000, peak1200.baseMinimumFloor)
    assertEquals(15600, peak1200.minimumFloor)

    // Conversión real a metros antes de comparar contra 2000 m
    val parsedOver = RideEvaluator.parseDistanceToMeters("2,1 km")!!
    assertEquals(2100, parsedOver)
    assertTrue(RideEvaluator.evaluate(base.copy(pickupMeters = parsedOver), defaultCfg, true) is EvaluationDecision.Reject)
  }
}
