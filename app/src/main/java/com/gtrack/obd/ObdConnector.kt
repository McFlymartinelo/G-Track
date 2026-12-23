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
