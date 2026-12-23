package com.example.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ActivationState
import com.example.data.OuroFirebaseManager
import com.example.data.PeakTimeSlot
import com.example.data.PilotConfig
import com.example.data.RideAnalysisRecord
import com.example.data.SimulatorInputs
import com.example.data.TariffMode
import com.example.data.VehicleMode
import com.example.engine.EvaluationDecision
import com.example.engine.RideEvaluator
import com.example.engine.ScanActionType
import com.example.engine.ScanLogEntry
import com.example.engine.SessionStats
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class CockpitTab(val label: String, val icon: ImageVector) {
  RADAR("Radar", Icons.Filled.Radar),
  FILTROS("Filtros", Icons.Filled.Tune),
  ZONAS("Zonas", Icons.Filled.LocationOff)
}

@Composable
fun RutaPilotMainShell(
  viewModel: RutaPilotViewModel,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val activationState by viewModel.activationState.collectAsStateWithLifecycle()
  val activationUiStatus by viewModel.activationUiStatus.collectAsStateWithLifecycle()
  val expiryWarningBanner by viewModel.expiryWarningBanner.collectAsStateWithLifecycle()

  if (!activationState.isActivated) {
    ActivationScreen(
      uiStatus = activationUiStatus,
      activationState = activationState,
      onSubmitCode = { code, phone -> viewModel.submitActivationCode(code, phone) },
      modifier = modifier
    )
    return
  }

  val selectedTabName by viewModel.selectedTabName.collectAsStateWithLifecycle()
  val selectedTab = remember(selectedTabName) {
    runCatching { CockpitTab.valueOf(selectedTabName) }.getOrDefault(CockpitTab.RADAR)
  }
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  BackHandler(enabled = selectedTab != CockpitTab.RADAR) {
    viewModel.selectTab(CockpitTab.RADAR.name)
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val useRail = maxWidth >= 680.dp

    Scaffold(
      snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      bottomBar = {
        if (!useRail) {
          Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavigationBar(
              containerColor = MaterialTheme.colorScheme.surface,
              tonalElevation = 0.dp
            ) {
              CockpitTab.entries.forEach { tab ->
                NavigationBarItem(
                  selected = selectedTab == tab,
                  onClick = { viewModel.selectTab(tab.name) },
                  icon = { Icon(tab.icon, contentDescription = tab.label) },
                  label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                  colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                  ),
                  modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                )
              }
            }
          }
        }
      }
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
      ) {
        if (useRail) {
          NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxHeight()
          ) {
            Spacer(Modifier.height(16.dp))
            CockpitTab.entries.forEach { tab ->
              NavigationRailItem(
                selected = selectedTab == tab,
                onClick = { viewModel.selectTab(tab.name) },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationRailItemDefaults.colors(
                  selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                  selectedTextColor = MaterialTheme.colorScheme.primary,
                  indicatorColor = MaterialTheme.colorScheme.primary,
                  unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                  unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
              )
            }
          }
        }

        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxSize(),
          contentAlignment = Alignment.TopCenter
        ) {
          Column(
            modifier = Modifier
              .widthIn(max = 760.dp)
              .fillMaxSize()
          ) {
            expiryWarningBanner?.let { warningText ->
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 14.dp, vertical = 8.dp)
                  .testTag("expiry_warning_banner")
              ) {
                Text(
                  text = warningText,
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
              }
            }

            val contentModifier = Modifier
              .weight(1f)
              .fillMaxWidth()

            when (selectedTab) {
            CockpitTab.RADAR -> RadarDashboardTab(
              viewModel = viewModel,
              activationState = activationState,
              onOpenPortal = { openWebPortal(context) },
              onOpenFilters = { viewModel.selectTab(CockpitTab.FILTROS.name) },
              modifier = contentModifier
            )
            CockpitTab.FILTROS -> FiltersConfigTab(
              viewModel = viewModel,
              onSavedFeedback = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
              },
              modifier = contentModifier
            )
            CockpitTab.ZONAS -> ZonesAndPortalTab(
              viewModel = viewModel,
              activationState = activationState,
              onOpenPortal = { openWebPortal(context) },
              modifier = contentModifier
            )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RadarDashboardTab(
  viewModel: RutaPilotViewModel,
  activationState: ActivationState,
  onOpenPortal: () -> Unit,
  onOpenFilters: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val config by viewModel.config.collectAsStateWithLifecycle()
  val scannerActive by viewModel.scannerActive.collectAsStateWithLifecycle()
  val bubbleRunning by viewModel.bubbleRunning.collectAsStateWithLifecycle()
  val lockoutMs by viewModel.lockoutRemainingMs.collectAsStateWithLifecycle()
  val statusHeadline by viewModel.statusHeadline.collectAsStateWithLifecycle()
  val stats by viewModel.stats.collectAsStateWithLifecycle()
  val logs by viewModel.logs.collectAsStateWithLifecycle()
  val simResult by viewModel.simulatorResult.collectAsStateWithLifecycle()
  val simInputs by viewModel.simulatorInputs.collectAsStateWithLifecycle()
  val analysisHistory by viewModel.analysisHistory.collectAsStateWithLifecycle()

  var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
  var hasAccessibility by remember { mutableStateOf(viewModel.isAccessibilityServiceEnabled(context)) }

  LaunchedEffect(Unit) {
    while (true) {
      hasOverlay = Settings.canDrawOverlays(context)
      hasAccessibility = viewModel.isAccessibilityServiceEnabled(context)
      delay(1200L)
    }
  }

  val notifPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
    onResult = {
      if (Settings.canDrawOverlays(context)) {
        viewModel.toggleBubble(context)
      }
    }
  )

  LazyColumn(
    modifier = modifier.padding(horizontal = 16.dp),
    contentPadding = PaddingValues(top = 14.dp, bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      val appName = stringResource(R.string.app_name)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Image(
          painter = painterResource(id = R.drawable.ic_anthi_driver_logo),
          contentDescription = "$appName logo",
          contentScale = ContentScale.Fit,
          modifier = Modifier
            .size(54.dp)
            .clip(RoundedCornerShape(14.dp))
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = appName.uppercase(),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.4.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text = "Copiloto manos libres para conductores · ${config.vehicleMode.label} · Mín $${config.valorMinimoKm}/km",
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
        }
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
          shape = RoundedCornerShape(999.dp)
        ) {
          Text(
            text = activationState.activationCode,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
          )
        }
      }
    }

    // Compact live status strip matching the visual reference
    item {
      val appName = stringResource(R.string.app_name)
      val isLive = scannerActive && bubbleRunning && lockoutMs <= 0L
      val pillAccent = when {
        lockoutMs > 0L -> MaterialTheme.colorScheme.error
        isLive -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
      }
      val pillContainer = when {
        lockoutMs > 0L -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        isLive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
      }
      val pillStateLabel = when {
        lockoutMs > 0L -> "BLOQUEADO"
        isLive -> "ACTIVO"
        else -> "PAUSADO"
      }
      Surface(
        color = pillContainer,
        border = BorderStroke(1.dp, pillAccent.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            modifier = Modifier
              .size(12.dp)
              .clip(CircleShape)
              .background(pillAccent)
          )
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "$appName · $pillStateLabel (${config.vehicleMode.label})",
              style = MaterialTheme.typography.titleMedium,
              fontSize = 14.sp,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = "$statusHeadline · $${config.valorMinimoKm}/km",
              style = MaterialTheme.typography.bodyMedium,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
          IconButton(onClick = onOpenFilters) {
            Icon(
              imageVector = Icons.Filled.Settings,
              contentDescription = "Abrir filtros",
              tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    }

    // Lockout alert banner when NO DISPONIBLE triggers 30,000 ms pause
    item {
      AnimatedVisibility(visible = lockoutMs > 0L) {
        val secs = ((lockoutMs + 999L) / 1000L)
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
          shape = RoundedCornerShape(18.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = Icons.Filled.Warning,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.width(12.dp))
            Column {
              Text(
                text = "NO DISPONIBLE · Pausa automática (${secs}s)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
              )
              Text(
                text = "Bloqueo anti-rebote de 30000 ms activo antes de reanudar.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
              )
            }
          }
        }
      }
    }

    // Hands-free control & floating bubble card
    item {
      Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(
                modifier = Modifier
                  .size(12.dp)
                  .clip(CircleShape)
                  .background(
                    when {
                      lockoutMs > 0L -> MaterialTheme.colorScheme.error
                      scannerActive && bubbleRunning -> MaterialTheme.colorScheme.primary
                      else -> MaterialTheme.colorScheme.secondary
                    }
                  )
              )
              Spacer(Modifier.width(10.dp))
              Column {
                Text(
                  text = statusHeadline,
                  style = MaterialTheme.typography.titleLarge
                )
                Text(
                  text = if (bubbleRunning) "Burbuja flotante activa" else "Burbuja flotante detenida",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            PermissionChip(
              label = if (hasOverlay) "Burbuja OK" else "Dar Permiso",
              granted = hasOverlay,
              icon = Icons.Filled.Layers,
              onClick = {
                if (!hasOverlay) {
                  val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                  )
                  context.startActivity(intent)
                }
              },
              modifier = Modifier.weight(1f)
            )
            PermissionChip(
              label = if (hasAccessibility) "Accesibilidad OK" else "Activar Lector",
              granted = hasAccessibility,
              icon = Icons.Filled.AccessibilityNew,
              onClick = {
                if (!hasAccessibility) {
                  context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
              },
              modifier = Modifier.weight(1f)
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Button(
              onClick = {
                if (!hasOverlay) {
                  context.startActivity(
                    Intent(
                      Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                      Uri.parse("package:${context.packageName}")
                    )
                  )
                } else if (!bubbleRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                  notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                  viewModel.toggleBubble(context)
                }
              },
              shape = RoundedCornerShape(12.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = if (bubbleRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                contentColor = if (bubbleRunning) Color.White else MaterialTheme.colorScheme.onPrimary
              ),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("toggle_bubble_button")
            ) {
              Icon(
                imageVector = if (bubbleRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
              )
              Spacer(Modifier.width(6.dp))
              Text(
                text = if (bubbleRunning) "Cerrar Burbuja" else "Abrir Burbuja",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }

            OutlinedButton(
              onClick = { viewModel.toggleScanner() },
              enabled = bubbleRunning,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(
                1.5.dp,
                when {
                  !bubbleRunning -> MaterialTheme.colorScheme.outlineVariant
                  scannerActive -> MaterialTheme.colorScheme.secondary
                  else -> MaterialTheme.colorScheme.primary
                }
              ),
              colors = ButtonDefaults.outlinedButtonColors(
                containerColor = when {
                  !bubbleRunning -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                  scannerActive -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                  else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                },
                contentColor = when {
                  scannerActive -> MaterialTheme.colorScheme.secondary
                  else -> MaterialTheme.colorScheme.onSurface
                },
                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
              ),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("toggle_scanner_button")
            ) {
              Text(
                text = if (scannerActive) "Pausar Escaneo" else "Iniciar Escaneo",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
          }
        }
      }
    }

    // Session telemetry summary
    item {
      StatsGrid(stats = stats)
    }

    // Web Portal access card (enabled upon activation)
    item {
      Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Portal Web ANTHI",
              style = MaterialTheme.typography.titleMedium
            )
            Text(
              text = "Habilitado",
              style = MaterialTheme.typography.bodyMedium,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
              text = OuroFirebaseManager.PORTAL_URL,
              style = MaterialTheme.typography.bodyMedium,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.tertiary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
          Button(
            onClick = onOpenPortal,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier
              .height(48.dp)
              .testTag("open_portal_button")
          ) {
            Text("Abrir", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(6.dp))
            Icon(
              imageVector = Icons.AutoMirrored.Filled.OpenInNew,
              contentDescription = "Abrir portal web",
              modifier = Modifier.size(16.dp)
            )
          }
        }
      }
    }

    // Interactive Meter & Rate Simulator Card
    item {
      RideCalculatorCard(
        inputs = simInputs,
        onUpdateInputs = { transform -> viewModel.updateSimulatorInputs(transform) },
        simResult = simResult,
        onEvaluate = { p, t, f, r, tr, z, stops, note, pkg ->
          viewModel.evaluateSampleOffer(p, t, f, r, tr, z, stops, note, pkg)
        }
      )
    }

    // Live scan log grouped cleanly
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Actividad reciente",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 2.dp)
        )
        Card(
          shape = RoundedCornerShape(16.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
          if (logs.isEmpty()) {
            Text(
              text = "Sin eventos aún. Abre la burbuja flotante e inicia el escaneo sobre inDriver para ver lecturas, descartes y contraofertas en tiempo real.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp)
            )
          } else {
            Column {
              logs.forEachIndexed { index, entry ->
                LogEntryRow(entry)
                if (index < logs.lastIndex) {
                  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                }
              }
            }
          }
        }
      }
    }

    if (analysisHistory.isNotEmpty()) {
      item {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "Historial guardado (${analysisHistory.size})",
            style = MaterialTheme.typography.titleMedium
          )
          TextButton(onClick = { viewModel.clearAnalysisHistory() }) {
            Text("Limpiar")
          }
        }
      }

      items(analysisHistory.take(15), key = { it.id }) { record ->
        AnalysisRecordRow(record)
      }
    }
  }
}

