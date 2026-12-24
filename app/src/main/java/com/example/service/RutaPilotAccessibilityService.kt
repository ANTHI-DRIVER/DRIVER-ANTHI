package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.PilotConfig
import com.example.data.PilotPreferences
import com.example.engine.EvaluationDecision
import com.example.engine.PilotRuntimeState
import com.example.engine.RideEvaluator
import com.example.engine.RideOffer
import com.example.engine.ScanActionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class RutaPilotAccessibilityService : AccessibilityService() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private lateinit var preferences: PilotPreferences
  private var voiceAnnouncer: VoiceAnnouncer? = null
  private var processingJob: Job? = null
  private var scanTickerJob: Job? = null
  private var acceptanceTransitionJob: Job? = null
  private var sawRatingScreen = false
  private var lastScrollAtMs: Long = 0L
  private var lastWalletRecoveryAtMs: Long = 0L
  private var backSentForBlockedScreen = false
  private var downScrollSteps: Int = 0
  private val recentHandledOffers = HashMap<String, Long>()

  override fun onServiceConnected() {
    super.onServiceConnected()
    preferences = PilotPreferences(this)
    voiceAnnouncer = VoiceAnnouncer(this)
    PilotRuntimeState.setAccessibilityConnected(true)
    PilotRuntimeState.appendLog(
      ScanActionType.INFO,
      "Servicio de accesibilidad activo",
      "ANTHI DRIVER conectado para lectura manos libres"
    )
    observeScannerLoop()
  }

  override fun onDestroy() {
    scanTickerJob?.cancel()
    processingJob?.cancel()
    acceptanceTransitionJob?.cancel()
    serviceScope.cancel()
    voiceAnnouncer?.shutdown()
    voiceAnnouncer = null
    PilotRuntimeState.setAccessibilityConnected(false)
    super.onDestroy()
  }

  override fun onInterrupt() {
    processingJob?.cancel()
    acceptanceTransitionJob?.cancel()
    PilotRuntimeState.appendLog(
      ScanActionType.INFO,
      "Accesibilidad interrumpida",
      "El sistema pausó temporalmente el lector"
    )
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val root = rootInActiveWindow ?: return
    val eventPkg = event.packageName?.toString().orEmpty()
    val rootPkg = root.packageName?.toString().orEmpty()
    if (!InDriveScreenParser.isTargetDriverPackage(eventPkg, packageName) &&
      !InDriveScreenParser.isTargetDriverPackage(rootPkg, packageName)
    ) {
      return
    }
    evaluateWindowSnapshot(root)
  }

  /**
   * Ciclo continuo mientras el escáner y la burbuja estén activos para evitar bloqueos entre tarjetas.
   */
  private fun observeScannerLoop() {
    scanTickerJob?.cancel()
    scanTickerJob = serviceScope.launch {
      combine(
        PilotRuntimeState.scannerActive,
        PilotRuntimeState.bubbleRunning
      ) { active, bubble -> active && bubble }.collectLatest { enabled ->
        if (!enabled) {
          processingJob?.cancel()
          processingJob = null
          return@collectLatest
        }
        acceptanceTransitionJob?.cancel()
        acceptanceTransitionJob = null
        while (isActive && PilotRuntimeState.scannerActive.value && PilotRuntimeState.bubbleRunning.value) {
          if (processingJob?.isActive != true) {
            val root = rootInActiveWindow
            val rootPkg = root?.packageName?.toString().orEmpty()
            if (root != null && InDriveScreenParser.isTargetDriverPackage(rootPkg, packageName)) {
              evaluateWindowSnapshot(root)
            }
          }
          delay(SCAN_POLL_INTERVAL_MS)
        }
      }
    }
  }

  private fun evaluateWindowSnapshot(root: AccessibilityNodeInfo) {
    if (PilotRuntimeState.pausedForTrip.value) return
    val nodes = InDriveScreenParser.collectNodes(root)
    if (nodes.isEmpty()) return

    val config = preferences.config.value
    val joinedText = nodes.joinToString(" | ") { it.text }.trim()
    val normAll = RideEvaluator.normalizeText(joinedText)

    // 1. Pantalla de calificación/fin de viaje -> reanudar escaneo automáticamente
    if (InDriveScreenParser.isRatingOrCompletionScreen(normAll)) {
      sawRatingScreen = true
      val submitRatingBtn = InDriveScreenParser.findNodeByKeywords(
        nodes,
        listOf("enviar calificacion", "calificar", "finalizar", "listo", "hecho", "omitir")
      )
      if (submitRatingBtn != null && !PilotRuntimeState.scannerActive.value) {
        if (performNodeClick(submitRatingBtn)) {
          PilotRuntimeState.recordResumeAfterRating()
          voiceAnnouncer?.speakIfEnabled("Escaneo reanudado", config.vozTtsActiva)
          sawRatingScreen = false
        }
      }
      return
    }

    if (sawRatingScreen && InDriveScreenParser.isOfferListOrFeed(normAll)) {
      sawRatingScreen = false
      if (!PilotRuntimeState.scannerActive.value) {
        PilotRuntimeState.recordResumeAfterRating()
        voiceAnnouncer?.speakIfEnabled("Escaneo reanudado", config.vozTtsActiva)
      }
    }

    if (!PilotRuntimeState.scannerActive.value || !PilotRuntimeState.bubbleRunning.value) {
      return
    }

    // 2. Detección de "NO DISPONIBLE" -> pausa de 30s
    if (InDriveScreenParser.isNoDisponibleScreen(normAll)) {
      if (!PilotRuntimeState.lockoutController.isLockedOut()) {
        triggerLockout(config)
      }
      return
    }

    if (InDriveScreenParser.isAcceptedOrActiveTripScreen(normAll)) {
      triggerAcceptedRidePause("Viaje aceptado detectado en pantalla")
      return
    }

    if (PilotRuntimeState.refreshLockoutRemaining() > 0L) {
      return
    }

    if (processingJob?.isActive == true) return

    // 2b. Si entró por error a Logro/Cartera/Promo, ejecutar Back una sola vez sin reintentar clics
    if (isCurrentlyOnWalletOrRecharge(nodes, normAll)) {
      val now = SystemClock.elapsedRealtime()
      if (!backSentForBlockedScreen && now - lastWalletRecoveryAtMs >= WALLET_RECOVERY_COOLDOWN_MS) {
        launchSafeJob {
          recoverFromWalletOrRechargeScreen()
        }
      }
      return
    }
    backSentForBlockedScreen = false

    // 3. Si ya estamos en vista detalle ("Solicitud de viaje"), evaluarla directamente
    if (InDriveScreenParser.isOfferDetailView(normAll, nodes)) {
      val initialDetail = InDriveScreenParser.parseRideOffer(nodes, isDetail = true)
      if (initialDetail != null && isOfferBlockedByCooldown(initialDetail.idFingerprint)) {
        launchSafeJob {
          closeServiceDetailIfOpen()
        }
        return
      }
      launchSafeJob {
        val loaded = if (initialDetail == null || initialDetail.tripMeters <= 0) {
          waitForServiceDetailLoaded(initialDetail?.pickupMeters ?: 0)
        } else {
          nodes to normAll
        }
        if (loaded == null) {
          val curNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
          val curNorm = RideEvaluator.normalizeText(curNodes.joinToString(" | ") { it.text })
          if (isCurrentlyOnWalletOrRecharge(curNodes, curNorm)) {
            recoverFromWalletOrRechargeScreen()
            return@launchSafeJob
          }
          closeServiceDetailIfOpen()
          initialDetail?.let { markOfferHandled(it.idFingerprint) }
          return@launchSafeJob
        }
        val (readyNodes, readyNorm) = loaded
        if (InDriveScreenParser.isNoDisponibleScreen(readyNorm)) {
          triggerLockout(config)
          return@launchSafeJob
        }
        val detailOffer = InDriveScreenParser.parseRideOffer(
          nodes = readyNodes,
          isDetail = true,
          knownPickupMeters = initialDetail?.pickupMeters
        )
        if (detailOffer == null || detailOffer.tripMeters <= 0) {
          closeServiceDetailIfOpen()
          initialDetail?.let { markOfferHandled(it.idFingerprint) }
          return@launchSafeJob
        }
        val mergedDetail = mergeStopFlags(initialDetail, detailOffer)
        processDetailView(mergedDetail, mergedDetail, readyNodes, readyNorm, config)
      }
      return
    }

    // 4. En la sábana: buscar primera tarjeta visible no procesada recientemente
    val feedCards = InDriveScreenParser.extractFeedCards(nodes)
    if (feedCards.isEmpty()) return

    val availableCards = feedCards.filter { !isOfferBlockedByCooldown(it.offer.idFingerprint) }
    val eligibleCards = availableCards.filter { it.offer.pickupMeters <= RideEvaluator.HARD_MAX_PICKUP_M }
    val candidatePool = if (config.targetSector.isNotBlank()) {
      eligibleCards.filter { RideEvaluator.matchesTargetSector(it.offer, config.targetSector) }
        .ifEmpty { eligibleCards }
    } else {
      eligibleCards
    }
    val nextCandidate = candidatePool
      .filter { it.offer.pickupMeters in 0..RideEvaluator.PRIORITY_SHORT_PICKUP_M }
      .minByOrNull { if (it.offer.pickupMeters > 0) it.offer.pickupMeters else Int.MAX_VALUE }
      ?: candidatePool.firstOrNull {
      it.offer.pickupMeters in 0..RideEvaluator.SHORT_PICKUP_M
    } ?: candidatePool.firstOrNull {
      RideEvaluator.matchesPriorityZone(it.offer, config)
    } ?: candidatePool.firstOrNull()

    if (nextCandidate == null) {
      // Marcar en silencio cualquier tarjeta que supere 2000 m para nunca abrirla
      availableCards
        .filter { it.offer.pickupMeters > RideEvaluator.HARD_MAX_PICKUP_M }
        .forEach { overCap ->
          silentlySkipFeedCard(
            overCap.offer,
            EvaluationDecision.Reject(
              RideEvaluator.calculateMetrics(overCap.offer.pickupMeters, overCap.offer.tripMeters, overCap.offer.offeredFare),
              "Recogida ${overCap.offer.pickupMeters} m > tope absoluto ${RideEvaluator.HARD_MAX_PICKUP_M} m"
            )
          )
        }
      // Todas las tarjetas visibles ya fueron atendidas o superan 2000 m: avanzar lista o regresar arriba si pasó ~4 km
      val now = SystemClock.elapsedRealtime()
      if (now - lastScrollAtMs >= SCROLL_COOLDOWN_MS) {
        val visiblePickups = feedCards.map { it.offer.pickupMeters }
        val hasPriorityVisible = feedCards.any {
          it.offer.pickupMeters <= RideEvaluator.HARD_MAX_PICKUP_M &&
            RideEvaluator.matchesPriorityZone(it.offer, config)
        }
        if (RideEvaluator.shouldStopDownwardScroll(visiblePickups, downScrollSteps, hasVisibleAirportDestination = hasPriorityVisible)) {
          val scrollable = findScrollableFeedNode(root)
          val canScrollUp = downScrollSteps > 0 || (scrollable?.actionList?.any {
            it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id ||
              it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
          } == true)
          lastScrollAtMs = now
          if (canScrollUp) {
            launchSafeJob {
              returnToFeedTopAndRestart()
            }
          }
        } else {
          lastScrollAtMs = now
          if (scrollNextServiceCard(root)) {
            downScrollSteps += 1
          }
        }
      }
      return
    }

    launchSafeJob {
      processFeedCandidate(nextCandidate, config)
    }
  }

  private fun launchSafeJob(block: suspend () -> Unit) {
    processingJob = serviceScope.launch {
      try {
        block()
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (err: Exception) {
        PilotRuntimeState.appendLog(
          ScanActionType.INFO,
          "Ciclo recuperado",
          err.message ?: "Reintentando lectura de pantalla"
        )
      } finally {
        processingJob = null
        if (isActive &&
          PilotRuntimeState.scannerActive.value &&
          PilotRuntimeState.bubbleRunning.value &&
          PilotRuntimeState.refreshLockoutRemaining() <= 0L
        ) {
          serviceScope.launch {
            delay(160L)
            if (processingJob?.isActive != true &&
              PilotRuntimeState.scannerActive.value &&
              PilotRuntimeState.bubbleRunning.value
            ) {
              rootInActiveWindow?.let { activeRoot ->
                val pkg = activeRoot.packageName?.toString().orEmpty()
                if (InDriveScreenParser.isTargetDriverPackage(pkg, packageName)) {
                  evaluateWindowSnapshot(activeRoot)
                }
              }
            }
          }
        }
      }
    }
  }

  /**
   * Paso 2 y 5: Descarta de inmediato > 2000 m y aplica min(2000, X + 1000) + filtros estrictos
   * en la sábana. Si no cumple, descarta/oculta sin abrir detalle.
   */
  private suspend fun processFeedCandidate(
    candidate: FeedCardCandidate,
    config: PilotConfig
  ) {
    val feedOffer = candidate.offer
    if (feedOffer.pickupMeters > RideEvaluator.HARD_MAX_PICKUP_M) {
      silentlySkipFeedCard(
        feedOffer,
        EvaluationDecision.Reject(
          RideEvaluator.calculateMetrics(feedOffer.pickupMeters, feedOffer.tripMeters, feedOffer.offeredFare),
          "Recogida ${feedOffer.pickupMeters} m > tope absoluto ${RideEvaluator.HARD_MAX_PICKUP_M} m"
        )
      )
      return
    }
    val feedDecision = RideEvaluator.evaluate(feedOffer, config, requireTripDistance = false)

    if (feedDecision is EvaluationDecision.Reject) {
      if (RideEvaluator.shouldSilentlySkipFeedPickup(feedOffer, config)) {
        silentlySkipFeedCard(feedOffer, feedDecision)
      } else {
        rejectAndDismissFeedCard(candidate.nodes, feedOffer, feedDecision, config)
      }
      return
    }

    // Paso 1b: Cumple recogida inicial -> abrir tarjeta del servicio y esperar carga del mapa/kilómetros (500 ms)
    if (!openOfferDetailCard(candidate.nodes)) {
      markOfferHandled(feedOffer.idFingerprint)
      return
    }

    val loadedDetail = waitForServiceDetailLoaded(feedOffer.pickupMeters)
    if (loadedDetail == null) {
      val curNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
      val curNorm = RideEvaluator.normalizeText(curNodes.joinToString(" | ") { it.text })
      if (isCurrentlyOnWalletOrRecharge(curNodes, curNorm)) {
        recoverFromWalletOrRechargeScreen()
        return
      }
      closeServiceDetailIfOpen()
      markOfferHandled(feedOffer.idFingerprint)
      delay(220L)
      tryDismissTopMatchingCardOnFeed(
        targetFingerprint = feedOffer.idFingerprint,
        expectedPickupMeters = feedOffer.pickupMeters,
        expectedFare = feedOffer.offeredFare
      )
      return
    }

    val (detailNodes, detailNorm) = loadedDetail
    if (InDriveScreenParser.isNoDisponibleScreen(detailNorm)) {
      triggerLockout(config)
      return
    }

    val parsedDetail = InDriveScreenParser.parseRideOffer(
      nodes = detailNodes,
      isDetail = true,
      knownPickupMeters = feedOffer.pickupMeters
    )
    if (parsedDetail == null || parsedDetail.tripMeters <= 0) {
      closeServiceDetailIfOpen()
      markOfferHandled(feedOffer.idFingerprint)
      delay(220L)
      tryDismissTopMatchingCardOnFeed(
        targetFingerprint = feedOffer.idFingerprint,
        expectedPickupMeters = feedOffer.pickupMeters,
        expectedFare = feedOffer.offeredFare
      )
      val rejectDecision = EvaluationDecision.Reject(
        RideEvaluator.calculateMetrics(feedOffer.pickupMeters, 0, feedOffer.offeredFare),
        "No se leyó distancia al destino"
      )
      PilotRuntimeState.recordDecision(rejectDecision, rejectDecision.reason)
      recordAnalysis(rejectDecision, "DESCARTADO", null, rejectDecision.reason)
      voiceAnnouncer?.speakIfEnabled("Oferta descartada", config.vozTtsActiva)
      return
    }

    PilotRuntimeState.appendLog(
      ScanActionType.INFO,
      "Detalle abierto · ${parsedDetail.pickupMeters + parsedDetail.tripMeters} m",
      "Recogida ${parsedDetail.pickupMeters} m + Destino ${parsedDetail.tripMeters} m"
    )

    processDetailView(feedOffer, mergeStopFlags(feedOffer, parsedDetail), detailNodes, detailNorm, config)
  }

  private fun mergeStopFlags(source: RideOffer?, target: RideOffer): RideOffer {
    if (source == null) return target
    val mergedCount = maxOf(source.stopsCount, target.stopsCount)
    val mergedFlag = source.hasMultipleStops || target.hasMultipleStops
    return if (mergedCount != target.stopsCount || mergedFlag != target.hasMultipleStops) {
      target.copy(stopsCount = mergedCount, hasMultipleStops = mergedFlag)
    } else {
      target
    }
  }

  private suspend fun processDetailView(
    initialOffer: RideOffer,
    detailOffer: RideOffer,
    detailNodes: List<CapturedNode>,
    detailNorm: String,
    config: PilotConfig
  ) {
    if (!InDriveScreenParser.isOfferDetailView(detailNorm, detailNodes)) {
      markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
      return
    }

    when (val decision = RideEvaluator.evaluate(detailOffer, config, requireTripDistance = true)) {
      is EvaluationDecision.Reject -> {
        closeServiceDetailIfOpen()
        markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
        if (!RideEvaluator.shouldSilentlySkipFeedPickup(detailOffer, config)) {
          delay(220L)
          tryDismissTopMatchingCardOnFeed(
            targetFingerprint = initialOffer.idFingerprint,
            secondaryFingerprint = detailOffer.idFingerprint,
            expectedPickupMeters = detailOffer.pickupMeters,
            expectedFare = detailOffer.offeredFare
          )
          PilotRuntimeState.recordDecision(decision, decision.reason)
          recordAnalysis(decision, "DESCARTADO", null, decision.reason)
          voiceAnnouncer?.speakIfEnabled("Oferta descartada", config.vozTtsActiva)
        } else {
          PilotRuntimeState.recordDecision(decision, "${decision.reason} (omitida sin descartar)")
        }
      }

      is EvaluationDecision.AcceptQuickClick -> {
        val acceptBtn = InDriveScreenParser.findNodeByKeywords(
          detailNodes,
          listOf("aceptar", "tomar viaje", "confirmar", "accept")
        )
        if (acceptBtn != null && performNodeClick(acceptBtn)) {
          markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
          delay(260L)
          val postNorm = currentScreenNorm()
          if (InDriveScreenParser.isNoDisponibleScreen(postNorm)) {
            triggerLockout(config)
          } else {
            PilotRuntimeState.recordDecision(decision, decision.reason)
            recordAnalysis(decision, "ACEPTADO", null, decision.reason)
            voiceAnnouncer?.speakIfEnabled("Viaje aceptado", config.vozTtsActiva)
            triggerAcceptedRidePause("Viaje aceptado · esperando autorización manual")
          }
        } else {
          closeServiceDetailIfOpen()
          markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
        }
      }

      is EvaluationDecision.CounterOffer -> {
        when (
          val outcome = executeCounterOfferWithCapFallback(
            initialNodes = detailNodes,
            targetFare = decision.targetFare,
            offeredFare = decision.metrics.fare,
            minimumFloor = decision.minimumFloor,
            seekMaxCap = decision.seekMaxCap,
            mandatoryMaxCap = decision.mandatoryMaxCap,
            isMultipleStops = decision.isMultipleStops,
            isShortTrip = decision.isShortTrip
          )
        ) {
          CounterOfferOutcome.NoDisponible -> {
            triggerLockout(config)
          }

          is CounterOfferOutcome.AcceptedImmediately -> {
            markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
            val detailMsg = buildCounterOfferLogDetail(decision, outcome.effectiveFare, outcome.usedCapFallback)
            val finalDecision = decision.copy(targetFare = outcome.effectiveFare)
            PilotRuntimeState.recordDecision(finalDecision, "$detailMsg · Aceptada")
            recordAnalysis(finalDecision, "CONTRAOFERTADO", outcome.effectiveFare, "$detailMsg · Aceptada")
            voiceAnnouncer?.speakIfEnabled("Contraoferta aceptada", config.vozTtsActiva)
            triggerAcceptedRidePause("Contraoferta aceptada · esperando autorización manual")
          }

          is CounterOfferOutcome.Submitted -> {
            markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
            val detailMsg = buildCounterOfferLogDetail(decision, outcome.effectiveFare, outcome.usedCapFallback)
            val finalDecision = decision.copy(targetFare = outcome.effectiveFare)
            PilotRuntimeState.recordDecision(finalDecision, detailMsg)
            recordAnalysis(finalDecision, "CONTRAOFERTADO", outcome.effectiveFare, detailMsg)
            voiceAnnouncer?.speakIfEnabled("Contraoferta enviada", config.vozTtsActiva)
            closeServiceDetailIfOpen()
          }

          is CounterOfferOutcome.UnavailableToCounter -> {
            if (RideEvaluator.canFallbackToDirectAccept(decision, outcome.blockedByFloor)) {
              val curNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
              if (InDriveScreenParser.isCounterOfferEditorOpen(curNodes)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                delay(240L)
              }
              val acceptNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
              val acceptBtn = InDriveScreenParser.findNodeByKeywords(
                acceptNodes,
                listOf("aceptar", "tomar viaje", "confirmar", "accept")
              )
              if (acceptBtn != null && performNodeClick(acceptBtn)) {
                markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
                delay(260L)
                if (InDriveScreenParser.isNoDisponibleScreen(currentScreenNorm())) {
                  triggerLockout(config)
                } else {
                  val acceptDecision = EvaluationDecision.AcceptQuickClick(
                    metrics = decision.metrics,
                    isHighValueAirport = false,
                    reason = "Tarifa cliente cumple piso ($${decision.metrics.fare} ≥ $${decision.minimumFloor})"
                  )
                  PilotRuntimeState.recordDecision(acceptDecision, acceptDecision.reason)
                  recordAnalysis(acceptDecision, "ACEPTADO", null, acceptDecision.reason)
                  voiceAnnouncer?.speakIfEnabled("Viaje aceptado", config.vozTtsActiva)
                  triggerAcceptedRidePause("Viaje aceptado · esperando autorización manual")
                }
                return
              }
            }
            closeServiceDetailIfOpen()
            markOfferHandled(initialOffer.idFingerprint, detailOffer.idFingerprint)
            val rejectDecision = EvaluationDecision.Reject(decision.metrics, outcome.reason)
            if (decision.isMultipleStops || decision.isShortTrip) {
              PilotRuntimeState.recordDecision(rejectDecision, "${outcome.reason} · Omitida")
              recordAnalysis(rejectDecision, "OMITIDO", null, outcome.reason)
              voiceAnnouncer?.speakIfEnabled("Oferta omitida", config.vozTtsActiva)
            } else {
              delay(220L)
              tryDismissTopMatchingCardOnFeed(
                targetFingerprint = initialOffer.idFingerprint,
                secondaryFingerprint = detailOffer.idFingerprint,
                expectedPickupMeters = detailOffer.pickupMeters,
                expectedFare = detailOffer.offeredFare
              )
              PilotRuntimeState.recordDecision(rejectDecision, "${outcome.reason} · Descartada")
              recordAnalysis(rejectDecision, "DESCARTADO", null, outcome.reason)
              voiceAnnouncer?.speakIfEnabled("Oferta descartada", config.vozTtsActiva)
            }
          }
        }
      }
    }
  }

  private fun buildCounterOfferLogDetail(
    decision: EvaluationDecision.CounterOffer,
    effectiveFare: Int,
    usedCapFallback: Boolean
  ): String {
    val floorTag = if (decision.minimumFloor > 0) " · piso $${decision.minimumFloor}" else ""
    return if (usedCapFallback) {
      "Tope app $${effectiveFare} (obj $${decision.targetFare}$floorTag)"
    } else {
      decision.reason
    }
  }

  /**
   * Paso 2 y 5: Descarta/oculta de la sábana la tarjeta que incumple recogida o criterios.
   */
  private suspend fun rejectAndDismissFeedCard(
    cardNodes: List<CapturedNode>,
    offer: RideOffer,
    decision: EvaluationDecision.Reject,
    config: PilotConfig
  ) {
    val dismissed = dismissFeedCard(cardNodes)
    markOfferHandled(offer.idFingerprint)
    delay(180L)

    if (!dismissed) {
      rootInActiveWindow?.let { root ->
        val visibleCards = InDriveScreenParser.extractFeedCards(InDriveScreenParser.collectNodes(root))
        val visiblePickups = visibleCards.map { it.offer.pickupMeters }
        val hasPriorityVisible = visibleCards.any { RideEvaluator.matchesPriorityZone(it.offer, config) }
        lastScrollAtMs = SystemClock.elapsedRealtime()
        if (RideEvaluator.shouldStopDownwardScroll(visiblePickups, downScrollSteps, hasVisibleAirportDestination = hasPriorityVisible)) {
          returnToFeedTopAndRestart()
        } else if (scrollNextServiceCard(root)) {
          downScrollSteps += 1
          delay(SAFE_SCROLL_SETTLE_MS)
        }
      }
    }

    val label = if (dismissed) decision.reason else "${decision.reason} (omitida)"
    PilotRuntimeState.recordDecision(decision, label)
    recordAnalysis(decision, "DESCARTADO", null, label)
    voiceAnnouncer?.speakIfEnabled("Oferta descartada", config.vozTtsActiva)
  }

  private fun silentlySkipFeedCard(
    offer: RideOffer,
    decision: EvaluationDecision.Reject
  ) {
    markOfferHandled(offer.idFingerprint)
    PilotRuntimeState.recordDecision(decision, "${decision.reason} (omitida sin descartar)")
  }

  private suspend fun tryDismissTopMatchingCardOnFeed(
    targetFingerprint: String,
    secondaryFingerprint: String? = null,
    expectedPickupMeters: Int? = null,
    expectedFare: Int? = null
  ) {
    val root = rootInActiveWindow ?: return
    val nodes = InDriveScreenParser.collectNodes(root)
    val norm = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
    if (InDriveScreenParser.isOfferDetailView(norm, nodes)) return

    val cards = InDriveScreenParser.extractFeedCards(nodes)
    val match = cards.firstOrNull {
      it.offer.idFingerprint == targetFingerprint ||
        (secondaryFingerprint != null && it.offer.idFingerprint == secondaryFingerprint)
    } ?: if (expectedPickupMeters != null && expectedFare != null) {
      cards.firstOrNull {
        it.offer.pickupMeters == expectedPickupMeters && it.offer.offeredFare == expectedFare
      }
    } else null

    if (match != null) {
      val dismissed = dismissFeedCard(match.nodes)
      if (!dismissed) {
        lastScrollAtMs = SystemClock.elapsedRealtime()
        if (scrollNextServiceCard(root)) {
          delay(SAFE_SCROLL_SETTLE_MS)
        }
      }
    }
  }

  private suspend fun dismissFeedCard(cardNodes: List<CapturedNode>): Boolean {
    // 1. Botón directo de rechazo/ocultar dentro de la tarjeta
    InDriveScreenParser.findDirectRejectOrHideButton(cardNodes)?.let { directBtn ->
      if (performNodeClick(directBtn)) return true
    }

    // 2. Botón menú (⋮) de la tarjeta -> esperar menú y tocar "Ocultar"
    val overflowBtn = InDriveScreenParser.findOverflowMenuButton(cardNodes) ?: return false
    if (!performNodeClick(overflowBtn)) return false

    repeat(2) { attempt ->
      delay(if (attempt == 0) 240L else 180L)
      val menuRoot = rootInActiveWindow ?: return@repeat
      val menuNodes = InDriveScreenParser.collectNodes(menuRoot)
      val hideBtn = InDriveScreenParser.findHideMenuItem(menuNodes)
        ?: InDriveScreenParser.findDirectRejectOrHideButton(menuNodes)
      if (hideBtn != null && performNodeClick(hideBtn)) {
        return true
      }
    }

    val openNorm = currentScreenNorm()
    if (openNorm.contains("quejarse") || openNorm.contains("seleccionar en el mapa")) {
      performGlobalAction(GLOBAL_ACTION_BACK)
      delay(140L)
    }
    return false
  }

  private fun openOfferDetailCard(cardNodes: List<CapturedNode>): Boolean {
    val trigger = InDriveScreenParser.findDetailTriggerNode(cardNodes) ?: return false
    return performNodeClick(trigger)
  }

  /**
   * Paso 2: Espera ~500 ms tras abrir la tarjeta y confirma que los kilómetros del recorrido/mapa terminen de cargar.
   */
  private suspend fun waitForServiceDetailLoaded(knownPickupMeters: Int): Pair<List<CapturedNode>, String>? {
    delay(DETAIL_OPEN_WAIT_MS)
    var lastValidDetail: Pair<List<CapturedNode>, String>? = null

    repeat(6) {
      val root = rootInActiveWindow ?: return lastValidDetail
      val nodes = InDriveScreenParser.collectNodes(root)
      val norm = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
      if (InDriveScreenParser.isNoDisponibleScreen(norm)) {
        return nodes to norm
      }
      if (isCurrentlyOnWalletOrRecharge(nodes, norm)) {
        return null
      }
      if (InDriveScreenParser.isOfferDetailView(norm, nodes)) {
        lastValidDetail = nodes to norm
        val parsed = InDriveScreenParser.parseRideOffer(
          nodes = nodes,
          isDetail = true,
          knownPickupMeters = knownPickupMeters
        )
        if (parsed != null && parsed.tripMeters > 0) {
          return lastValidDetail
        }
      }
      delay(DETAIL_POLL_STEP_MS)
    }
    return lastValidDetail
  }

  private suspend fun closeServiceDetailIfOpen() {
    repeat(2) {
      val root = rootInActiveWindow ?: return
      val nodes = InDriveScreenParser.collectNodes(root)
      val norm = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
      if (!InDriveScreenParser.isOfferDetailView(norm, nodes)) return
      performGlobalAction(GLOBAL_ACTION_BACK)
      delay(260L)
    }
  }

  /**
   * Paso 3: Abre el lápiz tras swipe horizontal con esperas en ms, ingresa el monto calculado
   * y si excede la tarifa máxima permitida por inDrive, lee y envía el último valor máximo permitido.
   */
  private suspend fun executeCounterOfferWithCapFallback(
    initialNodes: List<CapturedNode>,
    targetFare: Int,
    offeredFare: Int = 0,
    minimumFloor: Int = 0,
    seekMaxCap: Boolean = false,
    mandatoryMaxCap: Boolean = false,
    isMultipleStops: Boolean = false,
    isShortTrip: Boolean = false
  ): CounterOfferOutcome {
    openCounterOfferEditor(initialNodes)
      ?: return CounterOfferOutcome.UnavailableToCounter("No se abrió el lápiz (✎) de contraoferta")

    delay(INPUT_OPEN_WAIT_MS)

    val minAllowedCap = RideEvaluator.computeMinAllowedCap(minimumFloor, offeredFare, mandatoryMaxCap)
    val desiredFare = maxOf(targetFare, minAllowedCap)
    val probeFare = if (seekMaxCap) RideEvaluator.computeMaxCapProbeFare(desiredFare, offeredFare) else desiredFare
    var effectiveFare = probeFare
    var probingCap = seekMaxCap && probeFare > desiredFare
    var usedCapFallback = false

    val writeResult = writeAndConfirmFare(effectiveFare, minAllowedCap)
    if (!writeResult.confirmed) {
      val snapshotNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
      val rawSnapshotCap = detectExplicitMaxCap(snapshotNodes, effectiveFare)
      if (rawSnapshotCap != null && rawSnapshotCap < minAllowedCap) {
        if (probingCap) {
          InDriveScreenParser.findCounterOfferInput(snapshotNodes)
            ?.let { setFareInputValue(it.node, desiredFare.toString()) }
        }
        return CounterOfferOutcome.UnavailableToCounter(
          "Tope $$rawSnapshotCap < piso mínimo $$minAllowedCap",
          blockedByFloor = true
        )
      }
      val fallbackAmount = rawSnapshotCap?.takeIf { it in minAllowedCap until effectiveFare }
        ?: writeResult.clampedAmount?.takeIf { it in minAllowedCap until effectiveFare }
        ?: if (probingCap && (!isMultipleStops || desiredFare > offeredFare)) {
          desiredFare
        } else {
          val presetMin = if (isMultipleStops) maxOf(minAllowedCap, offeredFare + 1) else minAllowedCap
          InDriveScreenParser.findHighestPresetBelow(snapshotNodes, effectiveFare, presetMin)
            ?: InDriveScreenParser.findHighestPresetBelow(initialNodes, effectiveFare, presetMin)
        }
      if (fallbackAmount != null && fallbackAmount in minAllowedCap..effectiveFare) {
        val fromExplicitCap = rawSnapshotCap != null && fallbackAmount == rawSnapshotCap
        val fromClamp = writeResult.clampedAmount != null && fallbackAmount == writeResult.clampedAmount
        val fallbackWrite = if (fromClamp) {
          FareWriteResult(true, null)
        } else {
          writeAndConfirmFare(fallbackAmount, minAllowedCap)
        }
        if (fallbackWrite.confirmed || fallbackWrite.clampedAmount != null) {
          effectiveFare = fallbackWrite.clampedAmount ?: fallbackAmount
          usedCapFallback = fromExplicitCap || fromClamp || !probingCap
          probingCap = false
        } else {
          return CounterOfferOutcome.UnavailableToCounter("No se confirmó $$fallbackAmount en el campo COL$")
        }
      } else {
        return CounterOfferOutcome.UnavailableToCounter("No se confirmó $$effectiveFare en el campo COL$")
      }
    }

    var currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }
      ?: return CounterOfferOutcome.UnavailableToCounter("Ventana inactiva")

    // Con sonda alta: pulsar Oferta y esperar ~850 ms para forzar el aviso rojo 'Tarifa máxima: COL$...'
    var rawCapAfterInput = detectExplicitMaxCap(currentNodes, effectiveFare)
    var probeSubmitted = false
    if (probingCap && rawCapAfterInput == null && InDriveScreenParser.isCounterOfferEditorOpen(currentNodes)) {
      val probeBtn = InDriveScreenParser.findFareSubmitButton(currentNodes)
      if (probeBtn != null && probeBtn.isEnabled && performNodeClick(probeBtn)) {
        probeSubmitted = true
        delay(PROBE_SUBMIT_WAIT_MS)
        currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: currentNodes
        val afterProbeNorm = RideEvaluator.normalizeText(currentNodes.joinToString(" ") { it.text })
        if (InDriveScreenParser.isNoDisponibleScreen(afterProbeNorm)) {
          return CounterOfferOutcome.NoDisponible
        }
        rawCapAfterInput = detectExplicitMaxCap(currentNodes, effectiveFare)
      }
    }
    if (rawCapAfterInput == null) {
      delay(if (probeSubmitted) PROBE_RETRY_READ_WAIT_MS else CAP_READ_WAIT_MS)
      currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: currentNodes
      rawCapAfterInput = detectExplicitMaxCap(currentNodes, effectiveFare)
    }
    if (rawCapAfterInput != null && rawCapAfterInput < minAllowedCap) {
      if (probingCap) {
        InDriveScreenParser.findCounterOfferInput(currentNodes)
          ?.let { setFareInputValue(it.node, desiredFare.toString()) }
      }
      return CounterOfferOutcome.UnavailableToCounter(
        "Tope $$rawCapAfterInput < piso mínimo $$minAllowedCap",
        blockedByFloor = true
      )
    }
    val capAfterInput = rawCapAfterInput?.takeIf { it in minAllowedCap until effectiveFare }
    if (capAfterInput != null) {
      if (!InDriveScreenParser.isCounterOfferEditorOpen(currentNodes)) {
        openCounterOfferEditor(currentNodes)
        delay(INPUT_OPEN_WAIT_MS)
      }
      effectiveFare = capAfterInput
      usedCapFallback = true
      probingCap = false
      val capWrite = writeAndConfirmFare(effectiveFare, minAllowedCap)
      if (!capWrite.confirmed && capWrite.clampedAmount == null) {
        return CounterOfferOutcome.UnavailableToCounter("No se confirmó tope máximo $$effectiveFare")
      }
      effectiveFare = capWrite.clampedAmount ?: capAfterInput
      currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }
        ?: return CounterOfferOutcome.UnavailableToCounter("Ventana inactiva")
    } else if (probingCap) {
      if (!InDriveScreenParser.isCounterOfferEditorOpen(currentNodes)) {
        return CounterOfferOutcome.UnavailableToCounter("Sin aviso de tope tras pulsar Oferta")
      }
      // Sin aviso de tope explícito: nunca dejar la sonda alta; reemplazar por el objetivo calculado
      val revertTarget = if ((isMultipleStops || isShortTrip) && desiredFare <= offeredFare) {
        val presetMin = maxOf(minAllowedCap, offeredFare + 1)
        val higherPreset = InDriveScreenParser.findHighestPresetBelow(currentNodes, effectiveFare, presetMin)
          ?: InDriveScreenParser.findHighestPresetBelow(initialNodes, effectiveFare, presetMin)
        if (higherPreset == null) {
          if (isMultipleStops) {
            InDriveScreenParser.findCounterOfferInput(currentNodes)
              ?.let { setFareInputValue(it.node, desiredFare.toString()) }
            return CounterOfferOutcome.UnavailableToCounter("Sin tarifa máxima superior disponible para paradas múltiples")
          }
          desiredFare
        } else {
          usedCapFallback = true
          higherPreset
        }
      } else {
        desiredFare
      }
      effectiveFare = revertTarget
      probingCap = false
      val revertWrite = writeAndConfirmFare(effectiveFare, minAllowedCap)
      if (!revertWrite.confirmed && revertWrite.clampedAmount == null) {
        return CounterOfferOutcome.UnavailableToCounter("No se confirmó $$effectiveFare en el campo COL$")
      }
      effectiveFare = revertWrite.clampedAmount ?: revertTarget
      currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }
        ?: return CounterOfferOutcome.UnavailableToCounter("Ventana inactiva")
    }

    var sendBtn = InDriveScreenParser.findFareSubmitButton(currentNodes)
    if (usedCapFallback && (sendBtn == null || !sendBtn.isEnabled)) {
      delay(260L)
      currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: currentNodes
      sendBtn = InDriveScreenParser.findFareSubmitButton(currentNodes)
    }
    if (sendBtn == null || !sendBtn.isEnabled) {
      val rawFallbackCap = detectExplicitMaxCap(currentNodes, effectiveFare)
      if (rawFallbackCap != null && rawFallbackCap < minAllowedCap) {
        return CounterOfferOutcome.UnavailableToCounter(
          "Tope $$rawFallbackCap < piso mínimo $$minAllowedCap",
          blockedByFloor = true
        )
      }
      val fallbackCap = rawFallbackCap?.takeIf { it in minAllowedCap until effectiveFare }
        ?: InDriveScreenParser.findHighestPresetBelow(currentNodes, effectiveFare, minAllowedCap)
        ?: InDriveScreenParser.findHighestPresetBelow(initialNodes, effectiveFare, minAllowedCap)
      if (fallbackCap != null && fallbackCap < effectiveFare) {
        val fallbackWrite = writeAndConfirmFare(fallbackCap, minAllowedCap)
        if (fallbackWrite.confirmed || fallbackWrite.clampedAmount != null) {
          effectiveFare = fallbackWrite.clampedAmount ?: fallbackCap
          usedCapFallback = true
          delay(260L)
          currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: currentNodes
          sendBtn = InDriveScreenParser.findFareSubmitButton(currentNodes)
        }
      }
    }

    if (effectiveFare < minAllowedCap || (!mandatoryMaxCap && minimumFloor > 0 && effectiveFare < minimumFloor)) {
      return CounterOfferOutcome.UnavailableToCounter(
        "Tarifa $$effectiveFare < piso mínimo $$minAllowedCap",
        blockedByFloor = true
      )
    }

    if (sendBtn == null || !sendBtn.isEnabled) {
      return CounterOfferOutcome.UnavailableToCounter("Botón 'Oferta' no habilitado")
    }

    if (!performNodeClick(sendBtn)) {
      return CounterOfferOutcome.UnavailableToCounter("No respondió clic en 'Oferta'")
    }

    // Verificar resultado tras pulsar Oferta (aceptación, NO DISPONIBLE o rechazo por tarifa máxima)
    repeat(3) { attempt ->
      delay(if (attempt == 0) 340L else 280L)
      val postRoot = rootInActiveWindow ?: return CounterOfferOutcome.Submitted(effectiveFare, usedCapFallback)
      val postNodes = InDriveScreenParser.collectNodes(postRoot)
      val postNorm = RideEvaluator.normalizeText(postNodes.joinToString(" ") { it.text })

      if (InDriveScreenParser.isNoDisponibleScreen(postNorm)) {
        return CounterOfferOutcome.NoDisponible
      }
      if (InDriveScreenParser.isImmediateAcceptance(postNorm)) {
        return CounterOfferOutcome.AcceptedImmediately(effectiveFare, usedCapFallback)
      }
      if (!InDriveScreenParser.isOfferDetailView(postNorm, postNodes) ||
        postNorm.contains("oferta rechazada") ||
        postNorm.contains("rechazo tu oferta")
      ) {
        return CounterOfferOutcome.Submitted(effectiveFare, usedCapFallback)
      }

      // Si siguió en el editor por mostrar aviso de límite máximo, validar piso y reintentar solo si >= piso
      if (attempt == 0 && InDriveScreenParser.isCounterOfferEditorOpen(postNodes)) {
        val rawPostCap = detectExplicitMaxCap(postNodes, effectiveFare)
        if (rawPostCap != null && rawPostCap < minAllowedCap) {
          return CounterOfferOutcome.UnavailableToCounter(
            "Tope $$rawPostCap < piso mínimo $$minAllowedCap",
            blockedByFloor = true
          )
        }
        if (!usedCapFallback) {
          val postCap = rawPostCap?.takeIf { it in minAllowedCap until effectiveFare }
            ?: InDriveScreenParser.findHighestPresetBelow(postNodes, effectiveFare, minAllowedCap)
            ?: InDriveScreenParser.findHighestPresetBelow(initialNodes, effectiveFare, minAllowedCap)

          if (postCap != null && postCap in minAllowedCap until effectiveFare) {
            val retryWrite = writeAndConfirmFare(postCap, minAllowedCap)
            if (retryWrite.confirmed || retryWrite.clampedAmount != null) {
              val candidateFare = retryWrite.clampedAmount ?: postCap
              if (candidateFare < minAllowedCap || (!mandatoryMaxCap && minimumFloor > 0 && candidateFare < minimumFloor)) {
                return CounterOfferOutcome.UnavailableToCounter(
                  "Tarifa $$candidateFare < piso mínimo $$minAllowedCap",
                  blockedByFloor = true
                )
              }
              delay(260L)
              val retryNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: postNodes
              val retryBtn = InDriveScreenParser.findFareSubmitButton(retryNodes)
              if (retryBtn != null && retryBtn.isEnabled && performNodeClick(retryBtn)) {
                effectiveFare = candidateFare
                usedCapFallback = true
              }
            }
          }
        }
      }
    }

    return CounterOfferOutcome.Submitted(effectiveFare, usedCapFallback)
  }

  private fun collectAllWindowTexts(nodes: List<CapturedNode>): List<String> {
    val fromNodes = nodes.flatMap {
      listOfNotNull(
        it.text.takeIf(String::isNotBlank),
        it.errorText.takeIf(String::isNotBlank)
      )
    }
    val fromWindows = runCatching {
      windows?.flatMap { win ->
        win.root?.let { r ->
          InDriveScreenParser.collectNodes(r).flatMap {
            listOfNotNull(
              it.text.takeIf(String::isNotBlank),
              it.errorText.takeIf(String::isNotBlank)
            )
          }
        }.orEmpty()
      }.orEmpty()
    }.getOrDefault(emptyList())
    return (fromNodes + fromWindows).distinct()
  }

  private fun detectExplicitMaxCap(
    nodes: List<CapturedNode>,
    currentTarget: Int
  ): Int? {
    val texts = collectAllWindowTexts(nodes)
    return RideEvaluator.parseMaxAllowedFare(texts, currentTarget)
      ?.takeIf { it in 1000 until currentTarget }
  }

  private fun detectMaxCapFallback(
    nodes: List<CapturedNode>,
    currentTarget: Int,
    minAllowed: Int = 1000
  ): Int? {
    return detectExplicitMaxCap(nodes, currentTarget)
      ?.takeIf { it >= maxOf(1000, minAllowed) }
  }

  private data class FareWriteResult(val confirmed: Boolean, val clampedAmount: Int? = null)

  private suspend fun writeAndConfirmFare(amount: Int, minAllowed: Int = 1000): FareWriteResult {
    val targetText = amount.toString()
    var lastClamped: Int? = null
    repeat(2) { attempt ->
      val root = rootInActiveWindow ?: return FareWriteResult(false, lastClamped)
      val nodes = InDriveScreenParser.collectNodes(root)
      val input = InDriveScreenParser.findCounterOfferInput(nodes) ?: return FareWriteResult(false, lastClamped)
      if (attempt > 0) {
        setFareInputValue(input.node, "")
        delay(80L)
      }
      setFareInputValue(input.node, targetText)
      delay(INPUT_VERIFY_WAIT_MS)
      val checkRoot = rootInActiveWindow ?: return FareWriteResult(false, lastClamped)
      val checkNodes = InDriveScreenParser.collectNodes(checkRoot)
      if (InDriveScreenParser.isTargetFareVerified(checkNodes, targetText)) {
        return FareWriteResult(true, null)
      }
      val capHint = detectMaxCapFallback(checkNodes, amount, minAllowed)
      if (capHint != null) {
        lastClamped = capHint
      } else {
        val currentInputText = InDriveScreenParser.findCounterOfferInput(checkNodes)?.text.orEmpty()
        val parsed = RideEvaluator.parseCurrency(currentInputText)
        if (parsed != null && parsed in maxOf(1000, minAllowed) until amount) {
          lastClamped = parsed
        }
      }
    }
    return FareWriteResult(false, lastClamped)
  }

  /**
   * Paso 3: Abre el editor de contraoferta tocando '>' o deslizando de derecha a izquierda
   * con esperas en ms para ubicar y tocar el lápiz sin adelantarse a la animación.
   */
  private suspend fun openCounterOfferEditor(
    initialNodes: List<CapturedNode>
  ): List<CapturedNode>? {
    if (InDriveScreenParser.isCounterOfferEditorOpen(initialNodes)) return initialNodes

    // 1. Si el lápiz ya es visible, tocarlo y esperar
    InDriveScreenParser.findPencilButton(initialNodes)?.let { pencil ->
      if (performNodeClick(pencil)) {
        delay(PENCIL_OPEN_WAIT_MS)
        val after = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
        if (InDriveScreenParser.isCounterOfferEditorOpen(after)) return after
      }
    }

    // 2. Probar flecha '>' a la derecha de la fila de tarifas
    var currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: initialNodes
    InDriveScreenParser.findRightFareArrow(currentNodes)?.let { arrow ->
      if (performNodeClick(arrow)) {
        delay(SWIPE_SETTLE_WAIT_MS)
        currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
        if (InDriveScreenParser.isCounterOfferEditorOpen(currentNodes)) return currentNodes
        InDriveScreenParser.findPencilButton(currentNodes)?.let { pencilAfterArrow ->
          if (performNodeClick(pencilAfterArrow)) {
            delay(PENCIL_OPEN_WAIT_MS)
            val after = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
            if (InDriveScreenParser.isCounterOfferEditorOpen(after)) return after
          }
        }
      }
    }

    // 3. Deslizar horizontalmente de derecha a izquierda sobre "Ofrece tu tarifa" y esperar animación
    repeat(2) {
      currentNodes = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) } ?: return null
      if (InDriveScreenParser.isCounterOfferEditorOpen(currentNodes)) return currentNodes

      val swiped = swipeFareRowRightToLeftAndAwait(currentNodes)
      if (!swiped) return null
      delay(SWIPE_SETTLE_WAIT_MS)

      val afterSwipe = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
      if (InDriveScreenParser.isCounterOfferEditorOpen(afterSwipe)) return afterSwipe

      InDriveScreenParser.findPencilButton(afterSwipe)?.let { revealedPencil ->
        if (performNodeClick(revealedPencil)) {
          delay(PENCIL_OPEN_WAIT_MS)
          val afterPencil = rootInActiveWindow?.let { InDriveScreenParser.collectNodes(it) }.orEmpty()
          if (InDriveScreenParser.isCounterOfferEditorOpen(afterPencil)) return afterPencil
        }
      }
    }

    return rootInActiveWindow
      ?.let { InDriveScreenParser.collectNodes(it) }
      ?.takeIf { InDriveScreenParser.isCounterOfferEditorOpen(it) }
  }

  private suspend fun swipeFareRowRightToLeftAndAwait(nodes: List<CapturedNode>): Boolean {
    val normAll = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
    val fareHeader = InDriveScreenParser.findFareSectionHeader(nodes)
    if (!InDriveScreenParser.isOfferDetailView(normAll, nodes) || fareHeader == null) {
      return false
    }

    val fareChips = InDriveScreenParser.findDefaultFareChips(nodes)
    val screenWidth = resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(720f)
    val rowY = if (fareChips.isNotEmpty()) {
      fareChips.map { it.bounds.centerY() }.average().toFloat()
    } else {
      (fareHeader.bounds.bottom + 90).toFloat()
    }

    val startX = if (fareChips.isNotEmpty()) {
      fareChips.maxOf { it.bounds.right }.toFloat().coerceIn(screenWidth * 0.65f, screenWidth - 40f)
    } else {
      screenWidth * 0.86f
    }
    val endX = if (fareChips.isNotEmpty()) {
      fareChips.minOf { it.bounds.left }.toFloat().coerceIn(40f, screenWidth * 0.25f)
    } else {
      screenWidth * 0.14f
    }
    if (startX <= endX + 80f) return false

    val path = Path().apply {
      moveTo(startX, rowY)
      lineTo(endX, rowY)
    }
    val gesture = GestureDescription.Builder()
      .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
      .build()

    return withTimeoutOrNull(900L) {
      suspendCancellableCoroutine { cont ->
        val dispatched = dispatchGesture(
          gesture,
          object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
              if (cont.isActive) cont.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
              if (cont.isActive) cont.resume(false)
            }
          },
          null
        )
        if (!dispatched && cont.isActive) {
          cont.resume(false)
        }
      }
    } ?: false
  }

  private fun setFareInputValue(node: AccessibilityNodeInfo, targetText: String) {
    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val existingLen = node.text?.length ?: 0
    if (existingLen > 0) {
      val selArgs = Bundle().apply {
        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existingLen)
      }
      node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
    }
    val args = Bundle().apply {
      putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, targetText)
    }
    node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  private fun isCurrentlyOnWalletOrRecharge(nodes: List<CapturedNode>, normAll: String): Boolean {
    val screenHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1280)
    val hasWalletHeader = InDriveScreenParser.hasWalletHeaderOrSelectedTab(nodes, screenHeight)
    if (InDriveScreenParser.isWalletOrRechargeScreen(normAll, hasWalletHeader)) return true
    val hasPromoHeader = InDriveScreenParser.hasAchievementOrPromoHeaderOrTab(nodes, screenHeight)
    val hasFeedHeader = InDriveScreenParser.detectDriverAvailability(nodes, screenHeight) != DriverAvailabilityState.UNKNOWN
    return InDriveScreenParser.isAchievementOrPromoScreen(normAll, hasPromoHeader, hasFeedHeader)
  }

  private suspend fun recoverFromWalletOrRechargeScreen() {
    if (backSentForBlockedScreen) return
    val root = rootInActiveWindow ?: return
    val pkg = root.packageName?.toString().orEmpty()
    if (!InDriveScreenParser.isTargetDriverPackage(pkg, packageName)) return
    backSentForBlockedScreen = true
    downScrollSteps = 0
    lastWalletRecoveryAtMs = SystemClock.elapsedRealtime()
    PilotRuntimeState.appendLog(
      ScanActionType.INFO,
      "Logro/Cartera/Promo detectado",
      "Ejecutando GLOBAL_ACTION_BACK una sola vez"
    )
    performGlobalAction(GLOBAL_ACTION_BACK)
    delay(WALLET_RECOVERY_STEP_WAIT_MS)
  }

  private fun findScrollableFeedNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val screenHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1280)
    val bannerBottomY = InDriveScreenParser.findLowBalanceBannerBottomY(
      InDriveScreenParser.collectNodes(root)
    )
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var best: AccessibilityNodeInfo? = null
    var bestHeight = -1
    while (queue.isNotEmpty()) {
      val current = queue.removeFirst()
      if (current.isScrollable && !InDriveScreenParser.isLowBalanceBannerNode(current)) {
        val rect = Rect()
        current.getBoundsInScreen(rect)
        val height = rect.height()
        val hasScrollAction = current.actionList.any {
          it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id ||
            it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id ||
            it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id ||
            it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id
        }
        if ((hasScrollAction || current.actionList.isEmpty()) &&
          height > bestHeight &&
          (rect.bottom > bannerBottomY + 40 || height >= screenHeight / 4)
        ) {
          best = current
          bestHeight = height
        }
      }
      for (i in 0 until current.childCount) {
        current.getChild(i)?.let { queue.add(it) }
      }
    }
    return best
  }

  private fun buildSafeFeedScrollGesture(
    root: AccessibilityNodeInfo,
    scrollable: AccessibilityNodeInfo?,
    scrollDown: Boolean
  ): GestureDescription? {
    val metrics = resources.displayMetrics
    val screenWidth = metrics.widthPixels.toFloat().coerceAtLeast(720f)
    val screenHeight = metrics.heightPixels.toFloat().coerceAtLeast(1280f)
    val bannerBottomY = InDriveScreenParser.findLowBalanceBannerBottomY(
      InDriveScreenParser.collectNodes(root)
    ).toFloat()
    val containerRect = Rect()
    scrollable?.getBoundsInScreen(containerRect)
    val (safeTop, safeBottom) = InDriveScreenParser.computeSafeFeedScrollRange(
      screenHeight = screenHeight,
      bannerBottomY = bannerBottomY,
      containerTop = containerRect.top.toFloat(),
      containerBottom = containerRect.bottom.toFloat()
    ) ?: return null

    val x = if (containerRect.width() > 200) {
      containerRect.exactCenterX().coerceIn(screenWidth * 0.25f, screenWidth * 0.75f)
    } else {
      screenWidth * 0.50f
    }
    val startY = if (scrollDown) safeBottom else safeTop
    val endY = if (scrollDown) safeTop else safeBottom
    val path = Path().apply {
      moveTo(x, startY)
      lineTo(x, endY)
    }
    return GestureDescription.Builder()
      .addStroke(GestureDescription.StrokeDescription(path, 0L, SAFE_SCROLL_DURATION_MS))
      .build()
  }

  private suspend fun dispatchGestureAndAwait(gesture: GestureDescription): Boolean {
    return withTimeoutOrNull(900L) {
      suspendCancellableCoroutine { cont ->
        val dispatched = dispatchGesture(
          gesture,
          object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
              if (cont.isActive) cont.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
              if (cont.isActive) cont.resume(false)
            }
          },
          null
        )
        if (!dispatched && cont.isActive) {
          cont.resume(false)
        }
      }
    } ?: false
  }

  private fun scrollNextServiceCard(root: AccessibilityNodeInfo): Boolean {
    val scrollable = findScrollableFeedNode(root) ?: return false
    val canScrollForward = scrollable.actionList.any {
      it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id ||
        it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
    }
    if (!canScrollForward) return false
    val gesture = buildSafeFeedScrollGesture(root, scrollable, scrollDown = true)
    if (gesture != null && dispatchGesture(gesture, null, null)) {
      return true
    }
    return scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
  }

  private suspend fun returnToFeedTopAndRestart() {
    val maxBackSteps = (downScrollSteps + 2).coerceIn(3, 6)
    var scrolledUp = false
    repeat(maxBackSteps) {
      val root = rootInActiveWindow ?: return@repeat
      val nodes = InDriveScreenParser.collectNodes(root)
      val norm = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
      if (isCurrentlyOnWalletOrRecharge(nodes, norm)) {
        recoverFromWalletOrRechargeScreen()
        return
      }
      val scrollable = findScrollableFeedNode(root) ?: return@repeat
      val canScrollBackward = scrollable.actionList.any {
        it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id ||
          it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
      }
      if (!canScrollBackward) {
        return@repeat
      }
      val gesture = buildSafeFeedScrollGesture(root, scrollable, scrollDown = false)
      val moved = (gesture != null && dispatchGestureAndAwait(gesture)) ||
        scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
      if (!moved) {
        return@repeat
      }
      scrolledUp = true
      delay(180L)
    }
    downScrollSteps = 0
    lastScrollAtMs = SystemClock.elapsedRealtime()
    if (scrolledUp) {
      PilotRuntimeState.appendLog(
        ScanActionType.INFO,
        "Tope >4 km · Volviendo arriba",
        "Reiniciando barrido en primeros servicios"
      )
      delay(350L)
      lastScrollAtMs = SystemClock.elapsedRealtime()
    }
  }

  private fun performNodeClick(captured: CapturedNode): Boolean {
    if (InDriveScreenParser.containsLowBalanceBannerText(captured.text) ||
      InDriveScreenParser.isLowBalanceBannerNode(captured.node)
    ) {
      return false
    }
    var target: AccessibilityNodeInfo? = captured.node
    while (target != null) {
      if (InDriveScreenParser.isLowBalanceBannerNode(target)) {
        return false
      }
      if (target.isClickable && target.isEnabled) {
        if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
          return true
        }
      }
      target = target.parent
    }
    val bounds = captured.bounds
    if (bounds.width() > 0 && bounds.height() > 0) {
      val screenHeight = resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1280f)
      if (bounds.exactCenterY() < screenHeight * 0.45f) {
        val bannerBottom = rootInActiveWindow?.let {
          InDriveScreenParser.findLowBalanceBannerBottomY(InDriveScreenParser.collectNodes(it))
        } ?: 0
        if (bannerBottom > 0 && bounds.exactCenterY() <= bannerBottom + 8f) {
          return false
        }
      }
      val path = Path().apply {
        moveTo(bounds.exactCenterX(), bounds.exactCenterY())
      }
      val gesture = GestureDescription.Builder()
        .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
        .build()
      return dispatchGesture(gesture, null, null)
    }
    return false
  }

  private fun currentScreenNorm(): String {
    val root = rootInActiveWindow ?: return ""
    return RideEvaluator.normalizeText(
      InDriveScreenParser.collectNodes(root).joinToString(" ") { it.text }
    )
  }

  private fun triggerAcceptedRidePause(reason: String) {
    if (!PilotRuntimeState.acceptanceGuard.tryAcquire()) return
    sawRatingScreen = false
    downScrollSteps = 0
    val jobToCancel = processingJob
    processingJob = null
    PilotRuntimeState.pauseForTrip(reason)
    acceptanceTransitionJob?.cancel()
    acceptanceTransitionJob = serviceScope.launch {
      try {
        delay(POST_ACCEPT_STABILIZE_MS)
        if (!PilotRuntimeState.pausedForTrip.value || PilotRuntimeState.scannerActive.value) {
          return@launch
        }
        val root = rootInActiveWindow ?: return@launch
        val pkg = root.packageName?.toString().orEmpty()
        if (!InDriveScreenParser.isTargetDriverPackage(pkg, packageName)) return@launch
        val nodes = InDriveScreenParser.collectNodes(root)
        val screenHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1280)
        val availability = InDriveScreenParser.detectDriverAvailability(nodes, screenHeight)
        if (availability == DriverAvailabilityState.BUSY) {
          PilotRuntimeState.appendLog(
            ScanActionType.INFO,
            "inDrive ya en Ocupado",
            "Bot en ${PilotRuntimeState.STATUS_PAUSED_FOR_TRIP}"
          )
          return@launch
        }
        val target = InDriveScreenParser.findBusyToggleNode(nodes, screenHeight, availability)
        if (target != null && clickBusyToggleNode(target, nodes)) {
          PilotRuntimeState.appendLog(
            ScanActionType.INFO,
            "Estado cambiado a Ocupado",
            "Bot en ${PilotRuntimeState.STATUS_PAUSED_FOR_TRIP} · reanudar desde burbuja"
          )
        } else {
          PilotRuntimeState.appendLog(
            ScanActionType.INFO,
            "Control Ocupado no visible",
            "Bot en ${PilotRuntimeState.STATUS_PAUSED_FOR_TRIP} · cambia a Ocupado si aplica"
          )
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (_: Exception) {
        PilotRuntimeState.appendLog(
          ScanActionType.INFO,
          "Espera post-aceptación completada",
          "Bot en ${PilotRuntimeState.STATUS_PAUSED_FOR_TRIP}"
        )
      } finally {
        acceptanceTransitionJob = null
      }
    }
    jobToCancel?.cancel()
  }

  private fun clickBusyToggleNode(target: CapturedNode, nodes: List<CapturedNode>): Boolean {
    if (performNodeClick(target)) return true
    val bounds = target.bounds
    if (bounds.width() <= 0 || bounds.height() <= 0) return false
    val cy = bounds.exactCenterY()
    val bannerNodes = nodes.filter { captured ->
      captured.bounds.top in 0..1000 &&
        captured.bounds.bottom > 0 &&
        captured.bounds.height() in 1..380 &&
        (InDriveScreenParser.containsLowBalanceBannerText(captured.text) ||
          InDriveScreenParser.isLowBalanceBannerNode(captured.node))
    }
    if (bannerNodes.isEmpty()) return false
    val bannerBottom = bannerNodes.maxOf { it.bounds.bottom }
    val bannerTop = bannerNodes.minOf { it.bounds.top }
    if (cy <= bannerBottom + 8f && cy < bannerTop - 8f) {
      val path = Path().apply { moveTo(bounds.exactCenterX(), cy) }
      val gesture = GestureDescription.Builder()
        .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
        .build()
      return dispatchGesture(gesture, null, null)
    }
    return false
  }

  private fun triggerLockout(config: PilotConfig) {
    PilotRuntimeState.triggerNoDisponibleLockout()
    voiceAnnouncer?.speakIfEnabled(
      "No disponible, pausa de treinta segundos",
      config.vozTtsActiva
    )
    serviceScope.launch {
      while (isActive) {
        if (PilotRuntimeState.refreshLockoutRemaining() <= 0L) break
        delay(500L)
      }
    }
  }

  private fun recordAnalysis(
    decision: EvaluationDecision,
    label: String,
    targetFare: Int?,
    detail: String
  ) {
    val m = decision.metrics
    preferences.appendAnalysisRecord(
      pickupMeters = m.pickupMeters,
      tripMeters = m.tripMeters,
      initialFare = m.fare,
      targetFare = targetFare,
      valuePerKm = m.valuePerKm.roundToInt(),
      decision = label,
      detail = detail
    )
  }

  private fun isOfferBlockedByCooldown(fingerprint: String): Boolean {
    if (PilotRuntimeState.lockoutController.shouldDebounce(fingerprint)) return true
    val at = recentHandledOffers[fingerprint] ?: return false
    val elapsed = SystemClock.elapsedRealtime() - at
    if (elapsed > HANDLED_FINGERPRINT_TTL_MS) {
      recentHandledOffers.remove(fingerprint)
      return false
    }
    return true
  }

  private fun markOfferHandled(vararg fingerprints: String) {
    val now = SystemClock.elapsedRealtime()
    recentHandledOffers.entries.removeAll { now - it.value > HANDLED_FINGERPRINT_TTL_MS }
    fingerprints.filter { it.isNotBlank() }.forEach { fp ->
      PilotRuntimeState.lockoutController.markActionExecuted(fp)
      recentHandledOffers[fp] = now
    }
  }

  private sealed class CounterOfferOutcome {
    data class Submitted(val effectiveFare: Int, val usedCapFallback: Boolean) : CounterOfferOutcome()
    data class AcceptedImmediately(val effectiveFare: Int, val usedCapFallback: Boolean) : CounterOfferOutcome()
    data object NoDisponible : CounterOfferOutcome()
    data class UnavailableToCounter(
      val reason: String,
      val blockedByFloor: Boolean = false
    ) : CounterOfferOutcome()
  }

  companion object {
    private const val SCAN_POLL_INTERVAL_MS = 350L
    private const val POST_ACCEPT_STABILIZE_MS = 1_200L
    private const val SCROLL_COOLDOWN_MS = 700L
    private const val SAFE_SCROLL_DURATION_MS = 280L
    private const val SAFE_SCROLL_SETTLE_MS = 340L
    private const val WALLET_RECOVERY_COOLDOWN_MS = 1_200L
    private const val WALLET_RECOVERY_STEP_WAIT_MS = 380L
    private const val DETAIL_OPEN_WAIT_MS = 800L
    private const val DETAIL_POLL_STEP_MS = 160L
    private const val SWIPE_SETTLE_WAIT_MS = 420L
    private const val PENCIL_OPEN_WAIT_MS = 380L
    private const val INPUT_OPEN_WAIT_MS = 320L
    private const val INPUT_VERIFY_WAIT_MS = 320L
    private const val CAP_READ_WAIT_MS = 480L
    private const val PROBE_SUBMIT_WAIT_MS = 850L
    private const val PROBE_RETRY_READ_WAIT_MS = 150L
    private const val HANDLED_FINGERPRINT_TTL_MS = 45_000L
  }
}
