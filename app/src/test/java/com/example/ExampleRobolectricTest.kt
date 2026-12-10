package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PilotConfig
import com.example.data.PilotPreferences
import com.example.data.VehicleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app name matches RutaPilot`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("RutaPilot", appName)
  }

  @Test
  fun `shared preferences store initial defaults and activation`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = PilotPreferences(context)

    val initial = prefs.config.value
    assertEquals(1500, initial.recogidaMaximaM)
    assertEquals(20000, initial.trayectoMaximoM)
    assertEquals(2500, initial.valorMinimoKm)
    assertEquals(10000, initial.tarifaMinima)
    assertEquals(4.0, initial.calificacionMinima, 0.01)
    assertEquals(10, initial.minimoViajesPasajero)
    assertEquals(120000, initial.tarifaEspecialAeropuerto)

    prefs.updateConfig {
      it.copy(
        vehicleMode = VehicleMode.MOTO,
        excluirParadas = true,
        excluirNota = true,
        soloPersonas = true,
        vozTtsActiva = false
      )
    }
    prefs.addBlockedZone("Soacha")
    prefs.saveActivation("RP-TEST-ACTIVE")

    val reloaded = PilotPreferences(context)
    assertEquals(VehicleMode.MOTO, reloaded.config.value.vehicleMode)
    assertTrue(reloaded.config.value.excluirNota)
    assertFalse(reloaded.config.value.vozTtsActiva)
    assertTrue(reloaded.config.value.blockedZones.contains("Soacha"))
    assertTrue(reloaded.activation.value.isActivated)
    assertEquals("RP-TEST-ACTIVE", reloaded.activation.value.activationCode)
  }
}
