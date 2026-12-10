package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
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
}

class ActivationRepository(
  private val context: Context,
  private val preferences: PilotPreferences
) {
  suspend fun validateAndActivate(rawCode: String): ActivationResult = withContext(Dispatchers.IO) {
    val code = rawCode.trim()
    if (code.isEmpty()) {
      return@withContext ActivationResult.Invalid("Ingresa un código de activación.")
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

      preferences.saveActivation(code)
      ActivationResult.Activated(code)
    } catch (e: Exception) {
      val reason = e.localizedMessage ?: "Error de conexión con Firestore"
      ActivationResult.Error("No se pudo validar en ouro-indriver: $reason")
    }
  }
}
