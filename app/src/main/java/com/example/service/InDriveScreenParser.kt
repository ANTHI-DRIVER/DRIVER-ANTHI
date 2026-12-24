package com.example.service

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.example.engine.RideEvaluator
import com.example.engine.RideOffer
import kotlin.math.abs

internal data class CapturedNode(
  val node: AccessibilityNodeInfo,
  val text: String,
  val viewId: String,
  val isClickable: Boolean,
  val isEditable: Boolean,
  val isEnabled: Boolean,
  val bounds: Rect,
  val errorText: String = ""
)

internal data class FeedCardCandidate(
  val offer: RideOffer,
  val nodes: List<CapturedNode>,
  val bounds: Rect
)

internal data class DistanceCandidate(
  val meters: Int,
  val topY: Int,
  val isPickupCue: Boolean,
  val isTripCue: Boolean
)

internal data class RouteStopInfo(
  val stopsCount: Int,
  val hasMultipleStops: Boolean
)

internal enum class DriverAvailabilityState {
  ONLINE,
  BUSY,
  UNKNOWN
}

internal object InDriveScreenParser {

  fun collectNodes(root: AccessibilityNodeInfo): List<CapturedNode> {
    val result = ArrayList<CapturedNode>(64)
    fun dfs(node: AccessibilityNodeInfo?) {
      if (node == null) return
      val label = node.text?.toString()?.takeIf { it.isNotBlank() }
        ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        ?: ""
      val err = node.error?.toString()?.trim().orEmpty()
      val viewId = node.viewIdResourceName.orEmpty()
      val rect = Rect()
      node.getBoundsInScreen(rect)
      if (label.isNotBlank() || err.isNotBlank() || node.isEditable || node.isClickable || isRouteStopViewId(viewId)) {
        result.add(
          CapturedNode(
            node = node,
            text = label,
            viewId = viewId,
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            isEnabled = node.isEnabled,
            bounds = rect,
            errorText = err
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

  fun isTargetDriverPackage(pkg: String, ownPackageName: String): Boolean {
    if (pkg.isBlank() || pkg == ownPackageName || pkg == "com.android.systemui") return false
    return pkg.contains("indrive", ignoreCase = true) ||
      pkg.equals("sinet.startup.inDriver", ignoreCase = true)
  }

  fun isNoDisponibleScreen(normAll: String): Boolean {
    return normAll.contains("no disponible") ||
      normAll.contains("no esta disponible") ||
      normAll.contains("ya fue tomada") ||
      normAll.contains("no longer available")
  }

  fun isRatingOrCompletionScreen(normAll: String): Boolean {
    return normAll.contains("califica") ||
      normAll.contains("como estuvo el viaje") ||
      normAll.contains("viaje finalizado") ||
      normAll.contains("rate your passenger")
  }

  fun isOfferListOrFeed(normAll: String): Boolean {
    return normAll.contains("solicitudes") ||
      normAll.contains("aceptar") ||
      normAll.contains("ofrecer") ||
      normAll.contains("en linea")
  }

  internal const val SAFE_SCROLL_TOP_RATIO = 0.32f
  internal const val SAFE_SCROLL_BOTTOM_RATIO = 0.75f
  private const val SAFE_SCROLL_MAX_BOTTOM_RATIO = 0.80f
  private const val SAFE_SCROLL_BANNER_MARGIN_PX = 48f
  private const val MAX_BANNER_HEIGHT_PX = 380

  private val LOW_BALANCE_KEYWORDS = listOf(
    "tu saldo es bajo",
    "aumentalo",
    "saldo bajo"
  )

  private val TOP_BANNER_PHRASES = LOW_BALANCE_KEYWORDS + listOf(
    "del logro",
    "meta diaria",
    "meta semanal"
  )

  private val TOP_BANNER_WORD_REGEX = Regex(
    """\b(?:logros?|bonos?|promocion(?:es)?|promos?|recompensas?|desafios?)\b"""
  )

  private val PROGRESS_RATIO_REGEX = Regex("""(?<![\d/])(\d{1,3})\s*/\s*(\d{1,3})(?![\d/])""")

  private val PROGRESS_CONTEXT_REGEX = Regex(
    """\b(?:viajes?|pedidos?|servicios?|completad[oa]s?|logros?|bonos?|metas?|puntos?|recompensas?|desafios?|nivel|progreso|faltan|hechos?|restantes?)\b"""
  )

  private val STRONG_ACHIEVEMENT_PROMO_MARKERS = listOf(
    "mis logros",
    "detalles del logro",
    "detalle del logro",
    "todos los logros",
    "ver todos los logros",
    "logros activos",
    "logros completados",
    "historial de logros",
    "reglas del logro",
    "como funciona el logro",
    "mis bonos",
    "bonos disponibles",
    "bonos activos",
    "reglas del bono",
    "reclamar bono",
    "mis promociones",
    "promociones disponibles",
    "promociones activas",
    "reglas de la promocion",
    "programa de recompensas",
    "reclamar recompensa",
    "desafios activos",
    "terminos y condiciones",
    "my achievements",
    "achievement details",
    "my bonuses",
    "active promotions"
  )

  private val ACHIEVEMENT_PROMO_HEADER_LABELS = setOf(
    "logro",
    "logros",
    "mis logros",
    "detalles del logro",
    "bono",
    "bonos",
    "mis bonos",
    "promocion",
    "promociones",
    "mis promociones",
    "recompensas",
    "desafios",
    "misiones",
    "achievements",
    "bonuses",
    "promotions",
    "rewards"
  )

  private val RIDE_DETAIL_MARKERS = listOf(
    "solicitud de viaje",
    "ofrece tu tarifa",
    "ofrece tu precio",
    "propon tu tarifa",
    "detalles del viaje",
    "ruta en el mapa",
    "hasta el destino"
  )

  private val STRONG_WALLET_RECHARGE_MARKERS = listOf(
    "recargar saldo",
    "recargar cuenta",
    "recarga tu saldo",
    "recarga de saldo",
    "recargar ahora",
    "aumentar saldo",
    "anadir fondos",
    "agregar fondos",
    "ingresar saldo",
    "monto a recargar",
    "valor a recargar",
    "elige el monto",
    "selecciona el monto",
    "saldo actual",
    "saldo disponible",
    "saldo de la cuenta",
    "mi saldo",
    "cuenta personal",
    "historial de pagos",
    "historial de transacciones",
    "pagar con pse",
    "continuar al pago",
    "ir a pagar",
    "top up",
    "add funds",
    "wallet balance",
    "my wallet",
    "billetera",
    "tu cartera",
    "mi cartera"
  )

  private val PSE_WORD_REGEX = Regex("""\bpse\b""")

  internal fun containsProgressBarRatio(norm: String): Boolean {
    if (norm.isBlank() || norm.length > 64) return false
    val matches = PROGRESS_RATIO_REGEX.findAll(norm).toList()
    if (matches.isEmpty()) return false
    val hasBannerWord = TOP_BANNER_WORD_REGEX.containsMatchIn(norm) ||
      TOP_BANNER_PHRASES.any { norm.contains(it) }
    if (STREET_ADDRESS_PREFIX_REGEX.containsMatchIn(norm) && !hasBannerWord) return false
    val hasContext = hasBannerWord || PROGRESS_CONTEXT_REGEX.containsMatchIn(norm) || norm.contains("%")
    val trimmed = norm.trim()
    return matches.any { match ->
      val current = match.groupValues[1].toIntOrNull() ?: return@any false
      val target = match.groupValues[2].toIntOrNull() ?: return@any false
      if (target !in 1..200 || current !in 0..target) return false
      trimmed == match.value.trim() || hasContext
    }
  }

  fun containsLowBalanceBannerText(rawText: String): Boolean {
    if (rawText.isBlank()) return false
    val norm = RideEvaluator.normalizeText(rawText)
    return TOP_BANNER_PHRASES.any { norm.contains(it) } ||
      TOP_BANNER_WORD_REGEX.containsMatchIn(norm) ||
      containsProgressBarRatio(norm)
  }

  private fun hasLowBalanceOwnText(node: AccessibilityNodeInfo?): Boolean {
    if (node == null) return false
    return containsLowBalanceBannerText(node.text?.toString().orEmpty()) ||
      containsLowBalanceBannerText(node.contentDescription?.toString().orEmpty())
  }

  private fun hasLowBalanceInDescendants(node: AccessibilityNodeInfo, remainingDepth: Int): Boolean {
    if (remainingDepth <= 0) return false
    val count = node.childCount.coerceAtMost(12)
    for (i in 0 until count) {
      val child = node.getChild(i) ?: continue
      if (hasLowBalanceOwnText(child)) return true
      if (remainingDepth > 1 && !child.isScrollable) {
        val rect = Rect()
        child.getBoundsInScreen(rect)
        if (rect.height() in 1..MAX_BANNER_HEIGHT_PX &&
          hasLowBalanceInDescendants(child, remainingDepth - 1)
        ) {
          return true
        }
      }
    }
    return false
  }

  fun isLowBalanceBannerNode(node: AccessibilityNodeInfo?): Boolean {
    if (node == null) return false
    if (hasLowBalanceOwnText(node)) return true
    if (!node.isScrollable) {
      val nodeRect = Rect()
      node.getBoundsInScreen(nodeRect)
      val descDepth = if (nodeRect.height() in 1..MAX_BANNER_HEIGHT_PX) 2 else 1
      if (hasLowBalanceInDescendants(node, descDepth)) return true
    }
    var ancestor = node.parent
    var depth = 0
    while (ancestor != null && depth < 3) {
      if (hasLowBalanceOwnText(ancestor)) return true
      if (!ancestor.isScrollable && ancestor.childCount in 1..8) {
        val aRect = Rect()
        ancestor.getBoundsInScreen(aRect)
        if (aRect.height() in 1..MAX_BANNER_HEIGHT_PX &&
          hasLowBalanceInDescendants(ancestor, 2)
        ) {
          return true
        }
      }
      ancestor = ancestor.parent
      depth += 1
    }
    return false
  }

  fun findLowBalanceBannerBottomY(nodes: List<CapturedNode>): Int {
    var maxBottom = 0
    for (captured in nodes) {
      if (captured.bounds.top !in 0..1000 ||
        captured.bounds.bottom <= 0 ||
        captured.bounds.height() !in 1..MAX_BANNER_HEIGHT_PX
      ) {
        continue
      }
      if (!containsLowBalanceBannerText(captured.text) && !isLowBalanceBannerNode(captured.node)) {
        continue
      }
      if (captured.bounds.bottom > maxBottom) maxBottom = captured.bounds.bottom
      var parent = captured.node.parent
      var depth = 0
      while (parent != null && depth < 2) {
        if (!parent.isScrollable && parent.childCount in 1..8) {
          val pRect = Rect()
          parent.getBoundsInScreen(pRect)
          if (pRect.top in 0..1000 && pRect.height() in 1..MAX_BANNER_HEIGHT_PX) {
            if (pRect.bottom > maxBottom) maxBottom = pRect.bottom
          } else {
            break
          }
        } else {
          break
        }
        parent = parent.parent
        depth += 1
      }
    }
    return maxBottom
  }

  fun isWalletOrRechargeScreen(
    normAll: String,
    hasWalletHeaderOrSelectedTab: Boolean = false
  ): Boolean {
    if (normAll.isBlank()) return false
    if (RIDE_DETAIL_MARKERS.any { normAll.contains(it) }) return false
    val stripped = LOW_BALANCE_KEYWORDS.fold(normAll) { acc, kw -> acc.replace(kw, " ") }
    if (STRONG_WALLET_RECHARGE_MARKERS.any { stripped.contains(it) }) return true
    val hasWalletContext = hasWalletHeaderOrSelectedTab ||
      stripped.contains("saldo") ||
      stripped.contains("wallet")
    val hasRechargeOrLedgerCue = stripped.contains("recargar") ||
      stripped.contains("recarga") ||
      stripped.contains("movimientos") ||
      stripped.contains("transacciones") ||
      stripped.contains("metodo de pago") ||
      stripped.contains("metodos de pago") ||
      stripped.contains("tarifa de servicio") ||
      stripped.contains("efecty") ||
      PSE_WORD_REGEX.containsMatchIn(stripped)
    if (hasWalletContext && hasRechargeOrLedgerCue) return true
    return hasWalletHeaderOrSelectedTab &&
      !stripped.contains("en linea") &&
      (stripped.contains("saldo") || stripped.contains("recarg") ||
        normAll.contains("aumentalo") || stripped.contains("pagar"))
  }

  fun hasWalletHeaderOrSelectedTab(nodes: List<CapturedNode>, screenHeight: Int): Boolean {
    val topCutoff = (screenHeight * 0.25f).toInt().coerceAtLeast(320)
    return nodes.any { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      val isWalletLabel = norm == "cartera" || norm == "recargar" || norm == "recarga" ||
        norm == "mi cuenta" || norm == "saldo" || norm == "billetera" || norm == "wallet"
      isWalletLabel && (
        (captured.bounds.top in 0..topCutoff && captured.bounds.bottom > 0) ||
          captured.node.isSelected ||
          captured.node.parent?.isSelected == true
        )
    }
  }

  fun isAchievementOrPromoScreen(
    normAll: String,
    hasPromoHeaderOrSelectedTab: Boolean = false,
    hasActiveFeedHeader: Boolean = false
  ): Boolean {
    if (normAll.isBlank()) return false
    if (RIDE_DETAIL_MARKERS.any { normAll.contains(it) }) return false
    if (isRatingOrCompletionScreen(normAll) || isAcceptedOrActiveTripScreen(normAll)) return false
    if (STRONG_ACHIEVEMENT_PROMO_MARKERS.any { normAll.contains(it) }) {
      val hasOnlyTerms = normAll.contains("terminos y condiciones") &&
        !TOP_BANNER_WORD_REGEX.containsMatchIn(normAll) &&
        !normAll.contains("del logro")
      if (!hasOnlyTerms) return true
    }
    if (hasActiveFeedHeader) return false
    if (normAll.contains("en linea") && normAll.contains("solicitudes")) return false
    return hasPromoHeaderOrSelectedTab &&
      (TOP_BANNER_WORD_REGEX.containsMatchIn(normAll) || normAll.contains("del logro"))
  }

  fun hasAchievementOrPromoHeaderOrTab(nodes: List<CapturedNode>, screenHeight: Int): Boolean {
    val topCutoff = (screenHeight * 0.25f).toInt().coerceAtLeast(320)
    return nodes.any { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm in ACHIEVEMENT_PROMO_HEADER_LABELS && (
        (captured.bounds.top in 0..topCutoff && captured.bounds.bottom > 0) ||
          captured.node.isSelected ||
          captured.node.parent?.isSelected == true
        )
    }
  }

  fun findRequestsTabNode(nodes: List<CapturedNode>, screenHeight: Int): CapturedNode? {
    val bottomCutoff = (screenHeight * 0.78f).toInt().coerceAtLeast(800)
    return nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      val isRequestsTab = norm == "solicitudes" || norm == "pedidos" ||
        norm == "requests" || norm == "orders"
      isRequestsTab &&
        captured.bounds.top >= bottomCutoff &&
        !captured.node.isSelected &&
        captured.node.parent?.isSelected != true
    }
  }

  internal fun computeSafeFeedScrollRange(
    screenHeight: Float,
    bannerBottomY: Float = 0f,
    containerTop: Float = 0f,
    containerBottom: Float = 0f
  ): Pair<Float, Float>? {
    if (screenHeight <= 0f) return null
    val validContainer = containerBottom - containerTop >= screenHeight * 0.25f
    val bannerFloor = if (bannerBottomY > 0f) bannerBottomY + SAFE_SCROLL_BANNER_MARGIN_PX else 0f
    val containerFloor = if (validContainer && containerTop > 0f) containerTop + SAFE_SCROLL_BANNER_MARGIN_PX else 0f
    val safeTop = maxOf(screenHeight * SAFE_SCROLL_TOP_RATIO, bannerFloor, containerFloor)
    val containerCeil = if (validContainer && containerBottom > 0f) containerBottom - SAFE_SCROLL_BANNER_MARGIN_PX else screenHeight
    var safeBottom = minOf(screenHeight * SAFE_SCROLL_BOTTOM_RATIO, containerCeil)
    val minSpan = maxOf(140f, screenHeight * 0.16f)
    if (safeBottom - safeTop < minSpan) {
      safeBottom = minOf(screenHeight * SAFE_SCROLL_MAX_BOTTOM_RATIO, containerCeil)
    }
    return if (safeBottom - safeTop >= minSpan) safeTop to safeBottom else null
  }

  fun isOfferDetailView(normAll: String, nodes: List<CapturedNode>): Boolean {
    if (isWalletOrRechargeScreen(normAll) || isAchievementOrPromoScreen(normAll)) return false
    val hasEditable = nodes.any { it.isEditable }
    return hasEditable ||
      RIDE_DETAIL_MARKERS.any { normAll.contains(it) } ||
      (normAll.contains("seleccionar en el mapa") &&
        (normAll.contains("distancia") || normAll.contains("aceptar")))
  }

  fun isCounterOfferEditorOpen(nodes: List<CapturedNode>): Boolean {
    return nodes.any { it.isEditable }
  }

  fun isImmediateAcceptance(normAll: String): Boolean {
    return normAll.contains("aceptado") ||
      normAll.contains("en camino") ||
      normAll.contains("llegando") ||
      normAll.contains("recoger") ||
      normAll.contains("cancelar viaje") ||
      normAll.contains("ir al punto")
  }

  private val PENDING_OFFER_MARKERS = listOf(
    "solicitud de viaje",
    "ofrece tu tarifa",
    "ofrece tu precio",
    "propon tu tarifa",
    "esperando respuesta",
    "enviando oferta"
  )

  private val EXPLICIT_ACCEPT_CONFIRM_MARKERS = listOf(
    "viaje aceptado",
    "solicitud aceptada",
    "oferta aceptada",
    "tu oferta fue aceptada",
    "aceptaste la solicitud",
    "pasajero acepto",
    "el pasajero acepto",
    "ride accepted",
    "offer accepted"
  )

  private val STRONG_ACTIVE_TRIP_MARKERS = listOf(
    "he llegado",
    "ya llegue",
    "has llegado",
    "llegue al punto",
    "estoy aqui",
    "voy en camino",
    "en camino al pasajero",
    "ir al punto",
    "iniciar viaje",
    "comenzar viaje",
    "terminar viaje",
    "cancelar viaje",
    "cancelar el viaje",
    "llamar al pasajero",
    "chat con el pasajero",
    "cancel ride",
    "start ride",
    "i've arrived"
  )

  private val BUSY_TOGGLE_LABELS = setOf("ocupado", "desconectado", "offline", "busy")
  private val ONLINE_TOGGLE_LABELS = setOf("en linea", "conectado", "online")

  fun isAcceptedOrActiveTripScreen(normAll: String): Boolean {
    if (normAll.isBlank()) return false
    if (isRatingOrCompletionScreen(normAll) ||
      isNoDisponibleScreen(normAll) ||
      isWalletOrRechargeScreen(normAll)
    ) {
      return false
    }
    if (normAll.contains("oferta rechazada") ||
      normAll.contains("rechazo tu oferta") ||
      normAll.contains("no aceptado") ||
      normAll.contains("no aceptada")
    ) {
      return false
    }
    if (EXPLICIT_ACCEPT_CONFIRM_MARKERS.any { normAll.contains(it) }) return true
    if (PENDING_OFFER_MARKERS.any { normAll.contains(it) }) return false
    if (STRONG_ACTIVE_TRIP_MARKERS.any { normAll.contains(it) }) return true
    val isFeedContext = normAll.contains("solicitudes") ||
      normAll.contains("aceptar ") ||
      normAll == "aceptar"
    if (isFeedContext) return false
    return normAll.contains("aceptado") ||
      normAll.contains("en camino") ||
      normAll.contains("llegando")
  }

  private fun matchesToggleLabel(norm: String, labels: Set<String>): Boolean {
    if (norm.isBlank() || norm.length > 36) return false
    return labels.any { norm == it || norm.startsWith("$it ") || norm.startsWith("$it,") }
  }

  private fun readNodeSelectionState(captured: CapturedNode): Boolean? {
    val node = captured.node
    val parent = node.parent
    if (node.isSelected || parent?.isSelected == true) return true
    if (node.isCheckable && node.isChecked) return true
    if (parent?.isCheckable == true && parent.isChecked) return true
    val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      node.stateDescription?.toString().orEmpty()
    } else {
      ""
    }
    val meta = RideEvaluator.normalizeText("$stateDesc ${node.contentDescription?.toString().orEmpty()}")
    if (meta.isNotBlank()) {
      if (meta.contains("no seleccionad") ||
        meta.contains("desactivad") ||
        meta.contains("not selected") ||
        meta.contains("unchecked")
      ) {
        return false
      }
      if (meta.contains("seleccionad") ||
        meta.contains("activad") ||
        meta.contains("selected") ||
        meta.contains("checked")
      ) {
        return true
      }
    }
    if (node.isCheckable && !node.isChecked) return false
    if (parent?.isCheckable == true && !parent.isChecked) return false
    return null
  }

  internal fun resolveAvailabilityFromTexts(
    topLabels: List<Pair<String, Boolean?>>
  ): DriverAvailabilityState {
    val busyEntries = topLabels.filter { matchesToggleLabel(it.first, BUSY_TOGGLE_LABELS) }
    val onlineEntries = topLabels.filter { matchesToggleLabel(it.first, ONLINE_TOGGLE_LABELS) }
    if (busyEntries.isEmpty() && onlineEntries.isEmpty()) return DriverAvailabilityState.UNKNOWN

    val busySelected = busyEntries.any { it.second == true }
    val onlineSelected = onlineEntries.any { it.second == true }
    if (busySelected && !onlineSelected) return DriverAvailabilityState.BUSY
    if (onlineSelected && !busySelected) return DriverAvailabilityState.ONLINE

    if (busyEntries.isNotEmpty() && onlineEntries.isEmpty()) {
      return if (busyEntries.any { it.second == false }) {
        DriverAvailabilityState.ONLINE
      } else {
        DriverAvailabilityState.BUSY
      }
    }
    if (onlineEntries.isNotEmpty() && busyEntries.isEmpty()) {
      return if (onlineEntries.any { it.second == false }) {
        DriverAvailabilityState.BUSY
      } else {
        DriverAvailabilityState.ONLINE
      }
    }

    val busyUnselected = busyEntries.any { it.second == false }
    val onlineUnselected = onlineEntries.any { it.second == false }
    if (onlineUnselected && !busyUnselected) return DriverAvailabilityState.BUSY
    if (busyUnselected && !onlineUnselected) return DriverAvailabilityState.ONLINE
    return DriverAvailabilityState.UNKNOWN
  }

  internal fun shouldClickBusyControl(
    state: DriverAvailabilityState,
    hasDistinctBusySegment: Boolean
  ): Boolean {
    return when (state) {
      DriverAvailabilityState.BUSY -> false
      DriverAvailabilityState.ONLINE -> true
      DriverAvailabilityState.UNKNOWN -> hasDistinctBusySegment
    }
  }

  private fun topBarAvailabilityNodes(
    nodes: List<CapturedNode>,
    screenHeight: Int
  ): List<Pair<CapturedNode, String>> {
    val topCutoff = (screenHeight * 0.25f).toInt().coerceAtLeast(360)
    return nodes.mapNotNull { captured ->
      if (captured.bounds.top !in 0..topCutoff ||
        captured.bounds.bottom <= 0 ||
        captured.bounds.height() !in 1..260 ||
        containsLowBalanceBannerText(captured.text)
      ) {
        return@mapNotNull null
      }
      val norm = RideEvaluator.normalizeText(captured.text)
      if (matchesToggleLabel(norm, BUSY_TOGGLE_LABELS) || matchesToggleLabel(norm, ONLINE_TOGGLE_LABELS)) {
        captured to norm
      } else {
        null
      }
    }
  }

  fun detectDriverAvailability(nodes: List<CapturedNode>, screenHeight: Int): DriverAvailabilityState {
    val topEntries = topBarAvailabilityNodes(nodes, screenHeight).map { (captured, norm) ->
      norm to readNodeSelectionState(captured)
    }
    return resolveAvailabilityFromTexts(topEntries)
  }

  fun findBusyToggleNode(
    nodes: List<CapturedNode>,
    screenHeight: Int,
    state: DriverAvailabilityState
  ): CapturedNode? {
    val topEntries = topBarAvailabilityNodes(nodes, screenHeight)
    val busyNode = topEntries.firstOrNull { matchesToggleLabel(it.second, BUSY_TOGGLE_LABELS) }?.first
    val onlineNode = topEntries.firstOrNull { matchesToggleLabel(it.second, ONLINE_TOGGLE_LABELS) }?.first
    val hasDistinctBusySegment = busyNode != null &&
      onlineNode != null &&
      busyNode.node != onlineNode.node &&
      busyNode.bounds != onlineNode.bounds
    if (!shouldClickBusyControl(state, hasDistinctBusySegment)) return null
    return busyNode ?: onlineNode
  }

  /**
   * Segments the visible feed into distinct service cards from top to bottom so handled
   * top cards never block scanning cards further down the screen.
   */
  fun extractFeedCards(nodes: List<CapturedNode>): List<FeedCardCandidate> {
    val bannerBottomY = findLowBalanceBannerBottomY(nodes)
    val safeTopY = maxOf(120, bannerBottomY + 8)
    val feedNodes = nodes.filter { captured ->
      captured.bounds.top >= safeTopY &&
        !containsLowBalanceBannerText(captured.text) &&
        !isLowBalanceBannerNode(captured.node)
    }

    val fareNodes = feedNodes.filter { captured ->
      val t = captured.text.trim()
      isFareText(t) &&
        (RideEvaluator.parseCurrency(t) ?: 0) >= 1000
    }.sortedBy { it.bounds.top }

    if (fareNodes.isEmpty()) return emptyList()

    // Collapse multiple price labels belonging to the same card (< 220px vertical spacing)
    val cardAnchors = mutableListOf<CapturedNode>()
    for (anchor in fareNodes) {
      val prev = cardAnchors.lastOrNull()
      if (prev == null || anchor.bounds.top - prev.bounds.bottom >= 220) {
        cardAnchors.add(anchor)
      }
    }

    val candidates = mutableListOf<FeedCardCandidate>()
    var minStartY = safeTopY

    cardAnchors.forEachIndexed { index, anchor ->
      val nextAnchor = cardAnchors.getOrNull(index + 1)
      val nextLimitY = nextAnchor?.bounds?.top?.minus(110) ?: Int.MAX_VALUE

      val bottomAction = feedNodes.firstOrNull { captured ->
        val norm = RideEvaluator.normalizeText(captured.text)
        captured.bounds.top >= anchor.bounds.top &&
          captured.bounds.top < nextLimitY &&
          (norm == "aceptar" || norm.startsWith("aceptar ") ||
            norm.contains("ofrecer") || norm == "rechazar" || norm == "ocultar")
      }

      val cardStartY = maxOf(minStartY, anchor.bounds.top - 180)
      val cardEndY = minOf(
        nextLimitY,
        bottomAction?.bounds?.bottom?.plus(36) ?: (anchor.bounds.bottom + 420)
      )

      val cardNodes = feedNodes.filter { it.bounds.top >= cardStartY && it.bounds.bottom <= cardEndY }
      val offer = parseRideOffer(cardNodes, isDetail = false)
      if (offer != null) {
        candidates.add(
          FeedCardCandidate(
            offer = offer,
            nodes = cardNodes,
            bounds = Rect(0, cardStartY, 1080, cardEndY)
          )
        )
        minStartY = cardEndY + 1
      }
    }

    if (candidates.isEmpty()) {
      parseRideOffer(feedNodes, isDetail = false)?.let { offer ->
        candidates.add(FeedCardCandidate(offer, feedNodes, Rect(0, safeTopY, 1080, 2400)))
      }
    }
    return candidates
  }

  fun parseRideOffer(
    nodes: List<CapturedNode>,
    isDetail: Boolean,
    knownPickupMeters: Int? = null
  ): RideOffer? {
    val texts = nodes.map { it.text }.filter { it.isNotBlank() }
    if (texts.isEmpty()) return null
    val scopedNorm = RideEvaluator.normalizeText(texts.joinToString(" | "))

    val distanceCandidates = extractDistanceCandidates(nodes)
    val fares = texts.mapNotNull { text ->
      if (isFareText(text.trim())) RideEvaluator.parseCurrency(text) else null
    }.filter { it >= 1000 }

    if (fares.isEmpty()) return null
    if (distanceCandidates.isEmpty() && (!isDetail || knownPickupMeters == null || knownPickupMeters <= 0)) {
      return null
    }

    val (pickupMeters, tripMeters) = resolvePickupAndTripMeters(
      candidates = distanceCandidates,
      isDetail = isDetail,
      knownPickupMeters = knownPickupMeters
    )
    if (pickupMeters <= 0 && tripMeters <= 0) return null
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

    val routeStops = detectRouteStops(nodes.map { it.text to it.viewId })
    val stopsCount = routeStops.stopsCount
    val hasMultipleStops = routeStops.hasMultipleStops

    val noteText = texts.firstOrNull { text ->
      val n = RideEvaluator.normalizeText(text)
      n.startsWith("nota:") || n.startsWith("comentario:") ||
        n.contains("llevo ") || n.contains("mascota")
    }

    val addressCandidates = texts.filter { text ->
      val norm = RideEvaluator.normalizeText(text)
      text.length >= 6 &&
        !text.contains("$") &&
        RideEvaluator.parseDistanceToMeters(text) == null &&
        !Regex("""^~?\d+\s*min\b""").containsMatchIn(norm) &&
        !Regex("""^[1-5][.,]\d{1,2}\s*(?:\(|$)""").containsMatchIn(norm) &&
        !norm.contains("viajes") &&
        !norm.contains("rides") &&
        !norm.contains("efectivo") &&
        !norm.contains("nequi") &&
        !norm.contains("daviplata") &&
        !norm.contains("ofrece tu tarifa") &&
        !norm.contains("seleccionar en el mapa") &&
        !norm.contains("distancia total") &&
        !norm.contains("aceptar") &&
        !norm.contains("rechazar") &&
        !norm.contains("ocultar") &&
        !norm.contains("ofrecer") &&
        !norm.contains("solicitud")
    }

    val pickupText = addressCandidates.getOrElse(0) { "" }
    val destText = addressCandidates.drop(1).take(2).joinToString(" · ")
    val prefix = if (isDetail) "D" else "F"
    val fingerprint = "${pickupMeters}_${offeredFare}_${pickupText.take(18)}_${destText.take(18)}"
      .ifBlank { "${prefix}_${pickupMeters}_${tripMeters}_$offeredFare" }

    return RideOffer(
      idFingerprint = fingerprint,
      pickupMeters = pickupMeters,
      tripMeters = tripMeters,
      offeredFare = offeredFare,
      rating = rating,
      passengerTrips = trips,
      stopsCount = stopsCount,
      noteText = noteText,
      isDeliveryOrPackage = RideEvaluator.containsDeliveryKeyword(scopedNorm),
      pickupText = pickupText,
      destinationText = destText,
      rawSummary = scopedNorm,
      hasMultipleStops = hasMultipleStops
    )
  }

  private val STREET_ADDRESS_PREFIX_REGEX = Regex(
    """\b(?:calle|cll|cl|carrera|cra|kr|avenida|av|diagonal|diag|transversal|tv|manzana|mz|torre|bloque|apto|apartamento|casa|lote|local|edif|edificio|vereda|barrio)\b"""
  )

  private val NO_STOPS_REGEX = Regex(
    """\b(?:sin\s+paradas?|sin\s+escalas?|0\s*(?:paradas?|stops?|escalas?)|no\s+stops?|no\s+(?:hace|tiene|incluye)\s+paradas?)\b"""
  )

  private val TRANSIT_STOP_LANDMARK_REGEX = Regex(
    """\bparadas?\s+(?:de\s+)?(?:bus(?:es|eta)?|autobus|taxi|taxis|metrolinea|mio|sitp|transmilenio|transporte|colectivo)\b"""
  )

  private val EXPLICIT_STOPS_COUNT_REGEX = Regex(
    """(?<![\d.])\+?\s*(\d+)\s*(?:paradas?(?:\s+(?:adicional(?:es)?|intermedias?|extras?))?|stops?|escalas?|puntos?\s+intermedios?|destinos?\s+intermedios?)\b"""
  )

  private val EXPLICIT_DROPOFFS_COUNT_REGEX = Regex(
    """(?<![\d.])([2-9])\s*(?:destinos?|puntos?\s+de\s+(?:bajada|llegada|entrega)|bajadas?|drop[\s-]?offs?)\b"""
  )

  private val NUMBERED_STOP_LABEL_REGEX = Regex(
    """\b(?:parada|stop|escala)\s*(?:#|n[°ºo.]?\s*)?(\d+)\b"""
  )

  private val EXTRA_DEST_LABEL_REGEX = Regex(
    """\b(?:destino|bajada|drop[\s-]?off|punto)\s*(?:#|n[°ºo.]?\s*)?([2-9])\b|\b(?:segundo|tercer|segunda|tercera)\s+(?:destino|parada|bajada|punto)\b"""
  )

  private val MULTI_STOP_PHRASE_REGEX = Regex(
    """\b(?:varias?\s+paradas|multiples?\s+paradas|con\s+paradas?|paradas?\s+(?:adicional(?:es)?|intermedias?|extras?)|destinos?\s+intermedios?|puntos?\s+intermedios?|escalas?|multiple\s+stops?|(?:extra|additional|intermediate)\s+stops?|with\s+stops?|way\s*points?)\b|^paradas?$|^stops?$"""
  )

  private val INLINE_ROUTE_ARROW_REGEX = Regex("""\s*(?:→|➔|➜|->)\s*""")

  private val PRIMARY_STREET_ADDRESS_REGEX = Regex(
    """\b(?:calle|cll|cl|carrera|cra|kr|krr|avenida|av|autopista|diagonal|diag|transversal|tv|circular|circunvalar)\s+\d+[a-z]?(?:\s*(?:#|no\.?|n[°º]?|-)\s*\d|\s+(?:norte|sur|este|oeste|bis)\b)"""
  )

  private val ROUTE_STOP_MARKER_VIEW_ID_REGEX = Regex(
    """(?:waypoint|via_?point|intermediate_?stop|extra_?stop|additional_?stop|multi_?stop|second_?(?:stop|destination|dropoff)|(?:destination|dropoff|drop_off)_[2-9]|point_[cde]\b|stop_(?:marker|icon|pin|indicator|point|address))"""
  )

  private val ROUTE_POINT_ADDRESS_VIEW_ID_REGEX = Regex(
    """(?:pickup|origin|from|start|destination|dropoff|drop_off|finish|end|point_[a-e]|route_?point|stop|waypoint|via_?point)_?(?:address|title|street|location)(?:_\d+)?\b|^(?:address|point)_[a-e0-9]$"""
  )

  private val ROUTE_POINT_VIEW_ID_EXCLUDE_REGEX = Regex(
    """(?:subtitle|sub_?title|city|district|neighborhood|distance|time|duration|hint|label|header|button|btn|empty|placeholder)"""
  )

  private fun isRouteStopViewId(viewId: String): Boolean {
    val idName = viewId.substringAfterLast('/').lowercase()
    if (idName.isEmpty() || idName.contains("add_stop") || idName.contains("btn") || idName.contains("button")) {
      return false
    }
    return ROUTE_STOP_MARKER_VIEW_ID_REGEX.containsMatchIn(idName)
  }

  private fun canonicalizeAddressKey(norm: String): String {
    return norm
      .replace(Regex("""\b(?:cll|cl)\b"""), "calle")
      .replace(Regex("""\b(?:cra|krr|kr)\b"""), "carrera")
      .replace(Regex("""\bav\b"""), "avenida")
      .replace(Regex("""\bdiag\b"""), "diagonal")
      .replace(Regex("""\btv\b"""), "transversal")
      .replace(Regex("""\s+"""), " ")
      .trim()
  }

  private fun addDistinctAddress(target: MutableList<String>, norm: String) {
    val key = canonicalizeAddressKey(norm)
    if (key.length < 4) return
    val isDuplicate = target.any { existing ->
      existing == key ||
        (existing.length >= 10 && key.contains(existing)) ||
        (key.length >= 10 && existing.contains(key))
    }
    if (!isDuplicate) target.add(key)
  }

  internal fun detectRouteStops(entries: List<Pair<String, String>>): RouteStopInfo {
    var maxStopsCount = 0
    var hasMultiple = false
    var hasStructuralStopMarker = false
    val pinLetters = mutableSetOf<Char>()
    val routePointAddresses = mutableListOf<String>()
    val streetAddresses = mutableListOf<String>()

    for ((rawText, rawViewId) in entries) {
      val idName = rawViewId.substringAfterLast('/').lowercase()
      if (isRouteStopViewId(rawViewId)) {
        hasStructuralStopMarker = true
      }

      val trimmed = rawText.trim()
      if (trimmed.isEmpty()) continue
      if (trimmed.length == 1 && trimmed[0] in 'A'..'E') {
        pinLetters.add(trimmed[0])
        continue
      }
      if (containsLowBalanceBannerText(trimmed)) continue

      val norm = RideEvaluator.normalizeText(trimmed)
      if (norm.isBlank()) continue
      if (!norm.contains("agregar parada") && !norm.contains("anadir parada") && !norm.contains("add stop")) {
        val cleaned = TRANSIT_STOP_LANDMARK_REGEX.replace(norm, " ")
        if (!NO_STOPS_REGEX.containsMatchIn(cleaned)) {
          EXPLICIT_STOPS_COUNT_REGEX.findAll(cleaned).forEach { match ->
            val count = match.groupValues[1].toIntOrNull() ?: 0
            if (count >= 1) {
              maxStopsCount = maxOf(maxStopsCount, count)
              hasMultiple = true
            }
          }
          EXPLICIT_DROPOFFS_COUNT_REGEX.findAll(cleaned).forEach { match ->
            val dropoffs = match.groupValues[1].toIntOrNull() ?: 0
            if (dropoffs >= 2) {
              maxStopsCount = maxOf(maxStopsCount, dropoffs - 1)
              hasMultiple = true
            }
          }
          NUMBERED_STOP_LABEL_REGEX.findAll(cleaned).forEach { match ->
            val num = match.groupValues[1].toIntOrNull() ?: 0
            if (num >= 1) {
              maxStopsCount = maxOf(maxStopsCount, num)
              hasMultiple = true
            }
          }
          if (EXTRA_DEST_LABEL_REGEX.containsMatchIn(cleaned) || MULTI_STOP_PHRASE_REGEX.containsMatchIn(cleaned)) {
            maxStopsCount = maxOf(maxStopsCount, 1)
            hasMultiple = true
          }
        }
      }

      if (!trimmed.contains("$")) {
        val arrowParts = trimmed.split(INLINE_ROUTE_ARROW_REGEX).map { it.trim() }.filter { it.length >= 4 }
        if (arrowParts.size >= 3) {
          maxStopsCount = maxOf(maxStopsCount, arrowParts.size - 2)
          hasMultiple = true
        }
      }

      if (idName.isNotEmpty() &&
        ROUTE_POINT_ADDRESS_VIEW_ID_REGEX.containsMatchIn(idName) &&
        !ROUTE_POINT_VIEW_ID_EXCLUDE_REGEX.containsMatchIn(idName) &&
        trimmed.length >= 4 &&
        !trimmed.contains("$")
      ) {
        addDistinctAddress(routePointAddresses, norm)
      }

      if (trimmed.length <= 90 &&
        !norm.startsWith("nota:") &&
        !norm.startsWith("comentario:") &&
        !trimmed.contains("$") &&
        !norm.contains("col ") &&
        !norm.contains("cop ") &&
        PRIMARY_STREET_ADDRESS_REGEX.containsMatchIn(norm)
      ) {
        addDistinctAddress(streetAddresses, norm)
      }
    }

    if (hasStructuralStopMarker) {
      maxStopsCount = maxOf(maxStopsCount, 1)
      hasMultiple = true
    }
    if ('A' in pinLetters && 'B' in pinLetters && pinLetters.any { it in 'C'..'E' }) {
      maxStopsCount = maxOf(maxStopsCount, pinLetters.count { it in 'C'..'E' })
      hasMultiple = true
    }
    if (routePointAddresses.size >= 3) {
      maxStopsCount = maxOf(maxStopsCount, routePointAddresses.size - 2)
      hasMultiple = true
    }
    if (streetAddresses.size >= 3) {
      maxStopsCount = maxOf(maxStopsCount, streetAddresses.size - 2)
      hasMultiple = true
    }

    return RouteStopInfo(stopsCount = maxStopsCount, hasMultipleStops = hasMultiple)
  }

  private val EXPLICIT_DISTANCE_CUE_REGEX = Regex(
    """\b(?:recogida|recoger|dejar|pasajero|de ti|a ti|pickup|destino|recorrido|trayecto|distancia|ruta|viaje|aprox|min)\b|~"""
  )

  internal fun extractDistanceCandidates(nodes: List<CapturedNode>): List<DistanceCandidate> {
    val out = mutableListOf<DistanceCandidate>()
    for (captured in nodes.sortedBy { it.bounds.top }) {
      val raw = captured.text.trim()
      if (raw.isEmpty()) continue
      val norm = RideEvaluator.normalizeText(raw)
      if (norm.contains("$") || norm.contains("col ") || norm.contains("cop ")) {
        val hasDistCue = EXPLICIT_DISTANCE_CUE_REGEX.containsMatchIn(norm)
        if (!hasDistCue) continue
      }
      if (STREET_ADDRESS_PREFIX_REGEX.containsMatchIn(norm) &&
        !EXPLICIT_DISTANCE_CUE_REGEX.containsMatchIn(norm)
      ) {
        continue
      }

      val distances = RideEvaluator.extractAllDistancesToMeters(raw)
      if (distances.isEmpty()) continue

      val isTripCue = norm.contains("destino") || norm.contains("recorrido") ||
        norm.contains("trayecto") || norm.contains("distancia") ||
        norm.contains("ruta") || norm.contains("hasta el") ||
        norm.contains("dejar") || norm.contains("trip") || norm.contains("viaje")
      val isPickupCue = norm.contains("recogida") || norm.contains("recoger") ||
        norm.contains("de ti") || norm.contains("a ti") || norm.contains("pickup") ||
        (norm.contains("pasajero") && !isTripCue)

      distances.forEachIndexed { idx, meters ->
        // Si un mismo bloque trae recogida y luego destino sin etiquetas diferenciadas,
        // el primer token suele ser recogida y el segundo destino.
        val tokenPickupCue = isPickupCue && (!isTripCue || idx == 0)
        val tokenTripCue = isTripCue && (!isPickupCue || idx > 0)
        out.add(
          DistanceCandidate(
            meters = meters,
            topY = captured.bounds.top,
            isPickupCue = tokenPickupCue,
            isTripCue = tokenTripCue
          )
        )
      }
    }
    return out
  }

  internal fun resolvePickupAndTripMeters(
    candidates: List<DistanceCandidate>,
    isDetail: Boolean,
    knownPickupMeters: Int? = null
  ): Pair<Int, Int> {
    if (candidates.isEmpty()) {
      return if (isDetail && knownPickupMeters != null && knownPickupMeters > 0) {
        knownPickupMeters to 0
      } else {
        0 to 0
      }
    }

    val explicitPickupIdx = candidates.indexOfFirst { it.isPickupCue && !it.isTripCue }
    val explicitTripIdx = candidates.indexOfFirst { it.isTripCue && !it.isPickupCue }

    if (!isDetail) {
      val pickupIdx = if (explicitPickupIdx >= 0) explicitPickupIdx else 0
      val pickup = candidates[pickupIdx].meters
      val trip = if (explicitTripIdx >= 0 && explicitTripIdx != pickupIdx) {
        candidates[explicitTripIdx].meters
      } else {
        candidates.withIndex().firstOrNull { it.index != pickupIdx }?.value?.meters ?: 0
      }
      return pickup to trip
    }

    // Vista detalle (tarjeta abierta con mapa/ruta): distinguir recogida vs distancia al destino
    if (knownPickupMeters != null && knownPickupMeters > 0) {
      val tolerance = maxOf(200, (knownPickupMeters * 0.25).toInt())
      val matchedPickupIdx = when {
        explicitPickupIdx >= 0 -> explicitPickupIdx
        else -> candidates.withIndex()
          .filter { (_, c) -> !c.isTripCue && abs(c.meters - knownPickupMeters) <= tolerance }
          .minByOrNull { (_, c) -> abs(c.meters - knownPickupMeters) }
          ?.index ?: -1
      }

      val pickup = if (matchedPickupIdx >= 0) candidates[matchedPickupIdx].meters else knownPickupMeters
      val remaining = candidates.withIndex().filter { it.index != matchedPickupIdx }.map { it.value }
      val trip = remaining.firstOrNull { it.isTripCue && !it.isPickupCue }?.meters
        ?: remaining.firstOrNull()?.meters
        ?: 0
      return pickup to trip
    }

    if (explicitPickupIdx >= 0 && explicitTripIdx >= 0 && explicitPickupIdx != explicitTripIdx) {
      return candidates[explicitPickupIdx].meters to candidates[explicitTripIdx].meters
    }
    if (explicitPickupIdx >= 0) {
      val trip = candidates.withIndex().firstOrNull { it.index != explicitPickupIdx }?.value?.meters ?: 0
      return candidates[explicitPickupIdx].meters to trip
    }
    if (explicitTripIdx >= 0) {
      val pickup = candidates.withIndex().firstOrNull { it.index != explicitTripIdx }?.value?.meters ?: 0
      return pickup to candidates[explicitTripIdx].meters
    }

    if (candidates.size >= 2) {
      // Si el mapa arriba muestra primero la distancia larga del destino (> 2.5 km)
      // y abajo aparece la distancia corta de recogida (<= 2.5 km), no invertirlas.
      val first = candidates[0]
      val nearbyPickupIdx = candidates.drop(1).indexOfFirst { it.meters <= RideEvaluator.HARD_MAX_PICKUP_M }
      if (first.meters > RideEvaluator.HARD_MAX_PICKUP_M && nearbyPickupIdx >= 0) {
        val pickup = candidates[nearbyPickupIdx + 1].meters
        return pickup to first.meters
      }
      return candidates[0].meters to candidates[1].meters
    }

    // Solo una distancia visible en detalle sin knownPickupMeters
    val single = candidates[0].meters
    return if (single > RideEvaluator.HARD_MAX_PICKUP_M) 0 to single else single to 0
  }

  fun findHideMenuItem(nodes: List<CapturedNode>): CapturedNode? {
    return nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm == "ocultar" || norm.startsWith("ocultar ") || norm == "hide"
    }
  }

  fun findDirectRejectOrHideButton(nodes: List<CapturedNode>): CapturedNode? {
    return nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm == "ocultar" || norm.startsWith("ocultar ") ||
        norm == "rechazar" || norm.startsWith("rechazar ") ||
        norm == "descartar" || norm == "no me interesa" ||
        norm == "omitir" || norm == "hide"
    }
  }

  fun findOverflowMenuButton(nodes: List<CapturedNode>): CapturedNode? {
    val byLabelOrId = nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      val viewId = captured.viewId.lowercase()
      norm == "⋮" || norm == "..." ||
        norm.contains("mas opciones") || norm.contains("more options") ||
        norm.contains("menu") || norm.contains("opciones") ||
        viewId.contains("more") || viewId.contains("overflow") || viewId.contains("menu")
    }
    if (byLabelOrId != null) return byLabelOrId

    return nodes.firstOrNull { captured ->
      captured.isClickable &&
        captured.text.isBlank() &&
        captured.bounds.width() in 24..180 &&
        captured.bounds.height() in 24..180
    }
  }

