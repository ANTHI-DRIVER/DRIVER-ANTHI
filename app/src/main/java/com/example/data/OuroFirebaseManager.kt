package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.Source
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed class ActivationResult {
  data class Activated(
    val code: String,
    val appScope: String,
    val expiresAtMillis: Long,
    val expiringSoon: Boolean
  ) : ActivationResult()

  data class Locked(
    val code: String,
    val title: String,
    val message: String,
    val showWhatsAppCta: Boolean,
    val expiresAtMillis: Long = 0L
  ) : ActivationResult()

  data class Invalid(val message: String) : ActivationResult()
  data class Error(val message: String) : ActivationResult()
}

sealed class LicenseCheckOutcome {
  data class Valid(
    val code: String,
    val appScope: String,
    val expiresAtMillis: Long,
    val expiringSoon: Boolean
  ) : LicenseCheckOutcome()

  data class WrongScope(val code: String, val appScope: String, val message: String) : LicenseCheckOutcome()

  data class ExpiredOrInactive(
    val code: String,
    val title: String,
    val message: String,
    val expiresAtMillis: Long
  ) : LicenseCheckOutcome()
}

object OuroFirebaseManager {
  const val PROJECT_ID = "ouro-indriver"
  const val COLLECTION_ACTIVATION_CODES = "activation_codes"
  const val PORTAL_URL = "https://anthi-driver.github.io/ANTHI/"
  const val DEFAULT_PHONE_PREFIX = "+57"

  // Separación de apps por app_scope en activation_codes:
  // En este APK (inDrive) solo se permiten "indriver" o "combo".
  // (En ANTHI DRIVER 2 / com.anthi.driver.didi usar CURRENT_APP_SCOPE = SCOPE_DIDI y allowed = setOf(SCOPE_DIDI, SCOPE_COMBO).)
  const val SCOPE_INDRIVER = "indriver"
  const val SCOPE_DIDI = "didi"
  const val SCOPE_COMBO = "combo"
  const val CURRENT_APP_SCOPE = SCOPE_INDRIVER
  val ALLOWED_APP_SCOPES: Set<String> = setOf(SCOPE_INDRIVER, SCOPE_COMBO)

  const val EXPIRY_WARNING_WINDOW_MS = 5L * 24L * 60L * 60L * 1000L
  const val LICENSE_ONLINE_REVALIDATE_INTERVAL_MS = 2L * 60L * 1000L
  const val LICENSE_CLOCK_CHECK_INTERVAL_MS = 15L * 1000L
  const val EXPIRED_TITLE = "Licencia vencida - Activar aplicación"
  const val RENEWAL_WHATSAPP_CTA = "Solo WhatsApp: 313 430 3727 / 320 921 7138"
  const val WHATSAPP_PRIMARY_URL = "https://wa.me/573134303727"
  const val WHATSAPP_SECONDARY_URL = "https://wa.me/573209217138"
  private const val SERVER_TIME_URL = "https://firestore.googleapis.com/"

  @Volatile
  private var anchorServerNowMs: Long = 0L

  @Volatile
  private var anchorElapsedRealtimeMs: Long = 0L

  fun buildPortalCodeUrl(code: String): String {
    val clean = code.trim().uppercase()
    if (clean.isEmpty()) return PORTAL_URL
    val encoded = URLEncoder.encode(clean, "UTF-8")
    return "$PORTAL_URL?code=$encoded"
  }

  /**
   * Calcula la hora confiable combinando reloj del sistema, último sello de servidor persistido
   * y reloj monotónico (elapsedRealtime) para impedir evasión atrasando la hora del teléfono.
   */
  fun computeEffectiveNowMs(
    deviceNowMs: Long,
    lastTrustedNowMs: Long,
    serverAnchorMs: Long,
    serverAnchorElapsedMs: Long,
    currentElapsedMs: Long
  ): Long {
    val monotonicServerNow = if (serverAnchorMs > 0L && currentElapsedMs >= serverAnchorElapsedMs) {
      serverAnchorMs + (currentElapsedMs - serverAnchorElapsedMs)
    } else {
      0L
    }
    return maxOf(deviceNowMs, lastTrustedNowMs, monotonicServerNow)
  }

