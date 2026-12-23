package com.example

import com.example.data.LicenseCheckOutcome
import com.example.data.OuroFirebaseManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseScopeTest {

  private val dayMs = 24L * 60L * 60L * 1000L
  private val nowMs = 1_800_000_000_000L

  @Test
  fun normalizesAppScopeFromFieldAndPrefixWithLegacyFallback() {
    assertEquals("indriver", OuroFirebaseManager.normalizeAppScope("indriver", "RP-1234-ABCD"))
    assertEquals("didi", OuroFirebaseManager.normalizeAppScope("DIDI", "RP-1234-ABCD"))
    assertEquals("combo", OuroFirebaseManager.normalizeAppScope("combo", "IND-1234-ABCD"))
    assertEquals("didi", OuroFirebaseManager.normalizeAppScope(null, "AD2-9999-AAAA"))
    assertEquals("combo", OuroFirebaseManager.normalizeAppScope("", "CMB-9999-AAAA"))
    assertEquals("indriver", OuroFirebaseManager.normalizeAppScope(null, "IND-9999-AAAA"))
    assertEquals("indriver", OuroFirebaseManager.normalizeAppScope(null, "RP-9999-AAAA"))
  }

  @Test
  fun enforcesAppScopeSeparationForIndriveAndDidi() {
    val future = nowMs + 20 * dayMs

    val indInIndrive = OuroFirebaseManager.evaluateLicenseState(
      code = "IND-1234-ABCD",
      statusRaw = "ACTIVE",
      appScopeRaw = "indriver",
      expiresAtMillis = future,
      nowMs = nowMs,
      currentAppScope = OuroFirebaseManager.SCOPE_INDRIVER,
      allowedScopes = setOf(OuroFirebaseManager.SCOPE_INDRIVER, OuroFirebaseManager.SCOPE_COMBO)
    )
    assertTrue(indInIndrive is LicenseCheckOutcome.Valid)

    val comboInIndrive = OuroFirebaseManager.evaluateLicenseState(
      code = "CMB-1234-ABCD",
      statusRaw = "ACTIVE",
      appScopeRaw = "combo",
      expiresAtMillis = future,
      nowMs = nowMs,
      currentAppScope = OuroFirebaseManager.SCOPE_INDRIVER,
      allowedScopes = setOf(OuroFirebaseManager.SCOPE_INDRIVER, OuroFirebaseManager.SCOPE_COMBO)
    )
    assertTrue(comboInIndrive is LicenseCheckOutcome.Valid)

    val didiInIndrive = OuroFirebaseManager.evaluateLicenseState(
      code = "AD2-1234-ABCD",
      statusRaw = "ACTIVE",
      appScopeRaw = "didi",
      expiresAtMillis = future,
      nowMs = nowMs,
      currentAppScope = OuroFirebaseManager.SCOPE_INDRIVER,
      allowedScopes = setOf(OuroFirebaseManager.SCOPE_INDRIVER, OuroFirebaseManager.SCOPE_COMBO)
    )
    assertTrue(didiInIndrive is LicenseCheckOutcome.WrongScope)
    assertTrue((didiInIndrive as LicenseCheckOutcome.WrongScope).message.contains("ANTHI DRIVER 2"))

    val indInDidi = OuroFirebaseManager.evaluateLicenseState(
      code = "IND-1234-ABCD",
      statusRaw = "ACTIVE",
      appScopeRaw = "indriver",
      expiresAtMillis = future,
      nowMs = nowMs,
      currentAppScope = OuroFirebaseManager.SCOPE_DIDI,
      allowedScopes = setOf(OuroFirebaseManager.SCOPE_DIDI, OuroFirebaseManager.SCOPE_COMBO)
    )
    assertTrue(indInDidi is LicenseCheckOutcome.WrongScope)
    assertTrue((indInDidi as LicenseCheckOutcome.WrongScope).message.contains("AD2-"))
  }

  @Test
  fun requiresMandatoryExpiresAtAndBlocksExpiredOrInactive() {
    val missingExpiry = OuroFirebaseManager.evaluateLicenseState(
      code = "IND-1111-AAAA",
      statusRaw = "ACTIVE",
      appScopeRaw = "indriver",
      expiresAtMillis = null,
      nowMs = nowMs
    )
    assertTrue(missingExpiry is LicenseCheckOutcome.ExpiredOrInactive)
    assertEquals(OuroFirebaseManager.EXPIRED_TITLE, (missingExpiry as LicenseCheckOutcome.ExpiredOrInactive).title)

    val expired = OuroFirebaseManager.evaluateLicenseState(
      code = "IND-2222-BBBB",
      statusRaw = "ACTIVE",
      appScopeRaw = "indriver",
      expiresAtMillis = nowMs - 1000L,
      nowMs = nowMs
    )
    assertTrue(expired is LicenseCheckOutcome.ExpiredOrInactive)
    assertEquals(OuroFirebaseManager.EXPIRED_TITLE, (expired as LicenseCheckOutcome.ExpiredOrInactive).title)

    val paused = OuroFirebaseManager.evaluateLicenseState(
      code = "IND-3333-CCCC",
      statusRaw = "INACTIVE",
      appScopeRaw = "indriver",
      expiresAtMillis = nowMs + 15 * dayMs,
      nowMs = nowMs
    )
    assertTrue(paused is LicenseCheckOutcome.ExpiredOrInactive)
  }

  @Test
  fun warnsAtFiveDaysOrLessAndAllowsRenewalWithoutReinstall() {
    val fiveDaysLeft = nowMs + 5 * dayMs
    val outcomeSoon = OuroFirebaseManager.evaluateLicenseState(
      code = "CMB-4444-DDDD",
      statusRaw = "ACTIVE",
      appScopeRaw = "combo",
      expiresAtMillis = fiveDaysLeft,
      nowMs = nowMs
    )
    assertTrue(outcomeSoon is LicenseCheckOutcome.Valid)
    assertTrue((outcomeSoon as LicenseCheckOutcome.Valid).expiringSoon)
    assertNotNull(OuroFirebaseManager.buildExpiryWarningBanner(fiveDaysLeft, nowMs))

    val tenDaysLeft = nowMs + 10 * dayMs
    val outcomeOk = OuroFirebaseManager.evaluateLicenseState(
      code = "CMB-4444-DDDD",
      statusRaw = "ACTIVE",
      appScopeRaw = "combo",
      expiresAtMillis = tenDaysLeft,
      nowMs = nowMs
    )
    assertTrue(outcomeOk is LicenseCheckOutcome.Valid)
    assertFalse((outcomeOk as LicenseCheckOutcome.Valid).expiringSoon)
    assertNull(OuroFirebaseManager.buildExpiryWarningBanner(tenDaysLeft, nowMs))

    // Simulando renovación +30 días sin reinstalar
    val renewedOutcome = OuroFirebaseManager.evaluateLicenseState(
      code = "IND-2222-BBBB",
      statusRaw = "ACTIVE",
      appScopeRaw = "indriver",
      expiresAtMillis = nowMs + 30 * dayMs,
      nowMs = nowMs
    )
    assertTrue(renewedOutcome is LicenseCheckOutcome.Valid)
  }

  @Test
  fun resistsBackwardPhoneClockAndAdvancesMonotonically() {
    val serverAnchorMs = 1_800_000_000_000L
    val serverAnchorElapsed = 10_000L

    // Usuario atrasa el reloj del teléfono 10 días
    val tamperedDeviceNow = serverAnchorMs - 10 * dayMs
    val effective = OuroFirebaseManager.computeEffectiveNowMs(
      deviceNowMs = tamperedDeviceNow,
      lastTrustedNowMs = serverAnchorMs - dayMs,
      serverAnchorMs = serverAnchorMs,
      serverAnchorElapsedMs = serverAnchorElapsed,
      currentElapsedMs = serverAnchorElapsed + 60_000L
    )
    assertEquals(serverAnchorMs + 60_000L, effective)

    // Sin ancla de servidor en memoria (app recién abierta), protege con lastTrustedNowMs persistido
    val coldStartEffective = OuroFirebaseManager.computeEffectiveNowMs(
      deviceNowMs = tamperedDeviceNow,
      lastTrustedNowMs = serverAnchorMs,
      serverAnchorMs = 0L,
      serverAnchorElapsedMs = 0L,
      currentElapsedMs = 5_000L
    )
    assertEquals(serverAnchorMs, coldStartEffective)
  }

  @Test
  fun buildsPortalUrlWithEncodedCode() {
    assertEquals(
      "https://anthi-driver.github.io/ANTHI/?code=IND-1234-ABCD",
      OuroFirebaseManager.buildPortalCodeUrl(" ind-1234-abcd ")
    )
    assertEquals(
      "https://anthi-driver.github.io/ANTHI/",
      OuroFirebaseManager.buildPortalCodeUrl("   ")
    )
  }
}
