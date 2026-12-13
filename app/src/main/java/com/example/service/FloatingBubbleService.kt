package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.RutaPilotApp
import com.example.data.PilotPreferences
import com.example.engine.PilotRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class FloatingBubbleService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private lateinit var windowManager: WindowManager
  private lateinit var preferences: PilotPreferences
  private var bubbleView: LinearLayout? = null
  private var statusDotView: View? = null
  private var titleTextView: TextView? = null
  private var subtitleTextView: TextView? = null
  private var targetSectorBadgeView: TextView? = null
  private var bubbleParams: WindowManager.LayoutParams? = null
  private var observerJob: Job? = null
  private var lockoutTickJob: Job? = null

  override fun onCreate() {
    super.onCreate()
    windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    preferences = PilotPreferences(this)

    startForegroundNotification()

    if (!Settings.canDrawOverlays(this)) {
      PilotRuntimeState.setBubbleRunning(false)
      stopSelf()
      return
    }

    createBubbleOverlay()
    PilotRuntimeState.setBubbleRunning(true)
    observeState()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        PilotRuntimeState.setBubbleRunning(false)
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_TOGGLE_SCAN -> {
        PilotRuntimeState.toggleScanner()
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    observerJob?.cancel()
    lockoutTickJob?.cancel()
    serviceScope.cancel()
    bubbleView?.let { view ->
      runCatching { windowManager.removeView(view) }
    }
    bubbleView = null
    PilotRuntimeState.setBubbleRunning(false)
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun startForegroundNotification() {
    val openAppIntent = PendingIntent.getActivity(
      this,
      100,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val stopIntent = PendingIntent.getService(
      this,
      101,
      Intent(this, FloatingBubbleService::class.java).apply { action = ACTION_STOP },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val notification: Notification = NotificationCompat.Builder(this, RutaPilotApp.CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(getString(R.string.notification_channel_name))
      .setContentText("Burbuja flotante lista para escanear ofertas")
      .setOngoing(true)
      .setContentIntent(openAppIntent)
      .addAction(0, "Detener", stopIntent)
      .build()

    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
    } else {
      0
    }
    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
  }

  private fun createBubbleOverlay() {
    val density = resources.displayMetrics.density
    val padH = (14 * density).toInt()
    val padV = (10 * density).toInt()
    val dotSize = (10 * density).toInt()
    val appName = getString(R.string.app_name)

    val container = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(padH, padV, (10 * density).toInt(), padV)
      background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 22 * density
        setColor(Color.parseColor("#F2101823"))
        setStroke((1.5f * density).toInt(), Color.parseColor("#00E676"))
      }
      elevation = 12 * density
    }

    val dot = View(this).apply {
      layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
        marginEnd = (10 * density).toInt()
      }
      background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor("#F59E0B"))
      }
    }

    val textStack = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
    }

    val title = TextView(this).apply {
      text = appName
      setTextColor(Color.parseColor("#F8FAFC"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
      typeface = Typeface.DEFAULT_BOLD
    }

    val subtitle = TextView(this).apply {
      text = "Pausado"
      setTextColor(Color.parseColor("#CBD5E1"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
    }

    val sectorBadge = TextView(this).apply {
      visibility = View.GONE
      maxLines = 1
      ellipsize = TextUtils.TruncateAt.END
      maxWidth = (170 * density).toInt()
      setTextColor(Color.parseColor("#6EE7B7"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
      typeface = Typeface.DEFAULT_BOLD
      setPadding((7 * density).toInt(), (2 * density).toInt(), (7 * density).toInt(), (2 * density).toInt())
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
      ).apply {
        topMargin = (4 * density).toInt()
      }
      background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 10 * density
        setColor(Color.parseColor("#2600E676"))
        setStroke((1 * density).toInt(), Color.parseColor("#00E676"))
      }
    }

    textStack.addView(title)
    textStack.addView(subtitle)
    textStack.addView(sectorBadge)

    val openBtn = TextView(this).apply {
      text = "⚙"
      gravity = Gravity.CENTER
      setTextColor(Color.parseColor("#E2E8F0"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
      layoutParams = LinearLayout.LayoutParams((32 * density).toInt(), (32 * density).toInt()).apply {
        marginStart = (10 * density).toInt()
      }
      background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor("#1E293B"))
        setStroke((1 * density).toInt(), Color.parseColor("#334155"))
      }
      setOnClickListener {
        startActivity(
          Intent(this@FloatingBubbleService, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
          }
        )
      }
    }

    container.addView(dot)
    container.addView(textStack)
    container.addView(openBtn)

    val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
      @Suppress("DEPRECATION")
      WindowManager.LayoutParams.TYPE_PHONE
    }

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.WRAP_CONTENT,
      WindowManager.LayoutParams.WRAP_CONTENT,
      layoutType,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      x = (16 * density).toInt()
      y = (140 * density).toInt()
    }

    var initialX = 0
    var initialY = 0
    var initialTouchX = 0f
    var initialTouchY = 0f
    var moved = false

    container.setOnTouchListener { _, event ->
      when (event.action) {
        MotionEvent.ACTION_DOWN -> {
          initialX = params.x
          initialY = params.y
          initialTouchX = event.rawX
          initialTouchY = event.rawY
          moved = false
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = (event.rawX - initialTouchX).toInt()
          val dy = (event.rawY - initialTouchY).toInt()
          if (abs(dx) > 10 || abs(dy) > 10) {
            moved = true
            params.x = initialX + dx
            params.y = initialY + dy
            runCatching { windowManager.updateViewLayout(container, params) }
          }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (!moved) {
            PilotRuntimeState.toggleScanner()
          }
          true
        }
        else -> false
      }
    }

    bubbleView = container
    statusDotView = dot
    titleTextView = title
    subtitleTextView = subtitle
    targetSectorBadgeView = sectorBadge
    bubbleParams = params
    windowManager.addView(container, params)
  }

  private fun observeState() {
    observerJob = serviceScope.launch {
      combine(
        PilotRuntimeState.scannerActive,
        PilotRuntimeState.lockoutRemainingMs,
        PilotRuntimeState.statusHeadline,
        preferences.config
      ) { active, lockoutMs, headline, config ->
        Triple(active, lockoutMs, Pair(headline, config))
      }.collect { (active, lockoutMs, meta) ->
        val (headline, config) = meta
        val density = resources.displayMetrics.density

        val strokeColor = when {
          lockoutMs > 0L -> Color.parseColor("#EF4444")
          active -> Color.parseColor("#00E676")
          else -> Color.parseColor("#F59E0B")
        }

        val dotDrawable = statusDotView?.background as? GradientDrawable
        dotDrawable?.setColor(strokeColor)

        val bgDrawable = bubbleView?.background as? GradientDrawable
        bgDrawable?.setStroke((1.5f * density).toInt(), strokeColor)

        val appName = getString(R.string.app_name)
        titleTextView?.text = if (active) {
          "$appName · ACTIVO (${config.vehicleMode.label})"
        } else {
          "$appName · PAUSADO (${config.vehicleMode.label})"
        }

        subtitleTextView?.text = if (lockoutMs > 0L) {
          val secs = ((lockoutMs + 999L) / 1000L)
          "Bloqueo ${secs}s · NO DISPONIBLE"
        } else {
          "$headline · $${config.valorMinimoKm}/km"
        }

        val activeSector = config.targetSector.trim()
        if (activeSector.isNotEmpty()) {
          targetSectorBadgeView?.text = "Rumbo: $activeSector"
          targetSectorBadgeView?.visibility = View.VISIBLE
        } else {
          targetSectorBadgeView?.text = ""
          targetSectorBadgeView?.visibility = View.GONE
        }

        if (lockoutMs > 0L && lockoutTickJob?.isActive != true) {
          startLockoutTicker()
        }
      }
    }
  }

  private fun startLockoutTicker() {
    lockoutTickJob?.cancel()
    lockoutTickJob = serviceScope.launch {
      while (isActive) {
        val remaining = PilotRuntimeState.refreshLockoutRemaining()
        if (remaining <= 0L) break
        delay(500L)
      }
    }
  }

  companion object {
    const val NOTIFICATION_ID = 4102
    const val ACTION_STOP = "com.example.action.STOP_BUBBLE"
    const val ACTION_TOGGLE_SCAN = "com.example.action.TOGGLE_SCAN"

    fun start(context: Context) {
      val intent = Intent(context, FloatingBubbleService::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, FloatingBubbleService::class.java))
    }
  }
}