@Composable
private fun PermissionChip(
  label: String,
  granted: Boolean,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    border = BorderStroke(
      1.dp,
      if (granted) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
      } else {
        MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
      }
    ),
    color = if (granted) {
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)
    } else {
      MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
    },
    modifier = modifier.height(48.dp)
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center
    ) {
      Icon(
        imageVector = if (granted) Icons.Filled.CheckCircle else icon,
        contentDescription = label,
        tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
        modifier = Modifier.size(16.dp)
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
private fun StatsGrid(stats: SessionStats) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Max),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    StatBox("Escaneos", stats.scanned.toString(), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f).fillMaxHeight())
    StatBox("Aceptados", stats.accepted.toString(), MaterialTheme.colorScheme.primary, Modifier.weight(1f).fillMaxHeight())
    StatBox("Contraofertas", stats.counterOffered.toString(), MaterialTheme.colorScheme.secondary, Modifier.weight(1f).fillMaxHeight())
    StatBox("Descartados", stats.rejected.toString(), MaterialTheme.colorScheme.error, Modifier.weight(1f).fillMaxHeight())
  }
}

@Composable
private fun StatBox(
  label: String,
  value: String,
  accent: Color,
  modifier: Modifier = Modifier
) {
  Card(
    modifier = modifier.heightIn(min = 76.dp),
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 6.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center
    ) {
      Text(
        text = value,
        style = MaterialTheme.typography.titleLarge,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        color = accent,
        maxLines = 1
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
private fun RideCalculatorCard(
  inputs: SimulatorInputs,
  onUpdateInputs: ((SimulatorInputs) -> SimulatorInputs) -> Unit,
  simResult: SimulatorResultUi?,
  onEvaluate: (String, String, String, String, String, String, Boolean, Boolean, Boolean) -> Unit
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Icon(
            imageVector = Icons.Filled.Calculate,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary
          )
          Spacer(Modifier.width(10.dp))
          Text(
            text = "Probador en metros y $/km",
            style = MaterialTheme.typography.titleMedium,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(
          onClick = { onUpdateInputs { it.copy(expanded = !it.expanded) } },
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            contentColor = MaterialTheme.colorScheme.onSurface
          ),
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
          modifier = Modifier.height(40.dp)
        ) {
          Text(
            text = if (inputs.expanded) "Ocultar" else "Probar regla",
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
          )
        }
      }

      AnimatedVisibility(visible = inputs.expanded) {
        Column(
          modifier = Modifier.padding(top = 10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = inputs.pickupKm,
              onValueChange = { v -> onUpdateInputs { it.copy(pickupKm = v) } },
              label = { Text("Recogida (km)") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = inputs.tripKm,
              onValueChange = { v -> onUpdateInputs { it.copy(tripKm = v) } },
              label = { Text("Trayecto (km)") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = inputs.fare,
              onValueChange = { v -> onUpdateInputs { it.copy(fare = v) } },
              label = { Text("Tarifa ($)") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = inputs.rating,
              onValueChange = { v -> onUpdateInputs { it.copy(rating = v) } },
              label = { Text("Calif.") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = inputs.trips,
              onValueChange = { v -> onUpdateInputs { it.copy(trips = v) } },
              label = { Text("Viajes") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = inputs.zoneText,
              onValueChange = { v -> onUpdateInputs { it.copy(zoneText = v) } },
              label = { Text("Zona") },
              singleLine = true,
              modifier = Modifier.weight(1.3f)
            )
          }

          @OptIn(ExperimentalLayoutApi::class)
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            FilterChip(
              selected = inputs.hasStops,
              onClick = { onUpdateInputs { it.copy(hasStops = !it.hasStops) } },
              shape = RoundedCornerShape(10.dp),
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.primary
              ),
              label = { Text("Con paradas") }
            )
            FilterChip(
              selected = inputs.hasNote,
              onClick = { onUpdateInputs { it.copy(hasNote = !it.hasNote) } },
              shape = RoundedCornerShape(10.dp),
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.primary
              ),
              label = { Text("Con nota") }
            )
            FilterChip(
              selected = inputs.isPackage,
              onClick = { onUpdateInputs { it.copy(isPackage = !it.isPackage) } },
              shape = RoundedCornerShape(10.dp),
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.primary
              ),
              label = { Text("Envío") }
            )
          }

          Button(
            onClick = {
              onEvaluate(
                inputs.pickupKm,
                inputs.tripKm,
                inputs.fare,
                inputs.rating,
                inputs.trips,
                inputs.zoneText,
                inputs.hasStops,
                inputs.hasNote,
                inputs.isPackage
              )
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp)
          ) {
            Text("Calcular metros totales y evaluar", style = MaterialTheme.typography.labelLarge)
          }

          simResult?.let { res ->
            val d = res.decision
            val m = d.metrics
            val badgeColor = when (d) {
              is EvaluationDecision.AcceptQuickClick -> MaterialTheme.colorScheme.primaryContainer
              is EvaluationDecision.CounterOffer -> MaterialTheme.colorScheme.secondaryContainer
              is EvaluationDecision.Reject -> MaterialTheme.colorScheme.errorContainer
            }
            Surface(
              color = badgeColor,
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.fillMaxWidth()
            ) {
              Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Text(
                  text = "${m.pickupMeters} m + ${m.tripMeters} m = ${m.totalMeters} m · ${m.valuePerKm.roundToInt()} $/km",
                  style = MaterialTheme.typography.labelSmall
                )
                val verdictText = when (d) {
                  is EvaluationDecision.AcceptQuickClick -> "ACCIÓN: CLIC RÁPIDO ACEPTAR (${d.reason})"
                  is EvaluationDecision.CounterOffer -> "ACCIÓN: CONTRAOFERTA $${d.targetFare} (${d.reason})"
                  is EvaluationDecision.Reject -> "ACCIÓN: DESCARTAR (${d.reason})"
                }
                Text(
                  text = verdictText,
                  style = MaterialTheme.typography.titleMedium
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LogEntryRow(entry: ScanLogEntry) {
  val accent = when (entry.actionType) {
    ScanActionType.ACCEPTED, ScanActionType.RESUMED -> MaterialTheme.colorScheme.primary
    ScanActionType.COUNTEROFFER -> MaterialTheme.colorScheme.secondary
    ScanActionType.REJECTED, ScanActionType.LOCKOUT -> MaterialTheme.colorScheme.error
    ScanActionType.INFO -> MaterialTheme.colorScheme.tertiary
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Box(
      modifier = Modifier
        .size(9.dp)
        .clip(CircleShape)
        .background(accent)
    )
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = entry.title,
        style = MaterialTheme.typography.titleMedium,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = entry.detail,
        style = MaterialTheme.typography.bodyMedium,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    Spacer(Modifier.width(8.dp))
    Text(
      text = entry.timestampText,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant
    )
  }
}

@Composable
private fun AnalysisRecordRow(record: RideAnalysisRecord) {
  val accent = when (record.decision) {
    "ACEPTADO" -> MaterialTheme.colorScheme.primary
    "CONTRAOFERTADO" -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.error
  }
  val timeText = remember(record.timestampMillis) {
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(record.timestampMillis))
  }
  val targetPart = if (record.targetFare != null) " → $${record.targetFare}" else ""
  Card(
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier = Modifier
          .size(10.dp)
          .clip(CircleShape)
          .background(accent)
      )
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "${record.decision} · $${record.initialFare}$targetPart (${record.valuePerKm} $/km)",
          style = MaterialTheme.typography.titleMedium
        )
        Text(
          text = "Rec ${record.pickupMeters}m + Tray ${record.tripMeters}m · ${record.detail}",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
      Spacer(Modifier.width(8.dp))
      Text(
        text = timeText,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
  }
}

@Composable
private fun FiltersConfigTab(
  viewModel: RutaPilotViewModel,
  onSavedFeedback: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val config by viewModel.config.collectAsStateWithLifecycle()

  var recogidaText by remember(config.recogidaMaximaM) { mutableStateOf(config.recogidaMaximaM.toString()) }
  var trayectoText by remember(config.trayectoMaximoM) { mutableStateOf(config.trayectoMaximoM.toString()) }
  var valorKmText by remember(config.valorMinimoKm) { mutableStateOf(config.valorMinimoKm.toString()) }
  var califText by remember(config.calificacionMinima) { mutableStateOf(config.calificacionMinima.toString()) }
  var viajesText by remember(config.minimoViajesPasajero) { mutableStateOf(config.minimoViajesPasajero.toString()) }
  var aeropuertoText by remember(config.tarifaEspecialAeropuerto) {
    mutableStateOf(config.tarifaEspecialAeropuerto.toString())
  }
  var piedecuestaText by remember(config.minFarePiedecuestaBga) {
    mutableStateOf(config.minFarePiedecuestaBga.toString())
  }
  var gironText by remember(config.minFareGiron) {
    mutableStateOf(config.minFareGiron.toString())
  }
  var airportNormalText by remember(config.airportMinFareNormal) {
    mutableStateOf(config.airportMinFareNormal.toString())
  }
  var airportDestText by remember(config.airportMinFareDestination) {
    mutableStateOf(config.airportMinFareDestination.toString())
  }
  var multipleStopsMinText by remember(config.minFareMultipleStops) {
    mutableStateOf(config.minFareMultipleStops.toString())
  }

  Column(
    modifier = modifier
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    val appName = stringResource(R.string.app_name)
    Text(
      text = "Configuración · $appName",
      style = MaterialTheme.typography.headlineMedium
    )

    // Vehicle Mode: Carro / Moto
    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text("Tipo de vehículo", style = MaterialTheme.typography.titleMedium)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          VehicleMode.entries.forEachIndexed { index, mode ->
            SegmentedButton(
              selected = config.vehicleMode == mode,
              onClick = { viewModel.setVehicleMode(mode) },
              shape = SegmentedButtonDefaults.itemShape(
                index = index,
                count = VehicleMode.entries.size,
                baseShape = RoundedCornerShape(12.dp)
              ),
              colors = SegmentedButtonDefaults.colors(
                activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                activeContentColor = MaterialTheme.colorScheme.primary,
                activeBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                inactiveContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant
              ),
              icon = {
                Icon(
                  imageVector = if (mode == VehicleMode.CARRO) Icons.Filled.DirectionsCar else Icons.Filled.TwoWheeler,
                  contentDescription = mode.label
                )
              },
              modifier = Modifier.testTag("vehicle_${mode.name.lowercase()}_button")
            ) {
              Text(mode.label, style = MaterialTheme.typography.labelLarge)
            }
          }
        }
      }
    }

    TariffModeCard(
      config = config,
      onSelectMode = { viewModel.setTariffMode(it) },
      onSelectPeakExtra = { viewModel.setPeakExtraPercent(it) },
      onToggleValleyTolerance = { viewModel.toggleValleyTolerance(it) },
      onSelectValleyTolerance = { viewModel.setValleyTolerancePercent(it) },
      onSelectValleyToleranceCop = { viewModel.setValleyToleranceCop(it) },
      onToggleAutoSchedule = { viewModel.toggleAutoPeakSchedule(it) },
      onUpdateSlot = { id, transform -> viewModel.updatePeakSlot(id, transform) }
    )

    // Numeric limits stored in SharedPreferences
    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text("Límites en metros y tarifas", style = MaterialTheme.typography.titleMedium)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          NumericField(
            value = recogidaText,
            onValueChange = { recogidaText = it },
            label = "Recogida máx (m)",
            modifier = Modifier.weight(1f)
          )
          NumericField(
            value = trayectoText,
            onValueChange = { trayectoText = it },
            label = "Trayecto máx (m)",
            modifier = Modifier.weight(1f)
          )
        }

        NumericField(
          value = valorKmText,
          onValueChange = { valorKmText = it },
          label = "Mínimo $/km",
          modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          NumericField(
            value = califText,
            onValueChange = { califText = it },
            label = "Calificación mín",
            isDecimal = true,
            modifier = Modifier.weight(1f)
          )
          NumericField(
            value = viajesText,
            onValueChange = { viajesText = it },
            label = "Viajes pasajero mín",
            modifier = Modifier.weight(1f)
          )
        }

        NumericField(
          value = aeropuertoText,
          onValueChange = { aeropuertoText = it },
          label = "Tarifa especial aeropuerto / alto valor ($)",
          modifier = Modifier.fillMaxWidth()
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
        Text("Mínimos por corredor / aeropuerto ($)", style = MaterialTheme.typography.titleSmall)
        Text(
          text = "No acepta ni oferta por debajo. 'A destino' aplica al activar rumbo fijo (0 desactiva).",
          style = MaterialTheme.typography.bodyMedium,
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          NumericField(
            value = piedecuestaText,
            onValueChange = { piedecuestaText = it },
            label = "Piedecuesta ↔ BGA",
            modifier = Modifier
              .weight(1f)
              .testTag("min_fare_piedecuesta_input")
          )
          NumericField(
            value = gironText,
            onValueChange = { gironText = it },
            label = "Girón (corredor)",
            modifier = Modifier
              .weight(1f)
              .testTag("min_fare_giron_input")
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          NumericField(
            value = airportNormalText,
            onValueChange = { airportNormalText = it },
            label = "Aeropuerto normal",
            modifier = Modifier
              .weight(1f)
              .testTag("min_fare_airport_normal_input")
          )
          NumericField(
            value = airportDestText,
            onValueChange = { airportDestText = it },
            label = "Aeropuerto a destino",
            modifier = Modifier
              .weight(1f)
              .testTag("min_fare_airport_dest_input")
          )
        }

        NumericField(
          value = multipleStopsMinText,
          onValueChange = { multipleStopsMinText = it },
          label = stringResource(R.string.min_fare_multiple_stops_label),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("min_fare_multiple_stops_input")
        )

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Button(
            onClick = {
              viewModel.saveNumericParams(
                recogidaMaximaM = recogidaText.toIntOrNull() ?: config.recogidaMaximaM,
                trayectoMaximoM = trayectoText.toIntOrNull() ?: config.trayectoMaximoM,
                valorMinimoKm = valorKmText.toIntOrNull() ?: config.valorMinimoKm,
                calificacionMinima = califText.replace(',', '.').toDoubleOrNull() ?: config.calificacionMinima,
                minimoViajes = viajesText.toIntOrNull() ?: config.minimoViajesPasajero,
                tarifaEspecialAeropuerto = aeropuertoText.toIntOrNull() ?: config.tarifaEspecialAeropuerto,
                minFarePiedecuestaBga = piedecuestaText.toIntOrNull() ?: config.minFarePiedecuestaBga,
                minFareGiron = gironText.toIntOrNull() ?: config.minFareGiron,
                airportMinFareNormal = airportNormalText.toIntOrNull() ?: config.airportMinFareNormal,
                airportMinFareDestination = airportDestText.toIntOrNull() ?: config.airportMinFareDestination,
                minFareMultipleStops = multipleStopsMinText.toIntOrNull() ?: config.minFareMultipleStops
              )
              onSavedFeedback("Parámetros guardados en SharedPreferences")
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .weight(1f)
              .height(50.dp)
              .testTag("save_params_button")
          ) {
            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Guardar", style = MaterialTheme.typography.labelLarge)
          }

          OutlinedButton(
            onClick = {
              viewModel.resetFilterDefaults()
              onSavedFeedback("Valores iniciales restaurados")
            },
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.height(50.dp)
          ) {
            Icon(Icons.Filled.RestartAlt, contentDescription = "Restaurar", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Base", style = MaterialTheme.typography.labelLarge)
          }
        }
      }
    }

    // ON/OFF switches
    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Interruptores de filtro y voz", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))

        SwitchRow(
          title = "Excluir viajes con paradas",
          subtitle = stringResource(R.string.exclude_stops_subtitle),
          checked = config.excluirParadas,
          onCheckedChange = { viewModel.toggleExcluirParadas(it) },
          testTag = "switch_excluir_paradas"
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        SwitchRow(
          title = "Excluir viajes con descripción / nota",
          subtitle = "Salta ofertas donde el pasajero agregó comentarios",
          checked = config.excluirNota,
          onCheckedChange = { viewModel.toggleExcluirNota(it) },
          testTag = "switch_excluir_nota"
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        SwitchRow(
          title = "Solo transporte de personas",
          subtitle = "Excluye envíos, paquetes, encomiendas y mensajería",
          checked = config.soloPersonas,
          onCheckedChange = { viewModel.toggleSoloPersonas(it) },
          testTag = "switch_solo_personas"
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        SwitchRow(
          title = "Avisos de voz en español (TTS)",
          subtitle = "Anuncia aceptaciones y contraofertas solo tras confirmar en pantalla",
          checked = config.vozTtsActiva,
          onCheckedChange = { viewModel.toggleVozTts(it) },
          icon = Icons.Filled.RecordVoiceOver,
          testTag = "switch_voz_tts"
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TariffModeCard(
  config: PilotConfig,
  onSelectMode: (TariffMode) -> Unit,
  onSelectPeakExtra: (Int) -> Unit,
  onToggleValleyTolerance: (Boolean) -> Unit,
  onSelectValleyTolerance: (Int) -> Unit,
  onSelectValleyToleranceCop: (Int) -> Unit,
  onToggleAutoSchedule: (Boolean) -> Unit,
  onUpdateSlot: (String, (PeakTimeSlot) -> PeakTimeSlot) -> Unit
) {
  val context = LocalContext.current
  var minuteOfDay by remember { mutableStateOf(RideEvaluator.currentMinuteOfDay()) }
  LaunchedEffect(config.autoPeakScheduleEnabled) {
    while (config.autoPeakScheduleEnabled) {
      minuteOfDay = RideEvaluator.currentMinuteOfDay()
      delay(30_000L)
    }
    minuteOfDay = RideEvaluator.currentMinuteOfDay()
  }

  val activeTariff = remember(config, minuteOfDay) {
    RideEvaluator.computeEffectiveTariff(0, config, minuteOfDay)
  }
  val isPeakActive = activeTariff.mode == TariffMode.PEAK_RAIN
  val badgeAccent = if (isPeakActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
  val badgeBg = if (isPeakActive) {
    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
  } else {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
  }
  val badgeLabel = when {
    isPeakActive && activeTariff.isAutoPeak -> "PICO · AUTO"
    isPeakActive && config.peakExtraPercent > 0 -> "PICO · +${config.peakExtraPercent}%"
    isPeakActive -> "PICO · 100%"
    config.valleyToleranceEnabled && config.valleyToleranceCop > 0 -> "VALLE · -$${config.valleyToleranceCop}"
    config.valleyToleranceEnabled -> "VALLE · -${config.valleyTolerancePercent}%"
    else -> "VALLE · 100%"
  }

  Card(
    shape = RoundedCornerShape(18.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Modo de tarifa",
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1f)
        )
        Surface(
          color = badgeBg,
          border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.55f)),
          shape = RoundedCornerShape(999.dp)
        ) {
          Text(
            text = badgeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = badgeAccent,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
          )
        }
      }

      Text(
        text = "Piso base: ≤1.5 km usa km destino; >1.5 km suma recogida + destino × $${config.valorMinimoKm}.",
        style = MaterialTheme.typography.bodyMedium,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )

      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        TariffMode.entries.forEachIndexed { index, mode ->
          val selected = config.tariffMode == mode
          val modeAccent = if (mode == TariffMode.PEAK_RAIN) {
            MaterialTheme.colorScheme.secondary
          } else {
            MaterialTheme.colorScheme.primary
          }
          val modeContainer = if (mode == TariffMode.PEAK_RAIN) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.primaryContainer
          }
          SegmentedButton(
            selected = selected,
            onClick = { onSelectMode(mode) },
            shape = SegmentedButtonDefaults.itemShape(
              index = index,
              count = TariffMode.entries.size,
              baseShape = RoundedCornerShape(12.dp)
            ),
            colors = SegmentedButtonDefaults.colors(
              activeContainerColor = modeContainer,
              activeContentColor = modeAccent,
              activeBorderColor = modeAccent.copy(alpha = 0.55f),
              inactiveContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
              inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
              inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant
            ),
            icon = {
              Icon(
                imageVector = if (mode == TariffMode.PEAK_RAIN) Icons.Filled.Bolt else Icons.Filled.WbSunny,
                contentDescription = mode.label
              )
            },
            modifier = Modifier.testTag("tariff_mode_${mode.name.lowercase()}_button")
          ) {
            Text(
              text = mode.label,
              style = MaterialTheme.typography.labelLarge,
              fontSize = 13.sp,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
      }

      if (activeTariff.isAutoPeak && activeTariff.activeSlotLabel != null) {
        Text(
          text = "Franja ${activeTariff.activeSlotLabel} activa: rige Pico / Lluvia estricto automáticamente.",
          style = MaterialTheme.typography.bodyMedium,
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.secondary
        )
      }

      AnimatedVisibility(visible = config.tariffMode == TariffMode.PEAK_RAIN || activeTariff.isAutoPeak) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "Estricto 100% + extra opcional sobre piso (busca el tope máximo permitido):",
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            listOf(0, 5, 10, 15, 20, 30).forEach { pct ->
              FilterChip(
                selected = config.peakExtraPercent == pct,
                onClick = { onSelectPeakExtra(pct) },
                shape = RoundedCornerShape(10.dp),
                colors = FilterChipDefaults.filterChipColors(
                  selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                  selectedLabelColor = MaterialTheme.colorScheme.secondary
                ),
                label = { Text(if (pct == 0) "100%" else "+$pct%") },
                modifier = Modifier.testTag("peak_extra_${pct}_chip")
              )
            }
          }
        }
      }

      AnimatedVisibility(visible = config.tariffMode == TariffMode.VALLEY) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          SwitchRow(
            title = "Tolerancia flexible en valle",
            subtitle = when {
              config.valleyToleranceEnabled && config.valleyToleranceCop > 0 ->
                "Permite hasta -$${config.valleyToleranceCop} bajo piso mínimo"
              config.valleyToleranceEnabled ->
                "Permite hasta -${config.valleyTolerancePercent}% bajo piso mínimo"
              else ->
                "Desactivada: rige el 100% estricto"
            },
            checked = config.valleyToleranceEnabled,
            onCheckedChange = onToggleValleyTolerance,
            testTag = "switch_valley_tolerance"
          )
          AnimatedVisibility(visible = config.valleyToleranceEnabled) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              listOf(5, 10, 15, 20, 25).forEach { pct ->
                FilterChip(
                  selected = config.valleyToleranceCop == 0 && config.valleyTolerancePercent == pct,
                  onClick = { onSelectValleyTolerance(pct) },
                  shape = RoundedCornerShape(10.dp),
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.primary
                  ),
                  label = { Text("-$pct%") },
                  modifier = Modifier.testTag("valley_tol_${pct}_chip")
                )
              }
              listOf(1000, 2000, 3000).forEach { cop ->
                FilterChip(
                  selected = config.valleyToleranceCop == cop,
                  onClick = { onSelectValleyToleranceCop(cop) },
                  shape = RoundedCornerShape(10.dp),
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.primary
                  ),
                  label = { Text("-$${cop / 1000}.000") },
                  modifier = Modifier.testTag("valley_tol_cop_${cop}_chip")
                )
              }
            }
          }
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

      SwitchRow(
        title = "Franjas pico automáticas",
        subtitle = "Activa Pico / Lluvia estricto en los horarios configurados",
        checked = config.autoPeakScheduleEnabled,
        onCheckedChange = onToggleAutoSchedule,
        icon = Icons.Filled.Schedule,
        testTag = "switch_auto_peak_schedule"
      )

      AnimatedVisibility(visible = config.autoPeakScheduleEnabled) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          config.peakSlots.forEach { slot ->
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth()
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Text(
                    text = slot.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (slot.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                  )
                  Switch(
                    checked = slot.enabled,
                    onCheckedChange = { checked -> onUpdateSlot(slot.id) { it.copy(enabled = checked) } },
                    modifier = Modifier.testTag("peak_slot_${slot.id}_switch")
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  OutlinedButton(
                    onClick = {
                      TimePickerDialog(
                        context,
                        { _, h, m -> onUpdateSlot(slot.id) { it.copy(startHour = h, startMinute = m) } },
                        slot.startHour,
                        slot.startMinute,
                        true
                      ).show()
                    },
                    enabled = slot.enabled,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                      .weight(1f)
                      .heightIn(min = 48.dp)
                      .testTag("peak_slot_${slot.id}_start")
                  ) {
                    Text(slot.formatStart(), style = MaterialTheme.typography.labelLarge)
                  }
                  Text("a", color = MaterialTheme.colorScheme.onSurfaceVariant)
                  OutlinedButton(
                    onClick = {
                      TimePickerDialog(
                        context,
                        { _, h, m -> onUpdateSlot(slot.id) { it.copy(endHour = h, endMinute = m) } },
                        slot.endHour,
                        slot.endMinute,
                        true
                      ).show()
                    },
                    enabled = slot.enabled,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                      .weight(1f)
                      .heightIn(min = 48.dp)
                      .testTag("peak_slot_${slot.id}_end")
                  ) {
                    Text(slot.formatEnd(), style = MaterialTheme.typography.labelLarge)
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun NumericField(
  value: String,
  onValueChange: (String) -> Unit,
  label: String,
  isDecimal: Boolean = false,
  modifier: Modifier = Modifier
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    singleLine = true,
    shape = RoundedCornerShape(12.dp),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = MaterialTheme.colorScheme.primary,
      unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
    ),
    keyboardOptions = KeyboardOptions(
      keyboardType = if (isDecimal) KeyboardType.Decimal else KeyboardType.Number
    ),
    modifier = modifier
  )
}

@Composable
private fun SwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  icon: ImageVector? = null,
  testTag: String
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.titleMedium)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(testTag)
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZonesAndPortalTab(
  viewModel: RutaPilotViewModel,
  activationState: ActivationState,
  onOpenPortal: () -> Unit,
  modifier: Modifier = Modifier
) {
  val config by viewModel.config.collectAsStateWithLifecycle()
  var zoneInput by rememberSaveable { mutableStateOf("") }
  var sectorInput by remember(config.targetSector) { mutableStateOf(config.targetSector) }
  var priorityInput by rememberSaveable { mutableStateOf("") }
  var priorityPickupText by remember(config.priorityMaxPickupM) { mutableStateOf(config.priorityMaxPickupM.toString()) }
  var priorityFloorText by remember(config.priorityMinFare) { mutableStateOf(config.priorityMinFare.toString()) }
  var priorityDirectText by remember(config.priorityDirectAcceptMin) { mutableStateOf(config.priorityDirectAcceptMin.toString()) }

  Column(
    modifier = modifier
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    val appName = stringResource(R.string.app_name)
    Text(
      text = "Zonas · $appName",
      style = MaterialTheme.typography.headlineMedium
    )

    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text("Destino fijo / rumbo (opcional)", style = MaterialTheme.typography.titleMedium)
        Text(
          text = if (config.targetSector.isBlank()) {
            "Sin destino fijo: escanea cualquier viaje con reglas estándar."
          } else {
            "Rumbo activo: ${config.targetSector} · Solo procesa este destino (recogida hasta 4 km)."
          },
          style = MaterialTheme.typography.bodyMedium,
          color = if (config.targetSector.isBlank()) {
            MaterialTheme.colorScheme.onSurfaceVariant
          } else {
            MaterialTheme.colorScheme.primary
          }
        )
        OutlinedTextField(
          value = sectorInput,
          onValueChange = { sectorInput = it },
          label = { Text("Ej: Girón, Floridablanca, Piedecuesta, Cacique") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("target_sector_input")
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Button(
            onClick = { viewModel.setTargetSector(sectorInput) },
            enabled = sectorInput.isNotBlank(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
              disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
              disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier
              .weight(1f)
              .height(48.dp)
              .testTag("save_target_sector_button")
          ) {
            Text(
              text = if (config.targetSector.equals(sectorInput.trim(), ignoreCase = true) && config.targetSector.isNotBlank()) {
                "Destino activo"
              } else {
                "Guardar y activar"
              },
              style = MaterialTheme.typography.labelLarge
            )
          }
          if (config.targetSector.isNotBlank() || sectorInput.isNotBlank()) {
            OutlinedButton(
              onClick = {
                sectorInput = ""
                viewModel.setTargetSector("")
              },
              shape = RoundedCornerShape(14.dp),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
              modifier = Modifier
                .height(48.dp)
                .testTag("clear_target_sector_button")
            ) {
              Text("Quitar", style = MaterialTheme.typography.labelLarge)
            }
          }
        }
      }
    }

    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Text(
          text = "Si el punto de recogida o destino contiene alguna zona de esta lista, $appName descartará la oferta de inmediato.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = zoneInput,
            onValueChange = { zoneInput = it },
            label = { Text("Barrio, sector o municipio") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = MaterialTheme.colorScheme.primary,
              unfocusedBorderColor = MaterialTheme.colorScheme.outline
            ),
            modifier = Modifier
              .weight(1f)
              .testTag("add_zone_input")
          )
          Button(
            onClick = {
              viewModel.addBlockedZone(zoneInput)
              zoneInput = ""
            },
            enabled = zoneInput.isNotBlank(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
              disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
              disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = Modifier
              .padding(top = 6.dp)
              .height(54.dp)
              .testTag("add_zone_button")
          ) {
            Icon(Icons.Filled.AddLocationAlt, contentDescription = "Agregar zona", modifier = Modifier.size(20.dp))
          }
        }

        if (config.blockedZones.isEmpty()) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
          ) {
            Text(
              text = "No tienes zonas bloqueadas configuradas.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(14.dp)
            )
          }
        } else {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            config.blockedZones.sorted().forEach { zone ->
              AssistChip(
                onClick = { viewModel.removeBlockedZone(zone) },
                shape = RoundedCornerShape(10.dp),
                colors = AssistChipDefaults.assistChipColors(
                  containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                label = { Text(zone) },
                trailingIcon = {
                  Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Eliminar $zone",
                    modifier = Modifier.size(18.dp)
                  )
                }
              )
            }
          }
        }
      }
    }

    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text(stringResource(R.string.priority_zone_title), style = MaterialTheme.typography.titleMedium)
        Text(
          text = stringResource(R.string.priority_zone_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = priorityInput,
            onValueChange = { priorityInput = it },
            label = { Text(stringResource(R.string.priority_zone_input_label)) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = MaterialTheme.colorScheme.primary,
              unfocusedBorderColor = MaterialTheme.colorScheme.outline
            ),
            modifier = Modifier
              .weight(1f)
              .testTag("add_priority_zone_input")
          )
          Button(
            onClick = {
              viewModel.addPriorityZone(priorityInput)
              priorityInput = ""
            },
            enabled = priorityInput.isNotBlank(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
              disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
              disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = Modifier
              .padding(top = 6.dp)
              .height(54.dp)
              .testTag("add_priority_zone_button")
          ) {
            Icon(
              Icons.Filled.AddLocationAlt,
              contentDescription = stringResource(R.string.priority_zone_add_desc),
              modifier = Modifier.size(20.dp)
            )
          }
        }
        if (config.priorityZones.isEmpty()) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
          ) {
            Text(
              text = stringResource(R.string.priority_zone_empty),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(14.dp)
            )
          }
        } else {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            config.priorityZones.sorted().forEach { zone ->
              AssistChip(
                onClick = { viewModel.removePriorityZone(zone) },
                shape = RoundedCornerShape(10.dp),
                colors = AssistChipDefaults.assistChipColors(
                  containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                label = { Text(zone) },
                trailingIcon = {
                  Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Eliminar $zone",
                    modifier = Modifier.size(18.dp)
                  )
                }
              )
            }
          }
        }
        NumericField(
          value = priorityPickupText,
          onValueChange = { priorityPickupText = it },
          label = stringResource(R.string.priority_zone_pickup_label),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("priority_max_pickup_input")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          NumericField(
            value = priorityFloorText,
            onValueChange = { priorityFloorText = it },
            label = stringResource(R.string.priority_zone_floor_label),
            modifier = Modifier
              .weight(1f)
              .testTag("priority_min_fare_input")
          )
          NumericField(
            value = priorityDirectText,
            onValueChange = { priorityDirectText = it },
            label = stringResource(R.string.priority_zone_direct_label),
            modifier = Modifier
              .weight(1f)
              .testTag("priority_direct_accept_input")
          )
        }
        Button(
          onClick = {
            viewModel.savePriorityDestinationParams(
              priorityMaxPickupM = priorityPickupText.toIntOrNull() ?: config.priorityMaxPickupM,
              priorityMinFare = priorityFloorText.toIntOrNull() ?: config.priorityMinFare,
              priorityDirectAcceptMin = priorityDirectText.toIntOrNull() ?: config.priorityDirectAcceptMin
            )
          },
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("save_priority_zone_params_button")
        ) {
          Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.priority_zone_save), style = MaterialTheme.typography.labelLarge)
        }
      }
    }

    Card(
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Text("Licencia y Portal · $appName", style = MaterialTheme.typography.titleMedium)
        Text(
          text = "Código activo: ${activationState.activationCode} (Proyecto ${OuroFirebaseManager.PROJECT_ID})",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(
            onClick = onOpenPortal,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .weight(1f)
              .height(50.dp)
          ) {
            Text("Portal ANTHI", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
          }
          OutlinedButton(
            onClick = { viewModel.clearActivation() },
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
              .weight(1f)
              .height(50.dp)
          ) {
            Text("Cambiar código", style = MaterialTheme.typography.labelLarge)
          }
        }
      }
    }
  }
}

private fun openWebPortal(context: Context) {
  val intent = Intent(Intent.ACTION_VIEW, Uri.parse(OuroFirebaseManager.PORTAL_URL)).apply {
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
  runCatching { context.startActivity(intent) }
}
