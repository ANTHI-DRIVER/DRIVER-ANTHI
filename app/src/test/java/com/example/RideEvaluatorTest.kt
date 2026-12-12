package com.example

import com.example.data.PilotConfig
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
    val config = PilotConfig() // 1500m, 20000m, 2500/km, 10000 min, 4.0*, 10 trips
    val offer = RideOffer(
      idFingerprint = "ok1",
      pickupMeters = 1000,
      tripMeters = 4000,
      offeredFare = 15000, // 3000/km >= 2500/km
      rating = 4.9,
      passengerTrips = 25
    )

    val decision = RideEvaluator.evaluate(offer, config)
    assertTrue(decision is EvaluationDecision.AcceptQuickClick)
  }

  @Test
  fun `sends counteroffer when filters pass but fare is below valor_por_km`() {
    val config = PilotConfig()
    val offer = RideOffer(
      idFingerprint = "co1",
      pickupMeters = 1000,
      tripMeters = 5000, // total 6000m -> target = 6 * 2500 = 15000
      offeredFare = 11000, // >= 10000 min fare, < 15000 target
      rating = 4.5,
      passengerTrips = 15
    )

    val decision = RideEvaluator.evaluate(offer, config)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    assertEquals(15000, (decision as EvaluationDecision.CounterOffer).targetFare)
  }

  @Test
  fun `prioritizes counteroffer over reject when offeredFare is below tarifaMinima`() {
    val config = PilotConfig() // tarifaMinima = 10000, valorMinimoKm = 2500
    val offer = RideOffer(
      idFingerprint = "co_low",
      pickupMeters = 800,
      tripMeters = 3200, // total 4000m -> target = max(10000, 4 * 2500) = 10000
      offeredFare = 7500,
      rating = 4.7,
      passengerTrips = 15
    )

    val decision = RideEvaluator.evaluate(offer, config)
    assertTrue(decision is EvaluationDecision.CounterOffer)
    assertEquals(10000, (decision as EvaluationDecision.CounterOffer).targetFare)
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
    val config = PilotConfig() // trayectoMaximoM = 20000, tarifaEspecialAeropuerto = 120000
    val airportOffer = RideOffer(
      idFingerprint = "air1",
      pickupMeters = 2500,
      tripMeters = 32000,
      offeredFare = 135000,
      rating = 4.9,
      passengerTrips = 18,
      destinationText = "Aeropuerto El Dorado"
    )

    val decision = RideEvaluator.evaluate(airportOffer, config)
    assertTrue(decision is EvaluationDecision.AcceptQuickClick)
    assertTrue((decision as EvaluationDecision.AcceptQuickClick).isHighValueAirport)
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

    val noCap = RideEvaluator.parseMaxAllowedFare(
      listOf("Solicitud de viaje", "Recogida 900 m"),
      targetFare = 12000
    )
    assertEquals(null, noCap)
  }

  @Test
  fun `enforces zone minimums only for Giron and Piedecuesta destinations without affecting Floridablanca`() {
    val config = PilotConfig(valorMinimoKm = 2000, tarifaMinima = 10000)

    // 1. Girón casco urbano: mínimo $20.000
    val gironBaseLow = RideOffer(
      idFingerprint = "g1",
      pickupMeters = 800,
      tripMeters = 7000, // 7.8 km * 2000 = 15600 < 20000
      offeredFare = 16000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Provenza, Bucaramanga",
      destinationText = "Parque Principal de Girón"
    )
    val dGironBase = RideEvaluator.evaluate(gironBaseLow, config)
    assertTrue(dGironBase is EvaluationDecision.CounterOffer)
    assertEquals(20000, (dGironBase as EvaluationDecision.CounterOffer).targetFare)
    assertEquals(20000, dGironBase.minRequiredFare)

    // 2. Girón más arriba / sector aeropuerto: mínimo $25.000
    val gironAirportLow = RideOffer(
      idFingerprint = "g2",
      pickupMeters = 800,
      tripMeters = 9000,
      offeredFare = 21000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Real de Minas",
      destinationText = "Girón, vía Aeropuerto Palonegro"
    )
    val dGironExt = RideEvaluator.evaluate(gironAirportLow, config)
    assertTrue(dGironExt is EvaluationDecision.CounterOffer)
    assertEquals(25000, (dGironExt as EvaluationDecision.CounterOffer).targetFare)
    assertEquals(25000, dGironExt.minRequiredFare)

    // 3. Piedecuesta casco urbano: mínimo $25.000
    val piedecuestaBaseLow = RideOffer(
      idFingerprint = "p1",
      pickupMeters = 900,
      tripMeters = 10500, // 11.4 km * 2000 = 22800 < 25000
      offeredFare = 22000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Cañaveral",
      destinationText = "Centro de Piedecuesta"
    )
    val dPiedeBase = RideEvaluator.evaluate(piedecuestaBaseLow, config)
    assertTrue(dPiedeBase is EvaluationDecision.CounterOffer)
    assertEquals(25000, (dPiedeBase as EvaluationDecision.CounterOffer).targetFare)
    assertEquals(25000, dPiedeBase.minRequiredFare)

    // 4. Piedecuesta tramo extendido: mínimo $30.000
    val piedecuestaExtLow = RideOffer(
      idFingerprint = "p2",
      pickupMeters = 1000,
      tripMeters = 12000, // 13 km * 2000 = 26000 < 30000 -> sube al mínimo $30.000
      offeredFare = 26000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Cabecera",
      destinationText = "Piedecuesta, sector Los Curos"
    )
    val dPiedeExt = RideEvaluator.evaluate(piedecuestaExtLow, config)
    assertTrue(dPiedeExt is EvaluationDecision.CounterOffer)
    assertEquals(30000, (dPiedeExt as EvaluationDecision.CounterOffer).targetFare)
    assertEquals(30000, dPiedeExt.minRequiredFare)

    val piedecuestaLongKm = RideOffer(
      idFingerprint = "p3",
      pickupMeters = 1000,
      tripMeters = 16800, // 17.8 km * 2000 = 35600 > 30000 -> pide 35600 con piso 30000
      offeredFare = 28000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Cabecera",
      destinationText = "Piedecuesta"
    )
    val dPiedeLong = RideEvaluator.evaluate(piedecuestaLongKm, config)
    assertTrue(dPiedeLong is EvaluationDecision.CounterOffer)
    assertEquals(35600, (dPiedeLong as EvaluationDecision.CounterOffer).targetFare)
    assertEquals(30000, dPiedeLong.minRequiredFare)

    // 5. Floridablanca sigue flujo normal (sin piso de Girón/Piedecuesta aunque recogida sea en Girón)
    val floridablancaOffer = RideOffer(
      idFingerprint = "f1",
      pickupMeters = 800,
      tripMeters = 5200, // 6 km * 2000 = 12000
      offeredFare = 12000,
      rating = 4.8,
      passengerTrips = 20,
      pickupText = "Girón Centro",
      destinationText = "Floridablanca, Cañaveral"
    )
    val dFlor = RideEvaluator.evaluate(floridablancaOffer, config)
    assertTrue(dFlor is EvaluationDecision.AcceptQuickClick)
  }
}
