package com.example.service

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceAnnouncer(context: Context) : TextToSpeech.OnInitListener {
  private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
  @Volatile
  private var ready = false

  override fun onInit(status: Int) {
    if (status == TextToSpeech.SUCCESS) {
      val engine = tts ?: return
      val esCo = Locale("es", "CO")
      val esEs = Locale("es", "ES")
      val result = when {
        engine.isLanguageAvailable(esCo) >= TextToSpeech.LANG_AVAILABLE -> engine.setLanguage(esCo)
        engine.isLanguageAvailable(esEs) >= TextToSpeech.LANG_AVAILABLE -> engine.setLanguage(esEs)
        else -> engine.setLanguage(Locale("es"))
      }
      engine.setSpeechRate(1.08f)
      ready = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
    } else {
      ready = false
    }
  }

  fun speakIfEnabled(phrase: String, enabled: Boolean) {
    if (!enabled || !ready || phrase.isBlank()) return
    tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "rp_${System.currentTimeMillis()}")
  }

  fun shutdown() {
    ready = false
    tts?.stop()
    tts?.shutdown()
    tts = null
  }
}
