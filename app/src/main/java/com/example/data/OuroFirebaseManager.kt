package com.example.data

import android.content.Context
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed class ActivationResult {
  data class Activated(val code: String) : ActivationResult()
  data class Invalid(val message: String) : ActivationResult()
  data class Error(val message: String) : ActivationResult()
}

object OuroFirebaseManager {
  const val PROJECT_ID = "ouro-indriver"
  const val APP_NAME = "ouro-indriver"
  const val COLLECTION_ACTIVATION_CODES = "activation_codes"
  const val PORTAL_URL = "https://anthi-driver.github.io/ANTHI/"

  @Volatile
  private var firestoreInstance: FirebaseFirestore? = null

  fun getOrInitFirestore(context: Context): FirebaseFirestore {
    firestoreInstance?.let { return it }

    synchronized(this) {
      firestoreInstance?.let { return it }

      val appContext = context.applicationContext
      val existingApp = FirebaseApp.getApps(appContext).firstOrNull { it.name == APP_NAME }
      val firebaseApp = existingApp ?: run {
        val projectId = BuildConfig.OURO_FIREBASE_PROJECT_ID.ifBlank { PROJECT_ID }
        val appId = BuildConfig.OURO_FIREBASE_APP_ID.ifBlank { "1:000000000000:android:0000000000000000" }
        val apiKey = BuildConfig.OURO_FIREBASE_API_KEY.ifBlank { "CHANGE_ME_OURO_FIREBASE_API_KEY" }
        val storageBucket = BuildConfig.OURO_FIREBASE_STORAGE_BUCKET.ifBlank { "$projectId.appspot.com" }

        val options = FirebaseOptions.Builder()
          .setProjectId(projectId)
          .setApplicationId(appId)
          .setApiKey(apiKey)
          .setStorageBucket(storageBucket)
          .build()

        FirebaseApp.initializeApp(appContext, options, APP_NAME)
      }

      // Uses the (default) Firestore database for ouro-indriver
      val db = FirebaseFirestore.getInstance(firebaseApp)
      firestoreInstance = db
      return db
    }
  }

  fun hasConfiguredApiKey(): Boolean {
    val key = BuildConfig.OURO_FIREBASE_API_KEY
    return key.isNotBlank() && !key.startsWith("CHANGE_ME")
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

    if (!OuroFirebaseManager.hasConfiguredApiKey()) {
      return@withContext ActivationResult.Error(
        "Falta configurar OURO_FIREBASE_API_KEY de ouro-indriver en Secrets / .env antes de compilar."
      )
    }

    try {
      val db = OuroFirebaseManager.getOrInitFirestore(context)
      val collection = db.collection(OuroFirebaseManager.COLLECTION_ACTIVATION_CODES)

      // 1) Look up directly by document ID
      val directSnapshot = collection.document(code).get(Source.SERVER).await()
      val matchedDoc = if (directSnapshot.exists()) {
        directSnapshot
      } else {
        // 2) Fallback: query by 'code' field in case doc IDs are auto-generated
        val querySnapshot = collection
          .whereEqualTo("code", code)
          .limit(1)
          .get(Source.SERVER)
          .await()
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
