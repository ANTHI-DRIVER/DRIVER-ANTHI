package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ActivationState
import com.example.data.OuroFirebaseManager

@Composable
fun ActivationScreen(
  uiStatus: ActivationUiStatus,
  activationState: ActivationState = ActivationState(),
  onSubmitCode: (code: String, phone: String) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  var codeInput by rememberSaveable { mutableStateOf(activationState.activationCode) }
  var phoneInput by rememberSaveable {
    mutableStateOf(
      activationState.activationPhone.ifBlank { OuroFirebaseManager.DEFAULT_PHONE_PREFIX }
    )
  }
  LaunchedEffect(activationState.activationCode) {
    if (codeInput.isBlank() && activationState.activationCode.isNotBlank()) {
      codeInput = activationState.activationCode
    }
  }
  LaunchedEffect(activationState.activationPhone) {
    if (OuroFirebaseManager.isPhoneEmpty(phoneInput) && activationState.activationPhone.isNotBlank()) {
      phoneInput = activationState.activationPhone
    }
  }
  var phoneError by rememberSaveable { mutableStateOf<String?>(null) }
  val isLoading = uiStatus is ActivationUiStatus.Loading
  val isPhoneEmpty = OuroFirebaseManager.isPhoneEmpty(phoneInput)
  val appName = stringResource(R.string.app_name)
  val phoneRequiredMsg = stringResource(R.string.activation_phone_required)
  val phoneInvalidMsg = stringResource(R.string.activation_phone_invalid)
  val lockedInfo = when {
    uiStatus is ActivationUiStatus.Locked -> uiStatus
    activationState.isExpiredOrLocked -> ActivationUiStatus.Locked(
      code = activationState.activationCode,
      title = OuroFirebaseManager.EXPIRED_TITLE,
      message = activationState.lockReason.ifBlank { "Renueva tu licencia para continuar." },
      showWhatsAppCta = true
    )
    else -> null
  }
  val openWhatsApp = { url: String ->
    runCatching {
      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
  }

  val trySubmit = {
    val normalized = OuroFirebaseManager.normalizePhone(phoneInput)
    when {
      codeInput.isBlank() -> Unit
      normalized == "" -> phoneError = phoneRequiredMsg
      normalized == null -> phoneError = phoneInvalidMsg
      else -> {
        phoneInput = normalized
        phoneError = null
        onSubmitCode(codeInput, normalized)
      }
    }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    bottomBar = {
      Column(modifier = Modifier.navigationBarsPadding()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        NavigationBar(
          containerColor = MaterialTheme.colorScheme.surface,
          tonalElevation = 0.dp
        ) {
          val navColors = NavigationBarItemDefaults.colors(
            selectedIconColor = MaterialTheme.colorScheme.onPrimary,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MaterialTheme.colorScheme.primary,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            disabledIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
          )
          NavigationBarItem(
            selected = true,
            onClick = {},
            icon = { Icon(Icons.Filled.Radar, contentDescription = "Radar") },
            label = { Text("Radar", style = MaterialTheme.typography.labelSmall) },
            colors = navColors
          )
          NavigationBarItem(
            selected = false,
            enabled = false,
            onClick = {},
            icon = { Icon(Icons.Filled.Tune, contentDescription = "Filtros bloqueados") },
            label = { Text("Filtros", style = MaterialTheme.typography.labelSmall) },
            colors = navColors
          )
          NavigationBarItem(
            selected = false,
            enabled = false,
            onClick = {},
            icon = { Icon(Icons.Filled.LocationOff, contentDescription = "Zonas bloqueadas") },
            label = { Text("Zonas", style = MaterialTheme.typography.labelSmall) },
            colors = navColors
          )
        }
      }
    }
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(
              MaterialTheme.colorScheme.background,
              MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
              MaterialTheme.colorScheme.background
            )
          )
        )
        .padding(innerPadding)
        .imePadding(),
      contentAlignment = Alignment.TopCenter
    ) {
      Column(
        modifier = Modifier
          .widthIn(max = 560.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
      ) {
        // Tarjeta superior de marca
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.38f))
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Icon(
                    imageVector = Icons.Filled.CloudDone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                  )
                  Spacer(Modifier.width(6.dp))
                  Text(
                    text = "FIREBASE · ${OuroFirebaseManager.PROJECT_ID}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }

              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  text = appName.uppercase(),
                  style = MaterialTheme.typography.headlineSmall,
                  fontWeight = FontWeight.ExtraBold,
                  letterSpacing = 0.6.sp,
                  color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                  text = "Copiloto manos libres para conductores",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }

            Surface(
              shape = RoundedCornerShape(18.dp),
              color = MaterialTheme.colorScheme.background,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
            ) {
              Image(
                painter = painterResource(id = R.drawable.ic_anthi_driver_logo),
                contentDescription = "$appName logo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                  .size(80.dp)
                  .clip(RoundedCornerShape(18.dp))
              )
            }
          }
        }

        // Tarjeta principal de activación
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier
              .background(
                Brush.verticalGradient(
                  colors = listOf(
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    MaterialTheme.colorScheme.surface
                  )
                )
              )
              .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = "Activación de licencia",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
              )
            }

            Text(
              text = "Ingresa tu código de activación registrado en Firestore (${stringResource(R.string.activation_scope_hint)}) para desbloquear la aplicación.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              lineHeight = 20.sp
            )

            AnimatedVisibility(visible = lockedInfo != null) {
              lockedInfo?.let { info ->
                Surface(
                  color = MaterialTheme.colorScheme.errorContainer,
                  border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                  shape = RoundedCornerShape(14.dp),
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("activation_locked_banner")
                ) {
                  Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                      Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = stringResource(R.string.activation_expired_title),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                      )
                      Text(
                        text = info.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                      )
                    }
                    if (info.code.isNotBlank()) {
                      Text(
                        text = "Código: ${info.code}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                      )
                    }
                    Text(
                      text = info.message,
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    if (info.showWhatsAppCta) {
                      Text(
                        text = stringResource(R.string.activation_whatsapp_cta),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                      )
                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                      ) {
                        OutlinedButton(
                          onClick = { openWhatsApp(OuroFirebaseManager.WHATSAPP_PRIMARY_URL) },
                          modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("whatsapp_cta_primary")
                        ) {
                          Text(
                            text = "313 430 3727",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                          )
                        }
                        OutlinedButton(
                          onClick = { openWhatsApp(OuroFirebaseManager.WHATSAPP_SECONDARY_URL) },
                          modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("whatsapp_cta_secondary")
                        ) {
                          Text(
                            text = "320 921 7138",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                          )
                        }
                      }
                      if (info.code.isNotBlank()) {
                        OutlinedButton(
                          onClick = { openWhatsApp(OuroFirebaseManager.buildPortalCodeUrl(info.code)) },
                          modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("review_code_portal_button")
                        ) {
                          Text(
                            text = "Revisar código en el portal",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                          )
                        }
                      }
                    }
                  }
                }
              }
            }

            OutlinedTextField(
              value = codeInput,
              onValueChange = { codeInput = it },
              placeholder = {
                Text(
                  text = "Código de activación",
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = Icons.Filled.Key,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
              },
              singleLine = true,
              enabled = !isLoading,
              shape = RoundedCornerShape(14.dp),
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                focusedTextColor = MaterialTheme.colorScheme.onBackground,
                unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
                cursorColor = MaterialTheme.colorScheme.primary
              ),
              keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                imeAction = ImeAction.Next
              ),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("activation_code_input")
            )

            OutlinedTextField(
              value = phoneInput,
              onValueChange = { raw ->
                phoneInput = OuroFirebaseManager.sanitizePhoneInput(raw)
                phoneError = null
              },
              label = { Text(stringResource(R.string.activation_phone_label)) },
              placeholder = {
                Text(
                  text = stringResource(R.string.activation_phone_placeholder),
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              },
              supportingText = {
                Text(
                  text = phoneError ?: stringResource(R.string.activation_phone_helper),
                  color = if (phoneError != null) {
                    MaterialTheme.colorScheme.error
                  } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                  }
                )
              },
              isError = phoneError != null,
              leadingIcon = {
                Icon(
                  imageVector = Icons.Filled.Phone,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
              },
              singleLine = true,
              enabled = !isLoading,
              shape = RoundedCornerShape(14.dp),
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                errorBorderColor = MaterialTheme.colorScheme.error,
                focusedTextColor = MaterialTheme.colorScheme.onBackground,
                unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
                cursorColor = MaterialTheme.colorScheme.primary
              ),
              keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone,
                imeAction = ImeAction.Done
              ),
              keyboardActions = KeyboardActions(
                onDone = { trySubmit() }
              ),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("activation_phone_input")
            )

            AnimatedVisibility(visible = uiStatus is ActivationUiStatus.Error) {
              val errorMsg = (uiStatus as? ActivationUiStatus.Error)?.message.orEmpty()
              Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
              ) {
                Text(
                  text = errorMsg,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  style = MaterialTheme.typography.bodyMedium,
                  modifier = Modifier.padding(12.dp)
                )
              }
            }

            Button(
              onClick = trySubmit,
              enabled = !isLoading && codeInput.isNotBlank() && !isPhoneEmpty,
              shape = RoundedCornerShape(14.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                disabledContentColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.68f)
              ),
              modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("activate_button")
            ) {
              if (isLoading) {
                CircularProgressIndicator(
                  modifier = Modifier.size(20.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                  text = "Verificando en ouro-indriver...",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.SemiBold
                )
              } else {
                Text(
                  text = "Validar y Activar",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold
                )
              }
            }
          }
        }

        // Tarjeta de Portal web de descarga en estado Bloqueado
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = "Portal bloqueado",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp)
              )
              Text(
                text = "Portal web de descarga",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f))
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                  Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(13.dp)
                  )
                  Text(
                    text = "Bloqueado",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary
                  )
                }
              }
            }

            Text(
              text = OuroFirebaseManager.PORTAL_URL,
              style = MaterialTheme.typography.bodySmall,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.tertiary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(start = 30.dp)
            )
          }
        }
      }
    }
  }
}