  fun currentEffectiveNowMs(preferences: PilotPreferences): Long {
    val effective = computeEffectiveNowMs(
      deviceNowMs = System.currentTimeMillis(),
      lastTrustedNowMs = preferences.getLastTrustedNowMs(),
      serverAnchorMs = anchorServerNowMs,
      serverAnchorElapsedMs = anchorElapsedRealtimeMs,
      currentElapsedMs = SystemClock.elapsedRealtime()
    )
    preferences.recordTrustedNowMs(effective)
    return effective
  }

  private fun fetchServerTimeMillis(timeoutMs: Int = 3500): Long? {
    var conn: HttpURLConnection? = null
    return runCatching {
      conn = (URL(SERVER_TIME_URL).openConnection() as HttpURLConnection).apply {
        requestMethod = "HEAD"
        connectTimeout = timeoutMs
        readTimeout = timeoutMs
        instanceFollowRedirects = false
      }
      val dateMs = conn?.getHeaderFieldDate("Date", 0L) ?: 0L
      dateMs.takeIf { it > 0L }
    }.getOrNull().also {
      runCatching { conn?.disconnect() }
    }
  }

  suspend fun refreshTrustedNowMs(preferences: PilotPreferences): Long = withContext(Dispatchers.IO) {
    val serverMs = fetchServerTimeMillis()
    if (serverMs != null && serverMs > 0L) {
      anchorServerNowMs = serverMs
      anchorElapsedRealtimeMs = SystemClock.elapsedRealtime()
      preferences.recordTrustedNowMs(serverMs)
    }
    currentEffectiveNowMs(preferences)
  }

  // Valores directos de respaldo para ouro-indriver cuando BuildConfig.OURO_FIREBASE_* está vacío
  private const val PLACEHOLDER_APP_ID = "1:000000000000:android:0000000000000000"
  private const val DEFAULT_PROJECT_ID = PROJECT_ID
  private const val DEFAULT_APP_ID = "1:643395716295:web:8d314539a8d7f8fdd82ae2"
  private const val DEFAULT_API_KEY = "AIzaSyBOt6su9_sQXCu-YCdFei77_zlJkSsbho4"
  private const val DEFAULT_STORAGE_BUCKET = "ouro-indriver.firebasestorage.app"
  private const val DEFAULT_MESSAGING_SENDER_ID = "643395716295"

  @Volatile
  private var firestoreInstance: FirebaseFirestore? = null

  fun initFirebase(context: Context): FirebaseApp {
    val appContext = context.applicationContext
    val existingDefault = FirebaseApp.getApps(appContext)
      .firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
    if (existingDefault != null) return existingDefault

    synchronized(this) {
      val recheck = FirebaseApp.getApps(appContext)
        .firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
      if (recheck != null) return recheck

      val hasCustomApiKey = BuildConfig.OURO_FIREBASE_API_KEY.trim().let {
        it.isNotBlank() && !it.startsWith("CHANGE_ME")
      }
      val projectId = BuildConfig.OURO_FIREBASE_PROJECT_ID.trim().ifBlank { DEFAULT_PROJECT_ID }
      val appId = BuildConfig.OURO_FIREBASE_APP_ID.trim()
        .takeIf { it.isNotBlank() && it != PLACEHOLDER_APP_ID } ?: DEFAULT_APP_ID
      val apiKey = BuildConfig.OURO_FIREBASE_API_KEY.trim()
        .takeIf { it.isNotBlank() && !it.startsWith("CHANGE_ME") } ?: DEFAULT_API_KEY
      val storageBucket = if (hasCustomApiKey) {
        BuildConfig.OURO_FIREBASE_STORAGE_BUCKET.trim().ifBlank { DEFAULT_STORAGE_BUCKET }
      } else {
        DEFAULT_STORAGE_BUCKET
      }

      val options = FirebaseOptions.Builder()
        .setProjectId(projectId)
        .setApplicationId(appId)
        .setApiKey(apiKey)
        .setStorageBucket(storageBucket)
        .setGcmSenderId(DEFAULT_MESSAGING_SENDER_ID)
        .build()

      return FirebaseApp.initializeApp(appContext, options)
    }
  }

