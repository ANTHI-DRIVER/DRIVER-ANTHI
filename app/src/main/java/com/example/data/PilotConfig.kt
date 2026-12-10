package com.example.data

enum class VehicleMode(val label: String) {
  CARRO("Carro"),
  MOTO("Moto")
}

data class PilotConfig(
  val vehicleMode: VehicleMode = VehicleMode.CARRO,
  val recogidaMaximaM: Int = DEFAULT_RECOGIDA_MAX_M,
  val trayectoMaximoM: Int = DEFAULT_TRAYECTO_MAX_M,
  val valorMinimoKm: Int = DEFAULT_VALOR_MIN_KM,
  val tarifaMinima: Int = DEFAULT_TARIFA_MINIMA,
  val calificacionMinima: Double = DEFAULT_CALIFICACION_MINIMA,
  val minimoViajesPasajero: Int = DEFAULT_MINIMO_VIAJES,
  val tarifaEspecialAeropuerto: Int = DEFAULT_TARIFA_AEROPUERTO,
  val excluirParadas: Boolean = true,
  val excluirNota: Boolean = false,
  val soloPersonas: Boolean = true,
  val vozTtsActiva: Boolean = true,
  val blockedZones: Set<String> = emptySet()
) {
  companion object {
    const val DEFAULT_RECOGIDA_MAX_M = 1500
    const val DEFAULT_TRAYECTO_MAX_M = 20000
    const val DEFAULT_VALOR_MIN_KM = 2500
    const val DEFAULT_TARIFA_MINIMA = 10000
    const val DEFAULT_CALIFICACION_MINIMA = 4.0
    const val DEFAULT_MINIMO_VIAJES = 10
    const val DEFAULT_TARIFA_AEROPUERTO = 120000
  }
}

data class ActivationState(
  val isActivated: Boolean = false,
  val activationCode: String = "",
  val activatedAtMillis: Long = 0L
)
