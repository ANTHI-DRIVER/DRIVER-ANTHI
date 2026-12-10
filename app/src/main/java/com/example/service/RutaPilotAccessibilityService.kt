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
    if (PilotRuntimeState.lockoutController.shouldDebounce(offer.idFingerprint)) {
      return
    }

    if (processingJob?.isActive == true) return
    processingJob = serviceScope.launch {
      processOffer(offer, nodes, config)
    }
  }

  private suspend fun processOffer(
    offer: RideOffer,
    initialNodes: List<CapturedNode>,
    config: PilotConfig
  ) {
    val decision = RideEvaluator.evaluate(offer, config)
    when (decision) {
      is EvaluationDecision.Reject -> {
        val rejectBtn = findNodeByKeywords(
          initialNodes,
          listOf("rechazar", "omitir", "saltar", "descartar", "ignorar", "cerrar", "decline", "skip")
        )
        val acted = if (rejectBtn != null) {
          performNodeClick(rejectBtn)
        } else {
          performSwipeDismiss(initialNodes)
        }
        if (acted) {
          PilotRuntimeState.lockoutController.markActionExecuted(offer.idFingerprint)
          delay(180L)
          if (confirmCardChangedOrDismissed(offer.idFingerprint)) {
            PilotRuntimeState.recordDecision(decision, decision.reason)
            voiceAnnouncer?.speakIfEnabled("Oferta descartada", config.vozTtsActiva)
          }
        }
      }

      is EvaluationDecision.CounterOffer -> {
        val executed = executeAndVerifyCounterOffer(
          initialNodes = initialNodes,
          targetFare = decision.targetFare,
          fingerprint = offer.idFingerprint
        )
        if (executed) {
          PilotRuntimeState.lockoutController.markActionExecuted(offer.idFingerprint)
          PilotRuntimeState.recordDecision(decision, decision.reason)
          voiceAnnouncer?.speakIfEnabled("Contraoferta enviada", config.vozTtsActiva)
        }
      }

      is EvaluationDecision.AcceptQuickClick -> {
        val acceptBtn = findNodeByKeywords(
          initialNodes,
          listOf("aceptar", "tomar viaje", "confirmar", "accept")
        )
        if (acceptBtn != null && performNodeClick(acceptBtn)) {
          PilotRuntimeState.lockoutController.markActionExecuted(offer.idFingerprint)
          delay(180L)
          if (confirmActionOnScreen(offer.idFingerprint, expectedKeywords = listOf("aceptado", "en camino", "llegando", "recoger", "cancelar viaje"))) {
            PilotRuntimeState.recordDecision(decision, decision.reason)
            voiceAnnouncer?.speakIfEnabled("Viaje aceptado", config.vozTtsActiva)
          } else {
            // Even if transition takes slightly longer, confirm click was accepted without "NO DISPONIBLE"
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
              voiceAnnouncer?.speakIfEnabled("Viaje aceptado", config.vozTtsActiva)
            }
          }
        }
      }
    }
  }

  private suspend fun executeAndVerifyCounterOffer(
    initialNodes: List<CapturedNode>,
    targetFare: Int,
    fingerprint: String
  ): Boolean {
    // Try opening counteroffer modal/input if not already visible
    val editable = initialNodes.firstOrNull { it.isEditable }
    if (editable == null) {
      val openCounterBtn = findNodeByKeywords(
        initialNodes,
        listOf("ofrecer", "contraoferta", "otro precio", "tarifa", "proponer")
      )
      if (openCounterBtn != null) {
        performNodeClick(openCounterBtn)
        delay(220L)
      }
    }

    val currentRoot = rootInActiveWindow ?: return false
    val currentNodes = collectNodes(currentRoot)
    val targetText = targetFare.toString()

    // Check if an editable field exists to enter exact counteroffer
    val inputNode = currentNodes.firstOrNull { it.isEditable }?.node
    if (inputNode != null) {
      val args = Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, targetText)
      }
      inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
      delay(180L)
    } else {
      // Otherwise check for quick fare chip >= targetFare
      val fareChip = currentNodes.firstOrNull { node ->
        val parsed = RideEvaluator.parseCurrency(node.text)
        node.isClickable && parsed != null && parsed >= targetFare
      }
      if (fareChip != null) {
        performNodeClick(fareChip)
        delay(180L)
      } else {
        return false
      }
    }

    // Verify updated counteroffer value appears on screen before submitting
    val verifiedRoot = rootInActiveWindow ?: return false
    val verifiedNodes = collectNodes(verifiedRoot)
    val screenVerified = verifiedNodes.any { node ->
      val numeric = node.text.replace(Regex("""[^\d]"""), "")
      numeric == targetText || numeric.contains(targetText)
    }
    if (!screenVerified) {
      PilotRuntimeState.appendLog(
        ScanActionType.INFO,
        "Verificación fallida",
        "No se confirmó $$targetFare en pantalla antes de enviar"
      )
      return false
    }

    val sendBtn = findNodeByKeywords(
      verifiedNodes,
      listOf("enviar", "ofrecer", "solicitar", "aceptar", "confirmar", "send", "offer")
    ) ?: return false

    if (!performNodeClick(sendBtn)) return false
    delay(200L)

    val postRoot = rootInActiveWindow
    val postNorm = postRoot?.let {
      RideEvaluator.normalizeText(collectNodes(it).joinToString(" ") { n -> n.text })
    }.orEmpty()
    if (isNoDisponibleScreen(postNorm)) {
      PilotRuntimeState.triggerNoDisponibleLockout()
      scheduleLockoutCountdown()
      return false
    }

    return confirmCardChangedOrDismissed(fingerprint) || postNorm.contains(targetText)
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

  private fun performSwipeDismiss(nodes: List<CapturedNode>): Boolean {
    val anchor = nodes.firstOrNull { it.bounds.width() > 300 && it.bounds.height() > 150 } ?: return false
    val rect = anchor.bounds
    val y = rect.exactCenterY()
    val startX = rect.exactCenterX()
    val endX = (rect.left - 120f).coerceAtLeast(20f)
    val path = Path().apply {
      moveTo(startX, y)
      lineTo(endX, y)
    }
    val gesture = GestureDescription.Builder()
      .addStroke(GestureDescription.StrokeDescription(path, 0L, 180L))
      .build()
    return dispatchGesture(gesture, null, null)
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
    val isClickable: Boolean,
    val isEditable: Boolean,
    val bounds: Rect
  )
}
