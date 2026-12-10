package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.data.OuroFirebaseManager

class RutaPilotApp : Application() {
  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
    runCatching {
      OuroFirebaseManager.initFirebase(this)
      OuroFirebaseManager.getOrInitFirestore(this)
    }
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        getString(R.string.notification_channel_name),
        NotificationManager.IMPORTANCE_LOW
      ).apply {
        description = getString(R.string.notification_channel_desc)
        setShowBadge(false)
      }
      val manager = getSystemService(NotificationManager::class.java)
      manager?.createNotificationChannel(channel)
    }
  }

  companion object {
    const val CHANNEL_ID = "rutapilot_bubble_channel"
  }
}
