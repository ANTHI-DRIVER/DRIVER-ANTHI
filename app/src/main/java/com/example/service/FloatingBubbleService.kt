package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Outline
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
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.RutaPilotApp
import com.example.data.PilotPreferences
import com.example.data.TariffMode
import com.example.engine.PilotRuntimeState
import com.example.engine.RideEvaluator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class FloatingBubbleService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private lateinit var windowManager: WindowManager
  private lateinit var preferences: PilotPreferences
  private var overlayRootView: FrameLayout? = null
  private var bubbleView: LinearLayout? = null
  private var shieldView: FrameLayout? = null
  private var statusDotView: View? = null
  private var titleTextView: TextView? = null
  private var subtitleTextView: TextView? = null
  private var targetSectorBadgeView: TextView? = null
  private var toggleScanBtnView: TextView? = null
  private var tariffModeBtnView: TextView? = null
  private var bubbleParams: WindowManager.LayoutParams? = null
  private var isCollapsed: Boolean = false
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
    overlayRootView?.let { view ->
      runCatching { windowManager.removeView(view) }
    }
    overlayRootView = null
    bubbleView = null
    shieldView = null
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
    val dotSize = (10 * density).toInt()
    val appName = getString(R.string.app_name)

    val rootContainer = FrameLayout(this).apply {
      clipChildren = false
      clipToPadding = false
    }

    val container = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding((10 * density).toInt(), (6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt())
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
        marginEnd = (8 * density).toInt()
      }
      background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor("#F59E0B"))
      }
    }

    val textMaxWidth = (resources.displayMetrics.widthPixels - (244 * density).toInt())
      .coerceIn((96 * density).toInt(), (185 * density).toInt())

    val textStack = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
    }

    val title = TextView(this).apply {
      text = appName
      maxLines = 1
      ellipsize = TextUtils.TruncateAt.END
      maxWidth = textMaxWidth
      setTextColor(Color.parseColor("#F8FAFC"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
      typeface = Typeface.DEFAULT_BOLD
    }

    val subtitle = TextView(this).apply {
      text = "Pausado"
      maxLines = 1
      ellipsize = TextUtils.TruncateAt.END
      maxWidth = textMaxWidth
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

    val toggleScanBtn = TextView(this).apply {
      text = getString(R.string.bubble_activate_label)
      gravity = Gravity.CENTER
      maxLines = 1
      minWidth = (48 * density).toInt()
      minHeight = (48 * density).toInt()
      setTextColor(Color.parseColor("#A7F3D0"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
      typeface = Typeface.DEFAULT_BOLD
      setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
      ).apply {
        marginStart = (4 * density).toInt()
      }
      background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 12 * density
        setColor(Color.parseColor("#3300E676"))
        setStroke((1 * density).toInt(), Color.parseColor("#00E676"))
      }
      setOnClickListener { PilotRuntimeState.toggleScanner() }
    }

    val openBtn = TextView(this).apply {
      text = "⚙"
      contentDescription = getString(R.string.bubble_open_app_desc)
      gravity = Gravity.CENTER
      setTextColor(Color.parseColor("#E2E8F0"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
      layoutParams = LinearLayout.LayoutParams((32 * density).toInt(), (32 * density).toInt()).apply {
        marginStart = (4 * density).toInt()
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

    val minimizeBtn = FrameLayout(this).apply {
      contentDescription = getString(R.string.bubble_minimize_desc)
      isClickable = true
      isFocusable = true
      layoutParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt())
      addView(
        TextView(this@FloatingBubbleService).apply {
          text = "−"
          gravity = Gravity.CENTER
          setTextColor(Color.parseColor("#E2E8F0"))
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
          typeface = Typeface.DEFAULT_BOLD
          layoutParams = FrameLayout.LayoutParams(
            (32 * density).toInt(),
            (32 * density).toInt(),
            Gravity.CENTER
          )
          background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#1E293B"))
            setStroke((1 * density).toInt(), Color.parseColor("#334155"))
          }
        }
      )
      setOnClickListener { setCollapsed(true) }
    }

    val tariffModeBtn = TextView(this).apply {
      text = "VALLE"
      gravity = Gravity.CENTER
      maxLines = 1
      minWidth = (48 * density).toInt()
      minHeight = (48 * density).toInt()
      setTextColor(Color.parseColor("#BAE6FD"))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
      typeface = Typeface.DEFAULT_BOLD
      setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
      ).apply {
        marginStart = (4 * density).toInt()
      }
      background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 12 * density
        setColor(Color.parseColor("#2638BDF8"))
        setStroke((1 * density).toInt(), Color.parseColor("#38BDF8"))
      }
      setOnClickListener {
        preferences.updateConfig { cfg ->
          val active = RideEvaluator.computeEffectiveTariff(0, cfg)
          val next = if (active.mode == TariffMode.PEAK_RAIN) TariffMode.VALLEY else TariffMode.PEAK_RAIN
          cfg.copy(
            tariffMode = next,
            autoPeakScheduleEnabled = if (next == TariffMode.VALLEY && active.isAutoPeak) {
              false
            } else {
              cfg.autoPeakScheduleEnabled
            }
          )
        }
      }
    }

    container.addView(dot)
    container.addView(textStack)
    container.addView(toggleScanBtn)
    container.addView(tariffModeBtn)
    container.addView(openBtn)
    container.addView(minimizeBtn)

    val shieldSize = (58 * density).toInt()
    val shieldRingPx = (2.5f * density).toInt().coerceAtLeast(2)
    val shieldContainer = FrameLayout(this).apply {
      visibility = View.GONE
      isClickable = true
      contentDescription = getString(R.string.bubble_expand_shield_desc)
      setPadding(shieldRingPx, shieldRingPx, shieldRingPx, shieldRingPx)
      layoutParams = FrameLayout.LayoutParams(shieldSize, shieldSize)
      background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor("#F2101823"))
        setStroke(shieldRingPx, Color.parseColor("#F59E0B"))
      }
      elevation = 10 * density
      addView(
        ImageView(this@FloatingBubbleService).apply {
          setImageResource(R.drawable.ic_anthi_driver_logo)
          scaleType = ImageView.ScaleType.CENTER_CROP
          layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
          )
          outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
              outline.setOval(0, 0, view.width, view.height)
            }
          }
          clipToOutline = true
        }
      )
    }

    rootContainer.addView(container)
    rootContainer.addView(shieldContainer)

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

    attachDragAndTapListener(container, rootContainer, params) {
      PilotRuntimeState.toggleScanner()
    }
    attachDragAndTapListener(shieldContainer, rootContainer, params) {
      setCollapsed(false)
    }

    overlayRootView = rootContainer
    bubbleView = container
    shieldView = shieldContainer
    statusDotView = dot
    titleTextView = title
    subtitleTextView = subtitle
    targetSectorBadgeView = sectorBadge
    toggleScanBtnView = toggleScanBtn
    tariffModeBtnView = tariffModeBtn
    bubbleParams = params
    isCollapsed = false
    windowManager.addView(rootContainer, params)
  }

  private fun attachDragAndTapListener(
    target: View,
    root: View,
    params: WindowManager.LayoutParams,
    onTap: () -> Unit
  ) {
    val touchSlop = (8 * resources.displayMetrics.density).toInt().coerceAtLeast(10)
    var initialX = 0
    var initialY = 0
    var initialTouchX = 0f
    var initialTouchY = 0f
    var moved = false

    target.setOnTouchListener { view, event ->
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
          if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
            moved = true
          }
          if (moved) {
            params.x = initialX + dx
            params.y = initialY + dy
            runCatching { windowManager.updateViewLayout(root, params) }
          }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (!moved) {
            view.performClick()
            onTap()
          }
          true
        }
        else -> false
      }
    }
  }

  private fun setCollapsed(collapsed: Boolean) {
    if (isCollapsed == collapsed) return
    isCollapsed = collapsed
    bubbleView?.visibility = if (collapsed) View.GONE else View.VISIBLE
    shieldView?.visibility = if (collapsed) View.VISIBLE else View.GONE
    val root = overlayRootView ?: return
    val params = bubbleParams ?: return
    runCatching { windowManager.updateViewLayout(root, params) }
    if (!collapsed) {
      root.post { clampOverlayToScreen() }
    }
  }

  private fun clampOverlayToScreen() {
    val root = overlayRootView ?: return
    val params = bubbleParams ?: return
    val metrics = resources.displayMetrics
    val margin = (8 * metrics.density).toInt()
    val width = root.width
    val height = root.height
    if (width <= 0 || height <= 0) return
    val maxX = (metrics.widthPixels - width - margin).coerceAtLeast(0)
    val maxY = (metrics.heightPixels - height - margin).coerceAtLeast(0)
    val clampedX = params.x.coerceIn(0, maxX)
    val clampedY = params.y.coerceIn(0, maxY)
    if (clampedX != params.x || clampedY != params.y) {
      params.x = clampedX
      params.y = clampedY
      runCatching { windowManager.updateViewLayout(root, params) }
    }
  }

  private fun observeState() {
    observerJob = serviceScope.launch {
      val scheduleTick = flow {
        while (true) {
          emit(Unit)
          delay(30_000L)
        }
      }
      combine(
        PilotRuntimeState.scannerActive,
        PilotRuntimeState.lockoutRemainingMs,
        PilotRuntimeState.statusHeadline,
        preferences.config,
        scheduleTick
      ) { active, lockoutMs, headline, config, _ ->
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

        val shieldDrawable = shieldView?.background as? GradientDrawable
        shieldDrawable?.setStroke((2.5f * density).toInt().coerceAtLeast(2), strokeColor)

        toggleScanBtnView?.apply {
          text = getString(if (active) R.string.bubble_pause_label else R.string.bubble_activate_label)
          setTextColor(Color.parseColor(if (active) "#FDE68A" else "#A7F3D0"))
          (background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (active) "#26F59E0B" else "#3300E676"))
            setStroke((1 * density).toInt(), Color.parseColor(if (active) "#F59E0B" else "#00E676"))
          }
        }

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

        val tariff = RideEvaluator.computeEffectiveTariff(0, config)
        val isPeak = tariff.mode == TariffMode.PEAK_RAIN
        tariffModeBtnView?.apply {
          text = when {
            isPeak && tariff.isAutoPeak -> "PICO A"
            isPeak && config.peakExtraPercent > 0 -> "PICO +${config.peakExtraPercent}%"
            isPeak -> "PICO"
            config.valleyToleranceEnabled && config.valleyToleranceCop > 0 ->
              "VALLE -$${config.valleyToleranceCop / 1000}k"
            config.valleyToleranceEnabled -> "VALLE -${config.valleyTolerancePercent}%"
            else -> "VALLE"
          }
          contentDescription = "Cambiar modo de tarifa: ${tariff.mode.label}"
          setTextColor(Color.parseColor(if (isPeak) "#FDE68A" else "#BAE6FD"))
          (background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (isPeak) "#33F5A623" else "#2638BDF8"))
            setStroke((1 * density).toInt(), Color.parseColor(if (isPeak) "#F5A623" else "#38BDF8"))
          }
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
