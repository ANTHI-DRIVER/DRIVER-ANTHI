package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed class ActivationResult {
  data class Activated(val code: String) : ActivationResult()
  data class Invalid(val message: String) : ActivationResult()
  data class Error(val message: String) : ActivationResult()
}

object OuroFirebaseManager {
  const val PROJECT_ID = "ouro-indriver"
  const val COLLECTION_ACTIVATION_CODES = "activation_codes"
  const val PORTAL_URL = "https://anthi-driver.github.io/ANTHI/"
  const val DEFAULT_PHONE_PREFIX = "+57"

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
}

class ActivationRepository(
  private val context: Context,
  private val preferences: PilotPreferences
) {
  suspend fun validateAndActivate(
    rawCode: String,
    rawPhone: String,
    sessionEmail: String? = null
  ): ActivationResult = withContext(Dispatchers.IO) {
    val code = rawCode.trim()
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
      val db = OuroFirebaseManager.getOrInitFirestore(context)
      runCatching { db.enableNetwork().await() }

      val collection = db.collection(OuroFirebaseManager.COLLECTION_ACTIVATION_CODES)

      // 1) Look up directly by document ID (prefer server, retry default on cold network)
      val directSnapshot = try {
        collection.document(code).get(Source.SERVER).await()
      } catch (e: FirebaseFirestoreException) {
        if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
          runCatching { db.enableNetwork().await() }
          delay(500L)
          collection.document(code).get(Source.DEFAULT).await()
        } else {
          throw e
        }
      }

      val matchedDoc = if (directSnapshot.exists()) {
        directSnapshot
      } else {
        // 2) Fallback: query by 'code' field in case doc IDs are auto-generated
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
              .get(Source.DEFAULT)
              .await()
          } else {
            throw e
          }
        }
        querySnapshot.documents.firstOrNull()
      }

      if (matchedDoc == null || !matchedDoc.exists()) {
        return@withContext ActivationResult.Invalid("Código no encontrado en ouro-indriver.")
      }

      val status = matchedDoc.getString("status")?.trim()?.uppercase().orEmpty()
      if (status != "ACTIVE") {
        val statusLabel = status.ifBlank { "INACTIVO" }
        return@withContext ActivationResult.Invalid("Código no activo (estado: $statusLabel).")
      }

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
        updates["codigo"] = code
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

      preferences.saveActivation(code, normalizedPhone)
      ActivationResult.Activated(code)
    } catch (e: Exception) {
      val reason = e.localizedMessage ?: "Error de conexión con Firestore"
      ActivationResult.Error("No se pudo validar en ouro-indriver: $reason")
    }
  }
}
