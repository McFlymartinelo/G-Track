package com.gtrack.obd

import kotlinx.coroutines.flow.StateFlow

/** Transport vers l'ELM327 (SPP classique ou BLE). */
interface ObdConnector {
    val connectionState: StateFlow<ObdConnectionState>
    /** true quand l'ELM327 est initialisé et accepte des requêtes OBD. */
    val isReady: Boolean get() = connectionState.value == ObdConnectionState.CONNECTED
    fun bindDeviceAddress(address: String)
    fun connect()
    fun disconnect()
    suspend fun sendCommand(command: String): String?
    suspend fun queryPid(pidHex: String): String? =
        sendCommand("01${pidHex.uppercase()}")
}

/** Trame ELM327 : une commande n'est exécutée qu'à la réception du retour chariot. */
internal fun elmCommandLine(command: String): String = command.trim() + "\r"

/** Première requête après l'initialisation : l'ELM327 y cherche le protocole de la voiture. */
internal const val ELM_PROTOCOL_PROBE = "0100"
internal const val ELM_PROBE_ATTEMPTS = 10
internal const val ELM_PROBE_PAUSE_MS = 3_000L

/** true si un calculateur a répondu à [ELM_PROTOCOL_PROBE] (contact mis, protocole trouvé). */
internal fun isVehicleAnswer(response: String?): Boolean =
    response?.uppercase()?.replace(Regex("[^0-9A-F]"), "")?.contains("4100") == true
