package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.PilotConfig
import com.example.data.PilotPreferences
import com.example.engine.EvaluationDecision
import com.example.engine.PilotRuntimeState
import com.example.engine.RideEvaluator
import com.example.engine.RideOffer
import com.example.engine.ScanActionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RutaPilotAccessibilityService : AccessibilityService() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private lateinit var preferences: PilotPreferences
  private var voiceAnnouncer: VoiceAnnouncer? = null
  private var processingJob: Job? = null
  private var sawRatingScreen = false
  private var lastOpenedDetailFingerprint: String = ""
  private var lastScrolledFingerprint: String = ""
  private val recentCounterOfferedAt = HashMap<String, Long>()

  override fun onServiceConnected() {
    super.onServiceConnected()
    preferences = PilotPreferences(this)
    voiceAnnouncer = VoiceAnnouncer(this)
    PilotRuntimeState.setAccessibilityConnected(true)
    PilotRuntimeState.appendLog(
      ScanActionType.INFO,
      "Servicio de accesibilidad activo",
      "RutaPilot conectado para lectura manos libres"
    )
  }

  override fun onDestroy() {
    processingJob?.cancel()
    serviceScope.cancel()
    voiceAnnouncer?.shutdown()
    voiceAnnouncer = null
    PilotRuntimeState.setAccessibilityConnected(false)
    super.onDestroy()
  }

  override fun onInterrupt() {
    PilotRuntimeState.appendLog(
      ScanActionType.INFO,
      "Accesibilidad interrumpida",
      "El sistema pausó temporalmente el lector"
    )
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val pkg = event.packageName?.toString().orEmpty()
    if (!isTargetDriverPackage(pkg)) return

    val root = rootInActiveWindow ?: return
    val nodes = collectNodes(root)
    if (nodes.isEmpty()) return

    val config = preferences.config.value
    val joinedText = nodes.joinToString(" | ") { it.text }.trim()
    val normAll = RideEvaluator.normalizeText(joinedText)

    // 1. Detect post-ride rating / completion screen and auto-resume scanning
    if (isRatingOrCompletionScreen(normAll)) {
      sawRatingScreen = true
      val submitRatingBtn = findNodeByKeywords(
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

    if (sawRatingScreen && isOfferListOrFeed(normAll)) {
      sawRatingScreen = false
      if (!PilotRuntimeState.scannerActive.value) {
        PilotRuntimeState.recordResumeAfterRating()
        voiceAnnouncer?.speakIfEnabled("Escaneo reanudado", config.vozTtsActiva)
      }
    }

    // Only scan offers when scanner AND floating bubble are active
    if (!PilotRuntimeState.scannerActive.value || !PilotRuntimeState.bubbleRunning.value) {
      return
    }

    // 2. Detect "NO DISPONIBLE" -> trigger 30,000 ms lockout
    if (isNoDisponibleScreen(normAll)) {
      if (!PilotRuntimeState.lockoutController.isLockedOut()) {
        PilotRuntimeState.triggerNoDisponibleLockout()
        voiceAnnouncer?.speakIfEnabled(
          "No disponible, pausa de treinta segundos",
          config.vozTtsActiva
        )
        scheduleLockoutCountdown()
      }
      return
    }

    if (PilotRuntimeState.refreshLockoutRemaining() > 0L) {
      return
    }

    // 3. Parse offer card and execute with anti-debounce + verification
    val offer = parseRideOffer(nodes, normAll) ?: return
    if (isRecentlyCounterOffered(offer.idFingerprint)) {
      if (isOfferListOrFeed(normAll) &&
        !isOfferDetailView(normAll, nodes) &&
        lastScrolledFingerprint != offer.idFingerprint
      ) {
        lastScrolledFingerprint = offer.idFingerprint
        scrollNextServiceCard(root)
      }
      return
    }
    if (PilotRuntimeState.lockoutController.shouldDebounce(offer.idFingerprint)) {
      return
    }

    if (processingJob?.isActive == true) return
    processingJob = serviceScope.launch {
      processOffer(offer, nodes, normAll, config)
    }
  }

  private suspend fun processOffer(
    initialOffer: RideOffer,
    initialNodes: List<CapturedNode>,
    initialNormAll: String,
    config: PilotConfig
  ) {
    var activeOffer = initialOffer
    var activeNodes = initialNodes
    var decision = RideEvaluator.evaluate(activeOffer, config)

    // Si el servicio es viable (o falta kilometraje real en tarjeta colapsada), abrir vista de detalle
    val needsDetailForMileage =
      decision !is EvaluationDecision.Reject ||
        (initialOffer.tripMeters == 0 && decision.reason.startsWith("Recogida "))
    if (needsDetailForMileage &&
      !isOfferDetailView(initialNormAll, initialNodes) &&
      lastOpenedDetailFingerprint != initialOffer.idFingerprint
    ) {
      if (openOfferDetailCard(initialNodes)) {
        lastOpenedDetailFingerprint = initialOffer.idFingerprint
        delay(350L)
        val detailRoot = rootInActiveWindow
        if (detailRoot != null) {
          val detailNodes = collectNodes(detailRoot)
          val detailNorm = RideEvaluator.normalizeText(detailNodes.joinToString(" | ") { it.text })
          if (isNoDisponibleScreen(detailNorm)) {
            PilotRuntimeState.triggerNoDisponibleLockout()
            voiceAnnouncer?.speakIfEnabled(
              "No disponible, pausa de treinta segundos",
              config.vozTtsActiva
            )
            scheduleLockoutCountdown()
            return
          }
          val parsedDetail = parseRideOffer(detailNodes, detailNorm)
          if (parsedDetail != null) {
            activeOffer = parsedDetail
            activeNodes = detailNodes
            decision = RideEvaluator.evaluate(activeOffer, config)
            PilotRuntimeState.appendLog(
              ScanActionType.INFO,
              "Detalle abierto · ${activeOffer.pickupMeters + activeOffer.tripMeters} m",
              "Recogida ${activeOffer.pickupMeters} m + Trayecto ${activeOffer.tripMeters} m"
            )
          }
        }
      }
    }

    when (decision) {
      is EvaluationDecision.Reject -> {
        val hidden = dismissOfferViaHideMenu(activeNodes)
        PilotRuntimeState.lockoutController.markActionExecuted(activeOffer.idFingerprint)
        if (hidden) {
          delay(180L)
          if (confirmCardChangedOrDismissed(activeOffer.idFingerprint)) {
            PilotRuntimeState.recordDecision(decision, decision.reason)
            recordAnalysis(decision, "DESCARTADO", null, decision.reason)
            voiceAnnouncer?.speakIfEnabled("Oferta descartada", config.vozTtsActiva)
          }
        } else {
          // No bloquea la lista: registra y avanza al siguiente servicio sin arrastres
          PilotRuntimeState.recordDecision(decision, "${decision.reason} (Ocultar no disponible)")
          recordAnalysis(decision, "DESCARTADO", null, "${decision.reason} (Ocultar no disponible)")
        }
      }

      is EvaluationDecision.CounterOffer -> {
        when (val outcome = executeAndVerifyCounterOffer(activeNodes, decision.targetFare)) {
          CounterOfferOutcome.NoDisponible -> {
            PilotRuntimeState.triggerNoDisponibleLockout()
            voiceAnnouncer?.speakIfEnabled(
              "No disponible, pausa de treinta segundos",
              config.vozTtsActiva
            )
            scheduleLockoutCountdown()
          }

          CounterOfferOutcome.AcceptedImmediately -> {
            markCounterOfferHandled(initialOffer.idFingerprint, activeOffer.idFingerprint)
            PilotRuntimeState.recordDecision(decision, "${decision.reason} · Aceptada")
            recordAnalysis(decision, "CONTRAOFERTADO", decision.targetFare, "${decision.reason} · Aceptada")
            voiceAnnouncer?.speakIfEnabled("Contraoferta aceptada", config.vozTtsActiva)
          }

          CounterOfferOutcome.Submitted -> {
            markCounterOfferHandled(initialOffer.idFingerprint, activeOffer.idFingerprint)
            PilotRuntimeState.recordDecision(decision, decision.reason)
            recordAnalysis(decision, "CONTRAOFERTADO", decision.targetFare, decision.reason)
            voiceAnnouncer?.speakIfEnabled("Contraoferta enviada", config.vozTtsActiva)
            advancePastPendingCounterOffer()
          }

          is CounterOfferOutcome.UnavailableToCounter -> {
            // Solo descartar por "Ocultar" si en pantalla resulta inviable contraofertar
            val currentNodes = rootInActiveWindow?.let { collectNodes(it) } ?: activeNodes
            val hidden = dismissOfferViaHideMenu(currentNodes)
            PilotRuntimeState.lockoutController.markActionExecuted(activeOffer.idFingerprint)
            val fallbackDecision = EvaluationDecision.Reject(
              decision.metrics,
              "Inviable contraofertar $${decision.targetFare}"
            )
            val detail = if (hidden) "${outcome.reason} · Ocultado" else outcome.reason
            PilotRuntimeState.recordDecision(fallbackDecision, detail)
            recordAnalysis(decision, "DESCARTADO", decision.targetFare, detail)
          }
        }
      }

      is EvaluationDecision.AcceptQuickClick -> {
        val acceptBtn = findNodeByKeywords(
          activeNodes,
          listOf("aceptar", "tomar viaje", "confirmar", "accept")
        )
        if (acceptBtn != null && performNodeClick(acceptBtn)) {
          PilotRuntimeState.lockoutController.markActionExecuted(activeOffer.idFingerprint)
          delay(180L)
          if (confirmActionOnScreen(activeOffer.idFingerprint, expectedKeywords = listOf("aceptado", "en camino", "llegando", "recoger", "cancelar viaje"))) {
            PilotRuntimeState.recordDecision(decision, decision.reason)
            recordAnalysis(decision, "ACEPTADO", null, decision.reason)
            voiceAnnouncer?.speakIfEnabled("Viaje aceptado", config.vozTtsActiva)
          } else {
            val postRoot = rootInActiveWindow
            val postNorm = postRoot?.let {
              RideEvaluator.normalizeText(collectNodes(it).joinToString(" ") { n -> n.text })
            }.orEmpty()
            if (isNoDisponibleScreen(postNorm)) {
              PilotRuntimeState.triggerNoDisponibleLockout()
              voiceAnnouncer?.speakIfEnabled(
                "No disponible, pausa de treinta segundos",
                config.vozTtsActiva
              )
              scheduleLockoutCountdown()
            } else {
              PilotRuntimeState.recordDecision(decision, decision.reason)
              recordAnalysis(decision, "ACEPTADO", null, decision.reason)
              voiceAnnouncer?.speakIfEnabled("Viaje aceptado", config.vozTtsActiva)
            }
          }
        }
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
      valuePerKm = kotlin.math.round(m.valuePerKm).toInt(),
      decision = label,
      detail = detail
    )
  }

  /**
   * Descarta la tarjeta tocando el botón de opciones (⋮) y haciendo clic directo en "Ocultar",
   * sin gestos de arrastre/deslizamiento.
   */
  private suspend fun dismissOfferViaHideMenu(nodes: List<CapturedNode>): Boolean {
    // 1) Si "Ocultar" ya está visible en pantalla, clic directo
    findHideMenuItem(nodes)?.let { hideDirect ->
      if (performNodeClick(hideDirect)) return true
    }

    // 2) Localizar y tocar el botón de menú/opciones (⋮) de la tarjeta
    val overflowBtn = findOverflowMenuButton(nodes) ?: return false
    if (!performNodeClick(overflowBtn)) return false

    // 3) Esperar brevemente el menú ("Quejarse", "Ocultar", "Seleccionar en el mapa") y tocar "Ocultar"
    repeat(2) { attempt ->
      delay(if (attempt == 0) 220L else 180L)
      val menuRoot = rootInActiveWindow ?: return@repeat
      val menuNodes = collectNodes(menuRoot)
      val hideBtn = findHideMenuItem(menuNodes)
      if (hideBtn != null && performNodeClick(hideBtn)) {
        return true
      }
    }

    // Si se abrió el menú pero "Ocultar" no respondió, cerrar popup para no bloquear el escaneo
    val openNorm = rootInActiveWindow?.let {
      RideEvaluator.normalizeText(collectNodes(it).joinToString(" ") { n -> n.text })
    }.orEmpty()
    if (openNorm.contains("quejarse") || openNorm.contains("seleccionar en el mapa")) {
      performGlobalAction(GLOBAL_ACTION_BACK)
      delay(120L)
    }
    return false
  }

  private fun findHideMenuItem(nodes: List<CapturedNode>): CapturedNode? {
    return nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm == "ocultar" || norm.startsWith("ocultar ") || norm == "hide"
    }
  }

  private fun findOverflowMenuButton(nodes: List<CapturedNode>): CapturedNode? {
    val byLabelOrId = nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      val viewId = captured.viewId.lowercase()
      norm == "⋮" || norm == "..." ||
        norm.contains("mas opciones") || norm.contains("more options") ||
        norm.contains("menu") || norm.contains("opciones") ||
        viewId.contains("more") || viewId.contains("overflow") || viewId.contains("menu")
    }
    if (byLabelOrId != null) return byLabelOrId

    // Botón compacto clickeable sin texto largo (icono ⋮ en la esquina de la tarjeta)
    return nodes.firstOrNull { captured ->
      captured.isClickable &&
        captured.text.isBlank() &&
        captured.bounds.width() in 24..180 &&
        captured.bounds.height() in 24..180
    }
  }

  /**
   * Toca la tarjeta del servicio viable para abrir la vista/pantallazo de detalle con el kilometraje real.
   */
  private fun openOfferDetailCard(nodes: List<CapturedNode>): Boolean {
    val overflowBtn = findOverflowMenuButton(nodes)
    val detailTrigger = nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      val isActionBtn = norm.contains("aceptar") || norm.contains("ofrecer") ||
        norm.contains("rechazar") || norm.contains("ocultar") ||
        norm.contains("quejarse") || captured == overflowBtn
      !isActionBtn &&
        captured.bounds.width() > 260 &&
        captured.bounds.height() in 60..700 &&
        (captured.isClickable || captured.text.length >= 6)
    } ?: return false
    return performNodeClick(detailTrigger)
  }

  private fun isOfferDetailView(normAll: String, nodes: List<CapturedNode>): Boolean {
    val hasEditable = nodes.any { it.isEditable }
    return hasEditable ||
      normAll.contains("ofrece tu tarifa") ||
      normAll.contains("seleccionar en el mapa") ||
      normAll.contains("distancia total") ||
      normAll.contains("detalles del viaje") ||
      normAll.contains("ruta en el mapa")
  }

  private suspend fun executeAndVerifyCounterOffer(
    initialNodes: List<CapturedNode>,
    targetFare: Int
  ): CounterOfferOutcome {
    val editorNodes = openCounterOfferEditor(initialNodes)
      ?: return CounterOfferOutcome.UnavailableToCounter("No se abrió 'Ofrece tu tarifa'")

    val targetText = targetFare.toString()
    val inputNode = findCounterOfferInput(editorNodes)

    if (inputNode != null) {
      setFareInputValue(inputNode.node, targetText)
      delay(200L)
    } else {
      val fareChip = editorNodes.firstOrNull { node ->
        val parsed = RideEvaluator.parseCurrency(node.text)
        node.isClickable && parsed != null && parsed >= targetFare
      } ?: return CounterOfferOutcome.UnavailableToCounter("Sin campo COL$ editable")
      performNodeClick(fareChip)
      delay(180L)
    }

    var verifiedRoot = rootInActiveWindow
      ?: return CounterOfferOutcome.UnavailableToCounter("Ventana inactiva")
    var verifiedNodes = collectNodes(verifiedRoot)
    if (!isTargetFareVerified(verifiedNodes, targetText)) {
      findCounterOfferInput(verifiedNodes)?.let { retryInput ->
        setFareInputValue(retryInput.node, targetText)
        delay(200L)
        verifiedRoot = rootInActiveWindow
          ?: return CounterOfferOutcome.UnavailableToCounter("Ventana inactiva")
        verifiedNodes = collectNodes(verifiedRoot)
      }
    }

    if (!isTargetFareVerified(verifiedNodes, targetText)) {
      PilotRuntimeState.appendLog(
        ScanActionType.INFO,
        "Verificación fallida",
        "No se confirmó $$targetFare en pantalla antes de enviar"
      )
      return CounterOfferOutcome.UnavailableToCounter("No se confirmó $$targetFare en COL$")
    }

    val sendBtn = findFareSubmitButton(verifiedNodes)
      ?: return CounterOfferOutcome.UnavailableToCounter("Botón 'Oferta' no encontrado")

    if (!performNodeClick(sendBtn)) {
      return CounterOfferOutcome.UnavailableToCounter("Error al pulsar 'Oferta'")
    }

    // Espera breve para comprobar si el pasajero acepta, rechaza o queda pendiente
    repeat(2) {
      delay(260L)
      val postRoot = rootInActiveWindow ?: return CounterOfferOutcome.Submitted
      val postNodes = collectNodes(postRoot)
      val postNorm = RideEvaluator.normalizeText(postNodes.joinToString(" ") { it.text })
      if (isNoDisponibleScreen(postNorm)) {
        return CounterOfferOutcome.NoDisponible
      }
      if (isImmediateAcceptance(postNorm)) {
        return CounterOfferOutcome.AcceptedImmediately
      }
      if (postNorm.contains("oferta rechazada") || postNorm.contains("rechazo tu oferta")) {
        return CounterOfferOutcome.Submitted
      }
    }

    return CounterOfferOutcome.Submitted
  }

  private suspend fun openCounterOfferEditor(
    initialNodes: List<CapturedNode>
  ): List<CapturedNode>? {
    if (isCounterOfferEditorOpen(initialNodes)) return initialNodes

    repeat(3) { attempt ->
      val currentNodes = if (attempt == 0) {
        initialNodes
      } else {
        rootInActiveWindow?.let { collectNodes(it) } ?: return null
      }
      if (isCounterOfferEditorOpen(currentNodes)) return currentNodes

      val trigger = findCounterOfferTrigger(currentNodes) ?: return null
      if (!performNodeClick(trigger)) return null
      delay(260L)

      val afterNodes = rootInActiveWindow?.let { collectNodes(it) }.orEmpty()
      if (isCounterOfferEditorOpen(afterNodes)) return afterNodes
    }

    return rootInActiveWindow?.let { collectNodes(it) }?.takeIf { isCounterOfferEditorOpen(it) }
  }

  private fun isCounterOfferEditorOpen(nodes: List<CapturedNode>): Boolean {
    val norm = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
    val hasHeader = norm.contains("ofrece tu tarifa") || norm.contains("offer your fare")
    val hasEditable = nodes.any { it.isEditable }
    return hasEditable || (hasHeader && findFareSubmitButton(nodes) != null)
  }

  private fun findCounterOfferTrigger(nodes: List<CapturedNode>): CapturedNode? {
    val overflowBtn = findOverflowMenuButton(nodes)

    // 1. Etiqueta o icono explícito de flechita (>), lápiz o contraoferta
    val byKeyword = nodes.firstOrNull { captured ->
      if (captured == overflowBtn) return@firstOrNull false
      val norm = RideEvaluator.normalizeText(captured.text)
      if (norm.contains("aceptar") || norm.contains("accept") ||
        norm.contains("ocultar") || norm.contains("quejarse")
      ) {
        return@firstOrNull false
      }
      val rawTrim = captured.text.trim()
      rawTrim == ">" || rawTrim == "›" || rawTrim == "❯" || rawTrim == "→" ||
        norm.contains("ofrece tu tarifa") ||
        norm.contains("otro precio") ||
        norm.contains("cambiar tarifa") ||
        norm.contains("editar tarifa") ||
        norm.contains("contraoferta") ||
        norm.contains("ofrecer") ||
        norm.contains("proponer") ||
        norm.contains("editar") ||
        norm.contains("lapiz") ||
        norm.contains("pencil")
    }
    if (byKeyword != null) return byKeyword

    // 2. Por resource-id de edición / lápiz / flecha / tarifa
    val byId = nodes.firstOrNull { captured ->
      if (captured == overflowBtn) return@firstOrNull false
      val id = captured.viewId.lowercase()
      val excluded = id.contains("accept") || id.contains("reject") ||
        id.contains("hide") || id.contains("more") || id.contains("overflow") ||
        id.contains("menu") || id.contains("back") || id.contains("close")
      !excluded && (
        id.contains("pencil") || id.contains("edit") || id.contains("arrow") ||
          id.contains("chevron") || id.contains("counter") || id.contains("fare") ||
          id.contains("price") || id.contains("offer")
        )
    }
    if (byId != null) return byId

    // 3. Icono compacto (> / lápiz) o fila clickeable junto al monto COL$
    val fareNode = nodes.firstOrNull { captured ->
      val text = captured.text
      (text.contains("$") || text.contains("col", ignoreCase = true)) &&
        (RideEvaluator.parseCurrency(text) ?: 0) >= 1000
    }
    if (fareNode != null) {
      val fareY = fareNode.bounds.centerY()
      val adjacentButton = nodes.firstOrNull { captured ->
        if (captured == overflowBtn || !captured.isClickable) return@firstOrNull false
        val norm = RideEvaluator.normalizeText(captured.text)
        if (norm.contains("aceptar") || norm.contains("ocultar")) return@firstOrNull false
        kotlin.math.abs(captured.bounds.centerY() - fareY) <= 180 &&
          captured.bounds.width() in 20..260 &&
          captured.bounds.height() in 20..220
      }
      if (adjacentButton != null) return adjacentButton

      if (fareNode.isClickable) return fareNode
    }

    return null
  }

  private fun findCounterOfferInput(nodes: List<CapturedNode>): CapturedNode? {
    return nodes.firstOrNull { node ->
      if (!node.isEditable) return@firstOrNull false
      val id = node.viewId.lowercase()
      node.text.contains("$") ||
        node.text.contains("col", ignoreCase = true) ||
        RideEvaluator.parseCurrency(node.text) != null ||
        id.contains("fare") || id.contains("price") ||
        id.contains("amount") || id.contains("tarifa") || id.contains("offer")
    } ?: nodes.firstOrNull { it.isEditable }
  }

  private fun setFareInputValue(node: AccessibilityNodeInfo, targetText: String) {
    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val args = Bundle().apply {
      putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, targetText)
    }
    node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  private fun isTargetFareVerified(nodes: List<CapturedNode>, targetText: String): Boolean {
    return nodes.any { node ->
      val numeric = node.text.replace(Regex("""[^\d]"""), "")
      numeric == targetText || numeric.contains(targetText)
    }
  }

  private fun findFareSubmitButton(nodes: List<CapturedNode>): CapturedNode? {
    val validNodes = nodes.filter { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm.isNotEmpty() && !norm.contains("ofrece tu tarifa") && !norm.contains("no disponible")
    }
    return validNodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      captured.isClickable && (
        norm == "oferta" || norm == "enviar oferta" || norm == "enviar" ||
          norm == "ofrecer" || norm == "offer" || norm == "send"
        )
    } ?: validNodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm == "oferta" || norm == "enviar oferta" || norm == "enviar" || norm == "offer"
    } ?: validNodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      captured.isClickable && (
        norm.contains("oferta") || norm.contains("enviar") ||
          norm.contains("ofrecer") || norm.contains("solicitar") || norm.contains("confirmar")
        )
    }
  }

  private fun isImmediateAcceptance(normAll: String): Boolean {
    return normAll.contains("aceptado") ||
      normAll.contains("en camino") ||
      normAll.contains("llegando") ||
      normAll.contains("recoger") ||
      normAll.contains("cancelar viaje") ||
      normAll.contains("ir al punto")
  }

  private suspend fun advancePastPendingCounterOffer() {
    val currentRoot = rootInActiveWindow ?: return
    val currentNodes = collectNodes(currentRoot)
    val currentNorm = RideEvaluator.normalizeText(currentNodes.joinToString(" | ") { it.text })
    if (isOfferDetailView(currentNorm, currentNodes)) {
      performGlobalAction(GLOBAL_ACTION_BACK)
      delay(180L)
    }
  }

  private fun scrollNextServiceCard(root: AccessibilityNodeInfo): Boolean {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty()) {
      val current = queue.removeFirst()
      if (current.isScrollable) {
        return current.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
      }
      for (i in 0 until current.childCount) {
        current.getChild(i)?.let { queue.add(it) }
      }
    }
    return false
  }

  private fun markCounterOfferHandled(initialFingerprint: String, activeFingerprint: String) {
    PilotRuntimeState.lockoutController.markActionExecuted(activeFingerprint)
    markCounterOffered(initialFingerprint)
    markCounterOffered(activeFingerprint)
  }

  private fun isRecentlyCounterOffered(fingerprint: String): Boolean {
    val at = recentCounterOfferedAt[fingerprint] ?: return false
    val elapsed = android.os.SystemClock.elapsedRealtime() - at
    if (elapsed > COUNTEROFFER_FINGERPRINT_TTL_MS) {
      recentCounterOfferedAt.remove(fingerprint)
      return false
    }
    return true
  }

  private fun markCounterOffered(fingerprint: String) {
    if (fingerprint.isBlank()) return
    val now = android.os.SystemClock.elapsedRealtime()
    recentCounterOfferedAt.entries.removeAll { now - it.value > COUNTEROFFER_FINGERPRINT_TTL_MS }
    recentCounterOfferedAt[fingerprint] = now
  }

  private sealed class CounterOfferOutcome {
    data object Submitted : CounterOfferOutcome()
    data object AcceptedImmediately : CounterOfferOutcome()
    data object NoDisponible : CounterOfferOutcome()
    data class UnavailableToCounter(val reason: String) : CounterOfferOutcome()
  }

  companion object {
    private const val COUNTEROFFER_FINGERPRINT_TTL_MS = 60_000L
  }

  private fun confirmCardChangedOrDismissed(previousFingerprint: String): Boolean {
    val root = rootInActiveWindow ?: return true
    val nodes = collectNodes(root)
    val normAll = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
    val newOffer = parseRideOffer(nodes, normAll)
    return newOffer == null || newOffer.idFingerprint != previousFingerprint
  }

  private fun confirmActionOnScreen(
    previousFingerprint: String,
    expectedKeywords: List<String>
  ): Boolean {
    val root = rootInActiveWindow ?: return false
    val nodes = collectNodes(root)
    val normAll = RideEvaluator.normalizeText(nodes.joinToString(" | ") { it.text })
    return expectedKeywords.any { normAll.contains(it) } || confirmCardChangedOrDismissed(previousFingerprint)
  }

  private fun scheduleLockoutCountdown() {
    serviceScope.launch {
      while (isActive) {
        val rem = PilotRuntimeState.refreshLockoutRemaining()
        if (rem <= 0L) break
        delay(500L)
      }
    }
  }

  private fun isTargetDriverPackage(pkg: String): Boolean {
    if (pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui") return false
    return pkg.contains("indrive", ignoreCase = true) ||
      pkg.equals("sinet.startup.inDriver", ignoreCase = true)
  }

  private fun isNoDisponibleScreen(normAll: String): Boolean {
    return normAll.contains("no disponible") ||
      normAll.contains("no esta disponible") ||
      normAll.contains("ya fue tomada") ||
      normAll.contains("no longer available")
  }

  private fun isRatingOrCompletionScreen(normAll: String): Boolean {
    val hasRatingPrompt = normAll.contains("califica") ||
      normAll.contains("como estuvo el viaje") ||
      normAll.contains("viaje finalizado") ||
      normAll.contains("rate your passenger")
    return hasRatingPrompt
  }

  private fun isOfferListOrFeed(normAll: String): Boolean {
    return normAll.contains("solicitudes") ||
      normAll.contains("aceptar") ||
      normAll.contains("ofrecer") ||
      normAll.contains("en linea")
  }

  private fun parseRideOffer(nodes: List<CapturedNode>, normAll: String): RideOffer? {
    val texts = nodes.map { it.text }.filter { it.isNotBlank() }
    if (texts.isEmpty()) return null

    // Must look like an offer card (at least a fare and some distance)
    val distances = texts.mapNotNull { RideEvaluator.parseDistanceToMeters(it) }
    val fares = texts.mapNotNull { text ->
      if (text.contains("$") || text.contains("cop", ignoreCase = true) ||
        Regex("""^\d{1,3}(?:[.,]\d{3})+$""").matches(text.trim())
      ) {
        RideEvaluator.parseCurrency(text)
      } else null
    }.filter { it >= 1000 }

    if (distances.isEmpty() || fares.isEmpty()) return null

    val pickupMeters = distances.first()
    val tripMeters = if (distances.size >= 2) distances[1] else 0
    val offeredFare = fares.first()

    val rating = texts.firstNotNullOfOrNull { text ->
      Regex("""\b([1-5][.,]\d{1,2})\b""").find(text)?.groupValues?.get(1)
        ?.replace(',', '.')
        ?.toDoubleOrNull()
        ?.takeIf { it in 1.0..5.0 }
    }

    val trips = texts.firstNotNullOfOrNull { text ->
      Regex("""(\d+)\s*(?:viajes?|rides?|trips?)\b""", RegexOption.IGNORE_CASE)
        .find(text)?.groupValues?.get(1)?.toIntOrNull()
    }

    val stopsCount = texts.firstNotNullOfOrNull { text ->
      Regex("""(\d+)\s*paradas?""", RegexOption.IGNORE_CASE)
        .find(text)?.groupValues?.get(1)?.toIntOrNull()
    } ?: if (RideEvaluator.containsStopKeyword(normAll)) 1 else 0

    val noteText = texts.firstOrNull { text ->
      val n = RideEvaluator.normalizeText(text)
      n.startsWith("nota:") || n.startsWith("comentario:") || n.contains("llevo ") || n.contains("mascota")
    }

    val addressCandidates = texts.filter { text ->
      text.length >= 6 &&
        !text.contains("$") &&
        RideEvaluator.parseDistanceToMeters(text) == null &&
        !text.contains("aceptar", ignoreCase = true) &&
        !text.contains("rechazar", ignoreCase = true)
    }

    val pickupText = addressCandidates.getOrElse(0) { "" }
    val destText = addressCandidates.getOrElse(1) { "" }
    val fingerprint = "${pickupMeters}_${tripMeters}_${offeredFare}_${pickupText.take(18)}_${destText.take(18)}"

    return RideOffer(
      idFingerprint = fingerprint,
      pickupMeters = pickupMeters,
      tripMeters = tripMeters,
      offeredFare = offeredFare,
      rating = rating,
      passengerTrips = trips,
      stopsCount = stopsCount,
      noteText = noteText,
      isDeliveryOrPackage = RideEvaluator.containsDeliveryKeyword(normAll),
      pickupText = pickupText,
      destinationText = destText,
      rawSummary = normAll
    )
  }

  private fun findNodeByKeywords(
    nodes: List<CapturedNode>,
    keywords: List<String>
  ): CapturedNode? {
    return nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm.isNotEmpty() && keywords.any { kw -> norm == kw || norm.contains(kw) }
    }
  }

  private fun performNodeClick(captured: CapturedNode): Boolean {
    var target: AccessibilityNodeInfo? = captured.node
    while (target != null) {
      if (target.isClickable && target.isEnabled) {
        if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
          return true
        }
      }
      target = target.parent
    }
    // Fallback to gesture tap at node center
    val bounds = captured.bounds
    if (bounds.width() > 0 && bounds.height() > 0) {
      val path = Path().apply {
        moveTo(bounds.exactCenterX(), bounds.exactCenterY())
      }
      val gesture = GestureDescription.Builder()
        .addStroke(GestureDescription.StrokeDescription(path, 0L, 40L))
        .build()
      return dispatchGesture(gesture, null, null)
    }
    return false
  }

  private fun collectNodes(root: AccessibilityNodeInfo): List<CapturedNode> {
    val result = ArrayList<CapturedNode>(48)
    fun dfs(node: AccessibilityNodeInfo?) {
      if (node == null) return
      val label = node.text?.toString()?.takeIf { it.isNotBlank() }
        ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        ?: ""
      val rect = Rect()
      node.getBoundsInScreen(rect)
      if (label.isNotBlank() || node.isEditable || node.isClickable) {
        result.add(
          CapturedNode(
            node = node,
            text = label,
            viewId = node.viewIdResourceName.orEmpty(),
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            bounds = rect
          )
        )
      }
      for (i in 0 until node.childCount) {
        dfs(node.getChild(i))
      }
    }
    dfs(root)
    return result
  }

  private data class CapturedNode(
    val node: AccessibilityNodeInfo,
    val text: String,
    val viewId: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val bounds: Rect
  )
}