  fun findDetailTriggerNode(cardNodes: List<CapturedNode>): CapturedNode? {
    val overflowBtn = findOverflowMenuButton(cardNodes)
    return cardNodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      val isHeaderOrUi = norm == "solicitudes" || norm == "en linea" ||
        norm.contains("en linea") || norm.contains("rutapilot") ||
        norm.contains("anti driver") || norm.contains("anthi driver") || norm.contains("filtros") || norm.contains("conectado")
      val isActionBtn = norm.contains("aceptar") || norm.contains("ofrecer") ||
        norm.contains("rechazar") || norm.contains("ocultar") ||
        norm.contains("quejarse") || captured == overflowBtn
      !isHeaderOrUi &&
        !isActionBtn &&
        !containsLowBalanceBannerText(captured.text) &&
        !isLowBalanceBannerNode(captured.node) &&
        captured.bounds.top >= 140 &&
        captured.bounds.width() > 220 &&
        captured.bounds.height() in 50..720 &&
        (captured.isClickable || captured.text.length >= 6)
    }
  }

  fun findFareSectionHeader(nodes: List<CapturedNode>): CapturedNode? {
    return nodes.firstOrNull {
      val norm = RideEvaluator.normalizeText(it.text)
      norm.contains("ofrece tu tarifa") ||
        norm.contains("ofrece tu precio") ||
        norm.contains("propon tu tarifa") ||
        norm.contains("ofrecer tarifa") ||
        norm == "tu oferta"
    }
  }

  fun findDefaultFareChips(nodes: List<CapturedNode>): List<CapturedNode> {
    val headerNode = findFareSectionHeader(nodes)
    val headerY = headerNode?.bounds?.bottom

    return nodes.filter { captured ->
      val text = captured.text.trim()
      val parsed = RideEvaluator.parseCurrency(text) ?: 0
      val norm = RideEvaluator.normalizeText(text)
      val inFareBand = if (headerY != null) {
        captured.bounds.top >= headerY - 40 && captured.bounds.top <= headerY + 340
      } else {
        captured.isClickable && captured.bounds.top >= 400
      }
      isFareText(text) &&
        parsed >= 1000 &&
        !norm.contains("aceptar") &&
        !norm.contains("oferta") &&
        captured.bounds.height() in 28..240 &&
        captured.bounds.width() in 60..600 &&
        inFareBand
    }.sortedBy { it.bounds.left }
  }

  fun findHighestPresetBelow(
    nodes: List<CapturedNode>,
    targetFare: Int,
    minFare: Int = 1000
  ): Int? {
    return findDefaultFareChips(nodes)
      .mapNotNull { RideEvaluator.parseCurrency(it.text) }
      .filter { it in maxOf(1000, minFare) until targetFare }
      .maxOrNull()
  }

  fun findPencilButton(nodes: List<CapturedNode>): CapturedNode? {
    val overflowBtn = findOverflowMenuButton(nodes)
    val byLabelOrId = nodes.firstOrNull { captured ->
      if (captured == overflowBtn) return@firstOrNull false
      val raw = captured.text.trim()
      val norm = RideEvaluator.normalizeText(raw)
      val id = captured.viewId.lowercase()
      val excluded = norm.contains("aceptar") || norm.contains("ocultar") ||
        norm.contains("quejarse") || id.contains("accept") || id.contains("more")
      !excluded && (
        raw == "✎" || raw == "✏" || raw == "✏️" ||
          norm.contains("lapiz") || norm.contains("pencil") ||
          norm == "editar" || norm.contains("editar tarifa") ||
          norm.contains("otra tarifa") || norm.contains("personalizar") ||
          id.contains("pencil") || id.contains("edit") || id.contains("custom_fare")
        )
    }
    if (byLabelOrId != null) return byLabelOrId

    val fareChips = findDefaultFareChips(nodes)
    val rowCenterY = if (fareChips.isNotEmpty()) {
      fareChips.map { it.bounds.centerY() }.average().toInt()
    } else {
      val header = findFareSectionHeader(nodes) ?: return null
      header.bounds.bottom + 90
    }
    val minX = if (fareChips.isNotEmpty()) fareChips.maxOf { it.bounds.right } - 40 else 480

    return nodes.filter { captured ->
      if (captured == overflowBtn || !captured.isClickable) return@filter false
      val norm = RideEvaluator.normalizeText(captured.text)
      !norm.contains("aceptar") && !norm.contains("ocultar") &&
        !norm.contains("oferta") &&
        abs(captured.bounds.centerY() - rowCenterY) <= 140 &&
        captured.bounds.width() in 24..200 &&
        captured.bounds.height() in 24..200 &&
        captured.bounds.centerX() >= minX
    }.maxByOrNull { it.bounds.centerX() }
  }

  fun findRightFareArrow(nodes: List<CapturedNode>): CapturedNode? {
    val overflowBtn = findOverflowMenuButton(nodes)
    val byArrowSymbol = nodes.firstOrNull { captured ->
      if (captured == overflowBtn) return@firstOrNull false
      val raw = captured.text.trim()
      val norm = RideEvaluator.normalizeText(raw)
      val id = captured.viewId.lowercase()
      raw == ">" || raw == "›" || raw == "❯" || raw == "→" ||
        norm.endsWith(">") || norm.endsWith("›") ||
        id.contains("arrow") || id.contains("chevron") || id.contains("next_fare")
    }
    if (byArrowSymbol != null) return byArrowSymbol

    val fareChips = findDefaultFareChips(nodes)
    if (fareChips.isNotEmpty()) {
      val lastChip = fareChips.maxByOrNull { it.bounds.right } ?: return null
      val rowCenterY = lastChip.bounds.centerY()
      val rightArrowBtn = nodes.firstOrNull { captured ->
        if (captured == overflowBtn || captured == lastChip) return@firstOrNull false
        val norm = RideEvaluator.normalizeText(captured.text)
        !norm.contains("aceptar") && !norm.contains("ocultar") &&
          abs(captured.bounds.centerY() - rowCenterY) <= 120 &&
          captured.bounds.width() in 20..200 &&
          captured.bounds.height() in 20..200 &&
          captured.bounds.left >= lastChip.bounds.right - 24
      }
      if (rightArrowBtn != null) return rightArrowBtn

      val lastText = lastChip.text.trim()
      if (lastChip.isClickable && (lastText.contains(">") || lastText.contains("›"))) {
        return lastChip
      }
    }
    return null
  }

  fun findCounterOfferInput(nodes: List<CapturedNode>): CapturedNode? {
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

  fun isTargetFareVerified(nodes: List<CapturedNode>, targetText: String): Boolean {
    val editable = findCounterOfferInput(nodes)
    if (editable != null) {
      return editable.text.replace(Regex("""[^\d]"""), "") == targetText
    }
    return nodes.any { it.text.replace(Regex("""[^\d]"""), "") == targetText }
  }

  fun findFareSubmitButton(nodes: List<CapturedNode>): CapturedNode? {
    val validNodes = nodes.filter { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm.isNotEmpty() &&
        !norm.contains("ofrece tu tarifa") &&
        !norm.contains("no disponible") &&
        !norm.contains("tarifa maxima")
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

  fun findNodeByKeywords(nodes: List<CapturedNode>, keywords: List<String>): CapturedNode? {
    return nodes.firstOrNull { captured ->
      val norm = RideEvaluator.normalizeText(captured.text)
      norm.isNotEmpty() && keywords.any { kw -> norm == kw || norm.contains(kw) }
    }
  }

  private fun isFareText(text: String): Boolean {
    return text.contains("$") ||
      text.contains("cop", ignoreCase = true) ||
      text.contains("col", ignoreCase = true) ||
      Regex("""^\d{1,3}(?:[.,]\d{3})+$""").matches(text)
  }
}