  fun getOrInitFirestore(context: Context): FirebaseFirestore {
    firestoreInstance?.let { return it }

    synchronized(this) {
      firestoreInstance?.let { return it }

      val firebaseApp = initFirebase(context)
      val db = FirebaseFirestore.getInstance(firebaseApp)

      runCatching {
        val settings = FirebaseFirestoreSettings.Builder()
          .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
          .build()
        db.firestoreSettings = settings
      }
      db.enableNetwork()

      firestoreInstance = db
      return db
    }
  }

  fun isNetworkAvailable(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      ?: return true
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }

  private val PHONE_SEPARATORS_REGEX = Regex("""[\s\-().]""")
  private val PHONE_DIGITS_REGEX = Regex("""^\+?\d+$""")

  fun sanitizePhoneInput(raw: String): String {
    val stripped = raw.trim().replace(PHONE_SEPARATORS_REGEX, "")
    if (stripped.isEmpty()) return ""
    val deduped = when {
      stripped.startsWith("+57+") -> "+" + stripped.removePrefix("+57+")
      stripped.startsWith("+5700") -> "+" + stripped.removePrefix("+5700")
      else -> stripped
    }
    val hasPlus = deduped.startsWith("+")
    val digits = deduped.filter { it.isDigit() }
    val collapsed = if (hasPlus && digits.length == 14 && digits.startsWith("5757")) {
      digits.drop(2)
    } else {
      digits
    }
    val limited = collapsed.take(15)
    return if (hasPlus) "+$limited" else limited
  }

  fun isPhoneEmpty(raw: String): Boolean {
    val cleaned = raw.trim().replace(PHONE_SEPARATORS_REGEX, "")
    return cleaned.isEmpty() || cleaned == "+" || cleaned == DEFAULT_PHONE_PREFIX
  }

  /**
   * Returns "" when empty (or only "+" / "+57"), null when invalid format/length,
   * or a normalized E.164-like "+..." string when valid.
   */
  fun normalizePhone(raw: String): String? {
    val cleaned = raw.trim().replace(PHONE_SEPARATORS_REGEX, "")
    if (cleaned.isEmpty() || cleaned == "+" || cleaned == DEFAULT_PHONE_PREFIX) return ""
    val deduped = when {
      cleaned.startsWith("+57+") -> "+" + cleaned.removePrefix("+57+")
      cleaned.startsWith("+5700") -> "+" + cleaned.removePrefix("+5700")
      else -> cleaned
    }
    val candidate = if (deduped.startsWith("00")) "+${deduped.drop(2)}" else deduped
    if (!PHONE_DIGITS_REGEX.matches(candidate)) return null
    if (candidate.startsWith("+")) {
      var digits = candidate.drop(1)
      if (digits.length == 14 && digits.startsWith("5757")) {
        digits = digits.drop(2)
      }
      if (digits.startsWith("57")) {
        return if (digits.length == 12) "+$digits" else null
      }
      return if (digits.length in 7..15) "+$digits" else null
    }
    if (candidate.length == 10 && candidate.startsWith("3")) return "+57$candidate"
    if (candidate.length == 12 && candidate.startsWith("57")) return "+$candidate"
    return if (candidate.length in 7..15) "+$candidate" else null
  }

  fun normalizeAppScope(rawScope: String?, code: String = ""): String {
    val normalized = rawScope?.trim()?.lowercase().orEmpty()
    if (normalized == SCOPE_INDRIVER || normalized == SCOPE_DIDI || normalized == SCOPE_COMBO) {
      return normalized
    }
    val upperCode = code.trim().uppercase()
    return when {
      upperCode.startsWith("AD2-") -> SCOPE_DIDI
      upperCode.startsWith("CMB-") -> SCOPE_COMBO
      upperCode.startsWith("IND-") -> SCOPE_INDRIVER
      else -> SCOPE_INDRIVER
    }
  }

  fun isScopeAllowedForCurrentApp(
    appScope: String,
    allowedScopes: Set<String> = ALLOWED_APP_SCOPES
  ): Boolean {
    return appScope.trim().lowercase() in allowedScopes
  }

  fun scopeDisplayLabel(appScope: String): String = when (appScope.trim().lowercase()) {
    SCOPE_DIDI -> "ANTHI DRIVER 2"
    SCOPE_COMBO -> "Combo (inDrive + ANTHI DRIVER 2)"
    else -> "ANTHI DRIVER (inDrive)"
  }

  fun wrongScopeMessage(
    appScope: String,
    currentAppScope: String = CURRENT_APP_SCOPE
  ): String {
    val codeLabel = scopeDisplayLabel(appScope)
    return if (currentAppScope == SCOPE_DIDI) {
      "Este código es exclusivo para $codeLabel. Para usar ANTHI DRIVER 2 adquiere el plan AD2- o el plan CMB- (Combo). $RENEWAL_WHATSAPP_CTA"
    } else {
      "Este código es exclusivo para $codeLabel. Para usar inDrive adquiere el plan IND- o el plan CMB- (Combo). $RENEWAL_WHATSAPP_CTA"
    }
  }

  fun parseExpiresAtMillis(doc: DocumentSnapshot): Long? {
    return parseDateValueMillis(doc.get("expiresAt"))
      ?: parseDateValueMillis(doc.get("fecha_vencimiento"))
  }

  private fun parseDateValueMillis(value: Any?): Long? = when (value) {
    null -> null
    is Timestamp -> value.toDate().time
    is Date -> value.time
    is Number -> value.toLong().takeIf { it > 0L }
    is String -> runCatching { Instant.parse(value.trim()).toEpochMilli() }.getOrNull()
    else -> null
  }

  fun formatExpiryDate(millis: Long): String {
    if (millis <= 0L) return "Sin fecha"
    return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("es-CO")).format(Date(millis))
  }

  fun formatRemainingShort(expiresAtMillis: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diffMs = (expiresAtMillis - nowMs).coerceAtLeast(0L)
    val totalHours = (diffMs / (60L * 60L * 1000L)).coerceAtLeast(1L)
    val days = totalHours / 24L
    val hours = totalHours % 24L
    return when {
      days > 0L && hours > 0L -> "${days}d ${hours}h"
      days > 0L -> "${days}d"
      else -> "${totalHours}h"
    }
  }

  fun isExpiringSoon(expiresAtMillis: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
    val diffMs = expiresAtMillis - nowMs
    return diffMs in 1L..EXPIRY_WARNING_WINDOW_MS
  }

  fun buildExpiryWarningBanner(expiresAtMillis: Long, nowMs: Long = System.currentTimeMillis()): String? {
    if (!isExpiringSoon(expiresAtMillis, nowMs)) return null
    val remaining = formatRemainingShort(expiresAtMillis, nowMs)
    val dateStr = formatExpiryDate(expiresAtMillis)
    return "Tu licencia vence en $remaining ($dateStr). Actualiza tu pago o acreditación para evitar el bloqueo. $RENEWAL_WHATSAPP_CTA"
  }

  fun evaluateLicenseState(
    code: String,
    statusRaw: String?,
    appScopeRaw: String?,
    expiresAtMillis: Long?,
    nowMs: Long = System.currentTimeMillis(),
    currentAppScope: String = CURRENT_APP_SCOPE,
    allowedScopes: Set<String> = ALLOWED_APP_SCOPES
  ): LicenseCheckOutcome {
    val cleanCode = code.trim().uppercase()
    val status = statusRaw?.trim()?.uppercase().orEmpty()
    val appScope = normalizeAppScope(appScopeRaw, cleanCode)

    if (!isScopeAllowedForCurrentApp(appScope, allowedScopes)) {
      return LicenseCheckOutcome.WrongScope(
        code = cleanCode,
        appScope = appScope,
        message = wrongScopeMessage(appScope, currentAppScope)
      )
    }

    if (status != "ACTIVE") {
      val statusLabel = status.ifBlank { "INACTIVO" }
      return LicenseCheckOutcome.ExpiredOrInactive(
        code = cleanCode,
        title = EXPIRED_TITLE,
        message = "Estado actual: $statusLabel. Activa o renueva tu código para continuar.",
        expiresAtMillis = expiresAtMillis ?: 0L
      )
    }

    if (expiresAtMillis == null || expiresAtMillis <= 0L) {
      return LicenseCheckOutcome.ExpiredOrInactive(
        code = cleanCode,
        title = EXPIRED_TITLE,
        message = "El código no tiene una fecha de vencimiento válida (expiresAt). Solicita actualización.",
        expiresAtMillis = 0L
      )
    }

    if (expiresAtMillis <= nowMs) {
      return LicenseCheckOutcome.ExpiredOrInactive(
        code = cleanCode,
        title = EXPIRED_TITLE,
        message = "Tu licencia venció el ${formatExpiryDate(expiresAtMillis)}. Renueva para reactivar el acceso.",
        expiresAtMillis = expiresAtMillis
      )
    }

    return LicenseCheckOutcome.Valid(
      code = cleanCode,
      appScope = appScope,
      expiresAtMillis = expiresAtMillis,
      expiringSoon = isExpiringSoon(expiresAtMillis, nowMs)
    )
  }
}

class ActivationRepository(
  private val context: Context,
  private val preferences: PilotPreferences
) {
  private suspend fun fetchMatchedDoc(code: String): DocumentSnapshot? {
    val db = OuroFirebaseManager.getOrInitFirestore(context)
    runCatching { db.enableNetwork().await() }
    val collection = db.collection(OuroFirebaseManager.COLLECTION_ACTIVATION_CODES)

    val directSnapshot = try {
      collection.document(code).get(Source.SERVER).await()
    } catch (e: FirebaseFirestoreException) {
      if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
        runCatching { db.enableNetwork().await() }
        delay(500L)
        collection.document(code).get(Source.SERVER).await()
      } else {
        throw e
      }
    }
    if (directSnapshot.exists()) return directSnapshot

    val querySnapshot = try {
      collection
        .whereEqualTo("code", code)
        .limit(1)
        .get(Source.SERVER)
        .await()
    } catch (e: FirebaseFirestoreException) {
      if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
        runCatching { db.enableNetwork().await() }
        delay(500L)
        collection
          .whereEqualTo("code", code)
          .limit(1)
          .get(Source.SERVER)
          .await()
      } else {
        throw e
      }
    }
    return querySnapshot.documents.firstOrNull()
  }

  suspend fun validateAndActivate(
    rawCode: String,
    rawPhone: String,
    sessionEmail: String? = null
  ): ActivationResult = withContext(Dispatchers.IO) {
    val code = rawCode.trim().uppercase()
    if (code.isEmpty()) {
      return@withContext ActivationResult.Invalid("Ingresa un código de activación.")
    }

    val normalizedPhone = OuroFirebaseManager.normalizePhone(rawPhone)
    if (normalizedPhone == "") {
      return@withContext ActivationResult.Invalid("Ingresa tu celular obligatorio (ej. +573001234567).")
    }
    if (normalizedPhone == null) {
      return@withContext ActivationResult.Invalid(
        "Celular inválido. Para Colombia son 10 dígitos tras +57 (ej. +573001234567)."
      )
    }

    if (!OuroFirebaseManager.isNetworkAvailable(context)) {
      return@withContext ActivationResult.Error(
        "Sin conexión a internet. Verifica tus datos o Wi-Fi e intenta de nuevo."
      )
    }

    try {
      val matchedDoc = fetchMatchedDoc(code)
      if (matchedDoc == null || !matchedDoc.exists()) {
        return@withContext ActivationResult.Invalid("Código no encontrado en ouro-indriver.")
      }

      val trustedNowMs = OuroFirebaseManager.refreshTrustedNowMs(preferences)
      val status = matchedDoc.getString("status")
      val appScopeRaw = matchedDoc.getString("app_scope")
      val expiresAtMillis = OuroFirebaseManager.parseExpiresAtMillis(matchedDoc)

      when (
        val outcome = OuroFirebaseManager.evaluateLicenseState(
          code = code,
          statusRaw = status,
          appScopeRaw = appScopeRaw,
          expiresAtMillis = expiresAtMillis,
          nowMs = trustedNowMs
        )
      ) {
        is LicenseCheckOutcome.WrongScope -> {
          return@withContext ActivationResult.Invalid(outcome.message)
        }
        is LicenseCheckOutcome.ExpiredOrInactive -> {
          preferences.lockActivationExpired(
            code = outcome.code,
            reason = outcome.message,
            expiresAtMillis = outcome.expiresAtMillis
          )
          return@withContext ActivationResult.Locked(
            code = outcome.code,
            title = outcome.title,
            message = outcome.message,
            showWhatsAppCta = true,
            expiresAtMillis = outcome.expiresAtMillis
          )
        }
        is LicenseCheckOutcome.Valid -> {
          val existingPhoneRaw = matchedDoc.getString("telefono")
            ?: matchedDoc.getString("phone")
            ?: ""
          val existingPhoneNorm = OuroFirebaseManager.normalizePhone(existingPhoneRaw).orEmpty()
          val existingEmail = (matchedDoc.getString("correo")
            ?: matchedDoc.getString("email")
            ?: "").trim().lowercase()
          val normalizedSessionEmail = sessionEmail?.trim()?.lowercase().orEmpty()

          val updates = mutableMapOf<String, Any>()
          if (existingPhoneNorm != normalizedPhone) {
            updates["telefono"] = normalizedPhone
            updates["codigo"] = outcome.code
          }
          if (existingEmail.isBlank() && normalizedSessionEmail.isNotBlank()) {
            updates["correo"] = normalizedSessionEmail
          }
          if (updates.isNotEmpty()) {
            updates["updatedAt"] = FieldValue.serverTimestamp()
            try {
              matchedDoc.reference.update(updates).await()
            } catch (e: FirebaseFirestoreException) {
              if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                return@withContext ActivationResult.Error(
                  "Código válido, pero sin permiso en ouro-indriver para guardar el celular. Regístralo en el panel o habilita la regla de actualización de 'telefono'."
                )
              }
              throw e
            }
          }

          preferences.saveActivation(
            code = outcome.code,
            phone = normalizedPhone,
            appScope = outcome.appScope,
            expiresAtMillis = outcome.expiresAtMillis
          )
          ActivationResult.Activated(
            code = outcome.code,
            appScope = outcome.appScope,
            expiresAtMillis = outcome.expiresAtMillis,
            expiringSoon = outcome.expiringSoon
          )
        }
      }
    } catch (e: Exception) {
      val reason = e.localizedMessage ?: "Error de conexión con Firestore"
      ActivationResult.Error("No se pudo validar en ouro-indriver: $reason")
    }
  }

  /**
   * Revalida en línea status, app_scope y expiresAt al abrir o reanudar la app.
   * No depende de una bandera local eterna: si Firestore marca vencida/pausada/otro scope,
   * bloquea de inmediato en el gate de login.
   */
  suspend fun revalidateStoredLicense(): ActivationResult? = withContext(Dispatchers.IO) {
    val current = preferences.activation.value
    val code = current.activationCode.trim().uppercase()
    if (code.isBlank()) return@withContext null

    val now = OuroFirebaseManager.currentEffectiveNowMs(preferences)
    if (!OuroFirebaseManager.isNetworkAvailable(context)) {
      return@withContext if (current.expiresAtMillis > now &&
        OuroFirebaseManager.isScopeAllowedForCurrentApp(
          OuroFirebaseManager.normalizeAppScope(current.appScope, code)
        )
      ) {
        ActivationResult.Activated(
          code = code,
          appScope = OuroFirebaseManager.normalizeAppScope(current.appScope, code),
          expiresAtMillis = current.expiresAtMillis,
          expiringSoon = OuroFirebaseManager.isExpiringSoon(current.expiresAtMillis, now)
        )
      } else {
        val reason = if (current.expiresAtMillis in 1L..now) {
          "Tu licencia venció el ${OuroFirebaseManager.formatExpiryDate(current.expiresAtMillis)}. Conéctate tras renovar para reactivar."
        } else {
          "Sin conexión para validar tu licencia en ouro-indriver."
        }
        preferences.lockActivationExpired(code, reason, current.expiresAtMillis)
        ActivationResult.Locked(
          code = code,
          title = OuroFirebaseManager.EXPIRED_TITLE,
          message = reason,
          showWhatsAppCta = true,
          expiresAtMillis = current.expiresAtMillis
        )
      }
    }

    try {
      val matchedDoc = fetchMatchedDoc(code)
      if (matchedDoc == null || !matchedDoc.exists()) {
        val reason = "El código $code ya no existe en activation_codes."
        preferences.lockActivationExpired(code, reason, 0L)
        return@withContext ActivationResult.Locked(
          code = code,
          title = OuroFirebaseManager.EXPIRED_TITLE,
          message = reason,
          showWhatsAppCta = true,
          expiresAtMillis = 0L
        )
      }

      val trustedNowMs = OuroFirebaseManager.refreshTrustedNowMs(preferences)
      val outcome = OuroFirebaseManager.evaluateLicenseState(
        code = code,
        statusRaw = matchedDoc.getString("status"),
        appScopeRaw = matchedDoc.getString("app_scope"),
        expiresAtMillis = OuroFirebaseManager.parseExpiresAtMillis(matchedDoc),
        nowMs = trustedNowMs
      )

      when (outcome) {
        is LicenseCheckOutcome.WrongScope -> {
          preferences.lockActivationExpired(code, outcome.message, 0L)
          ActivationResult.Locked(
            code = code,
            title = OuroFirebaseManager.EXPIRED_TITLE,
            message = outcome.message,
            showWhatsAppCta = true,
            expiresAtMillis = 0L
          )
        }
        is LicenseCheckOutcome.ExpiredOrInactive -> {
          preferences.lockActivationExpired(code, outcome.message, outcome.expiresAtMillis)
          ActivationResult.Locked(
            code = code,
            title = outcome.title,
            message = outcome.message,
            showWhatsAppCta = true,
            expiresAtMillis = outcome.expiresAtMillis
          )
        }
        is LicenseCheckOutcome.Valid -> {
          preferences.saveActivation(
            code = outcome.code,
            phone = current.activationPhone,
            appScope = outcome.appScope,
            expiresAtMillis = outcome.expiresAtMillis
          )
          ActivationResult.Activated(
            code = outcome.code,
            appScope = outcome.appScope,
            expiresAtMillis = outcome.expiresAtMillis,
            expiringSoon = outcome.expiringSoon
          )
        }
      }
    } catch (_: Exception) {
      // Fallo transitorio de red: respetar expiresAt local solo si sigue vigente con reloj confiable.
      if (current.expiresAtMillis > OuroFirebaseManager.currentEffectiveNowMs(preferences)) {
        null
      } else {
        val reason = "Tu licencia venció o no se pudo confirmar su vigencia en línea."
        preferences.lockActivationExpired(code, reason, current.expiresAtMillis)
        ActivationResult.Locked(
          code = code,
          title = OuroFirebaseManager.EXPIRED_TITLE,
          message = reason,
          showWhatsAppCta = true,
          expiresAtMillis = current.expiresAtMillis
        )
      }
    }
  }
}
