package com.gtrack.obd



import android.annotation.SuppressLint

import android.bluetooth.BluetoothAdapter

import android.bluetooth.BluetoothDevice

import android.bluetooth.BluetoothGatt

import android.bluetooth.BluetoothGattCallback

import android.bluetooth.BluetoothGattCharacteristic

import android.bluetooth.BluetoothGattDescriptor

import android.bluetooth.BluetoothManager

import android.bluetooth.BluetoothProfile

import android.bluetooth.BluetoothStatusCodes

import android.content.Context

import android.os.Build

import kotlinx.coroutines.CompletableDeferred

import kotlinx.coroutines.CoroutineScope

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.delay

import kotlinx.coroutines.flow.MutableStateFlow

import kotlinx.coroutines.flow.StateFlow

import kotlinx.coroutines.flow.asStateFlow

import kotlinx.coroutines.launch

import kotlinx.coroutines.sync.Mutex

import kotlinx.coroutines.sync.withLock

import kotlinx.coroutines.withContext

import kotlinx.coroutines.withTimeoutOrNull

import java.util.UUID



/**

 * ELM327 via Bluetooth LE (GATT UART) — adaptateurs « OBD BLE ».

 */

class ObdBleConnector(

    private val context: Context,

    private val scope: CoroutineScope

) : ObdConnector {



    companion object {

        /** Attente max d'une réponse en retard ; reste sous le timeout du poller (1 s). */
        private const val LATE_PROMPT_TIMEOUT_MS = 400L

        private val INIT_COMMANDS = listOf("ATZ", "ATE0", "ATL0", "ATH0", "ATS0", "ATSP0")

        private val CLIENT_CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")



        private val SERVICE_CANDIDATES = listOf(

            "0000fff0-0000-1000-8000-00805f9b34fb",

            "0000ffe0-0000-1000-8000-00805f9b34fb",

            "6e400001-b5a3-f393-e0a9-e50e24dcca9e"

        )

        /** Services Bluetooth génériques : jamais une liaison série. */
        private val GENERIC_SERVICES = setOf("00001800", "00001801", "0000180a", "0000180f")

        /** Canal d'écriture habituel quand plusieurs canaux conviennent. */
        private val PREFERRED_WRITE = listOf("0000fff2", "0000ffe1", "6e400002")

        /** Canal de réception habituel. */
        private val PREFERRED_NOTIFY = listOf("0000fff1", "0000ffe1", "6e400003")

        private const val WRITABLE = BluetoothGattCharacteristic.PROPERTY_WRITE or
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        private const val NOTIFIABLE = BluetoothGattCharacteristic.PROPERTY_NOTIFY or
            BluetoothGattCharacteristic.PROPERTY_INDICATE

        private const val AT_TIMEOUT_MS = 4_000L
        private const val OBD_TIMEOUT_MS = 10_000L

        /**
         * Choisit (écriture, réception) d'après ce que chaque canal sait faire. Se fier aux
         * numéros ne suffit pas : fff1/fff2 sont inversés d'un boîtier à l'autre.
         */
        internal fun chooseUart(channels: List<Pair<String, Int>>): Pair<String, String>? {
            fun pick(mask: Int, preferred: List<String>): String? {
                val usable = channels.filter { it.second and mask != 0 }.map { it.first }
                return preferred.firstNotNullOfOrNull { p ->
                    usable.firstOrNull { it.startsWith(p, ignoreCase = true) }
                } ?: usable.firstOrNull()
            }
            val write = pick(WRITABLE, PREFERRED_WRITE) ?: return null
            val notify = pick(NOTIFIABLE, PREFERRED_NOTIFY) ?: return null
            return write to notify
        }

    }



    private val _connectionState = MutableStateFlow(ObdConnectionState.DISCONNECTED)

    override val connectionState: StateFlow<ObdConnectionState> = _connectionState.asStateFlow()



    private val commandMutex = Mutex()

    private val gattOpMutex = Mutex()

    private val responseBuffer = StringBuilder()

    private var deviceAddress: String? = null

    private var gatt: BluetoothGatt? = null

    private var writeChar: BluetoothGattCharacteristic? = null

    private var notifyChar: BluetoothGattCharacteristic? = null

    private var servicesReady = false

    @Volatile private var elmReady = false

    /** Protocole de la voiture recherché : le poller peut commencer. */
    @Volatile private var probed = false

    /** Boîtier sans appairage : inutile de redemander à chaque reconnexion. */
    private var bondRefused = false

    /** Une commande a été envoyée et son invite « > » n'est pas encore arrivée. */
    private var promptPending = false

    override val isReady: Boolean
        get() = servicesReady && elmReady && probed &&
            _connectionState.value == ObdConnectionState.CONNECTED

    private var pendingWrite: CompletableDeferred<Int>? = null

    private var pendingDescriptor: CompletableDeferred<Int>? = null

    private var mtuRequested = false



    override fun bindDeviceAddress(address: String) {

        deviceAddress = address

    }



    @SuppressLint("MissingPermission")

    override fun connect() {

        when (_connectionState.value) {

            ObdConnectionState.CONNECTING, ObdConnectionState.CONNECTED -> return

            else -> Unit

        }

        val address = deviceAddress ?: run {

            _connectionState.value = ObdConnectionState.ERROR

            return

        }

        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

            ?: BluetoothAdapter.getDefaultAdapter()

        if (adapter == null || !adapter.isEnabled) {

            _connectionState.value = ObdConnectionState.ERROR

            return

        }

        scope.launch {

            _connectionState.value = ObdConnectionState.CONNECTING

            servicesReady = false

            elmReady = false

            mtuRequested = false

            withContext(Dispatchers.Main) {

                disconnectGatt()

                val device = adapter.getRemoteDevice(address)

                // Beaucoup de boîtiers BLE n'acceptent aucun appairage : on se connecte quand même.
                if (!bondRefused && !ensureBonded(device)) {
                    bondRefused = true
                    ObdDebugLog.logInfo("Pas d'appairage — tentative de connexion directe")
                }

                gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {

                    device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)

                } else {

                    device.connectGatt(context, false, gattCallback)

                }

            }

        }

    }



    @SuppressLint("MissingPermission")

    override fun disconnect() {

        scope.launch(Dispatchers.Main) {

            disconnectGatt()

            _connectionState.value = ObdConnectionState.DISCONNECTED

        }

    }



    override suspend fun sendCommand(command: String): String? = commandMutex.withLock {

        if (!servicesReady || _connectionState.value != ObdConnectionState.CONNECTED) {

            ObdDebugLog.logInfo("commande ignorée (pas prêt): ${command.trim()}")

            return@withLock null

        }

        if (!elmReady && !command.trim().startsWith("AT", ignoreCase = true)) {

            ObdDebugLog.logInfo("commande ignorée (init ELM en cours): ${command.trim()}")

            return@withLock null

        }

        ObdDebugLog.logTx(command)

        val g = gatt ?: return@withLock null

        val write = writeChar ?: return@withLock null

        // Une réponse en retard serait prise pour celle de la commande suivante.
        if (promptPending) waitForPrompt(LATE_PROMPT_TIMEOUT_MS)

        synchronized(responseBuffer) { responseBuffer.setLength(0) }

        promptPending = true

        val payload = elmCommandLine(command).toByteArray(Charsets.US_ASCII)

        val written = writeGattWithRetry(g, write, payload)

        if (!written) {

            promptPending = false

            ObdDebugLog.logRx("échec écriture GATT")

            return@withLock null

        }

        val isAt = command.trim().startsWith("AT", ignoreCase = true)
        val response = waitForElmResponse(if (isAt) AT_TIMEOUT_MS else OBD_TIMEOUT_MS)

        ObdDebugLog.logRx(response)

        response

    }



    /** L'ELM327 termine chaque réponse par « > » : c'est le seul marqueur de fin fiable. */
    private suspend fun waitForElmResponse(timeoutMs: Long): String? {
        waitForPrompt(timeoutMs)
        return synchronized(responseBuffer) { responseBuffer.toString() }.trim().takeIf { it.isNotEmpty() }
    }

    private suspend fun waitForPrompt(timeoutMs: Long) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (synchronized(responseBuffer) { responseBuffer.contains(">") }) {
                promptPending = false
                return
            }
            delay(5)
        }
    }



    @SuppressLint("MissingPermission")

    private suspend fun initializeElm() {
        delay(350)
        var initOk = false
        for (cmd in INIT_COMMANDS) {
            val response = sendCommand(cmd)
            if (!response.isNullOrBlank()) initOk = true
            delay(100)
        }
        if (!initOk) {
            ObdDebugLog.logInfo("Le boîtier ne répond pas aux commandes ELM327")
            // ERROR et non CONNECTED : le service retentera une connexion complète.
            withContext(Dispatchers.Main) { disconnectGatt() }
            _connectionState.value = ObdConnectionState.ERROR
            return
        }
        elmReady = true
        ObdDebugLog.logInfo("ELM327 initialisé (BLE), recherche du protocole de la voiture")
        for (attempt in 1..ELM_PROBE_ATTEMPTS) {
            if (!elmReady) return
            if (isVehicleAnswer(sendCommand(ELM_PROTOCOL_PROBE))) {
                ObdDebugLog.logInfo("La voiture répond")
                break
            }
            ObdDebugLog.logInfo("La voiture ne répond pas ($attempt/$ELM_PROBE_ATTEMPTS) — contact mis ?")
            delay(ELM_PROBE_PAUSE_MS)
        }
        probed = elmReady
    }



    @SuppressLint("MissingPermission")

    private suspend fun ensureBonded(device: BluetoothDevice): Boolean {

        when (device.bondState) {

            BluetoothDevice.BOND_BONDED -> return true

            BluetoothDevice.BOND_BONDING -> return waitForBond(device, 60_000L)

            else -> {

                val pin = ObdSettingsStore(context).getPairingPin()

                ObdPairingHelper.registerPinReceiver(context, pin, device.address)

                ObdDebugLog.logInfo("Appairage BLE (PIN configuré)…")

                if (!device.createBond()) return false

                return waitForBond(device, 60_000L)

            }

        }

    }



    @SuppressLint("MissingPermission")

    private suspend fun waitForBond(device: BluetoothDevice, timeoutMs: Long): Boolean {

        val start = System.currentTimeMillis()

        while (System.currentTimeMillis() - start < timeoutMs) {

            when (device.bondState) {

                BluetoothDevice.BOND_BONDED -> return true

                BluetoothDevice.BOND_NONE -> {

                    if (System.currentTimeMillis() - start > 5_000L) return false

                }

            }

            delay(250)

        }

        return device.bondState == BluetoothDevice.BOND_BONDED

    }



    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {

            when (newState) {

                BluetoothProfile.STATE_CONNECTED -> {

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {

                        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)

                    }

                    gatt.discoverServices()

                }

                BluetoothProfile.STATE_DISCONNECTED -> {

                    servicesReady = false

                    elmReady = false

                    probed = false

                    _connectionState.value = ObdConnectionState.DISCONNECTED

                }

            }

            ObdDebugLog.logInfo("BLE état=$newState, code=$status")

            if (status != BluetoothGatt.GATT_SUCCESS && newState != BluetoothProfile.STATE_CONNECTED) {

                _connectionState.value = ObdConnectionState.ERROR

            }

        }



        @SuppressLint("MissingPermission")

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {

            if (status == BluetoothGatt.GATT_SUCCESS) {

                ObdDebugLog.logInfo("MTU BLE = $mtu")

            }

            if (!servicesReady) {

                scope.launch { enableNotificationsAsync(gatt) }

            }

        }



        @SuppressLint("MissingPermission")

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {

            if (status != BluetoothGatt.GATT_SUCCESS) {

                _connectionState.value = ObdConnectionState.ERROR

                return

            }

            if (!resolveUartCharacteristics(gatt)) {

                ObdDebugLog.logInfo("UART GATT introuvable — essayez Bluetooth classique (SPP)")

                _connectionState.value = ObdConnectionState.ERROR

                return

            }

            if (!mtuRequested) {

                mtuRequested = true

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {

                    gatt.requestMtu(517)

                } else {

                    scope.launch { enableNotificationsAsync(gatt) }

                }

            }

        }



        override fun onCharacteristicChanged(

            gatt: BluetoothGatt,

            characteristic: BluetoothGattCharacteristic,

            value: ByteArray

        ) {

            appendResponse(value)

        }



        @Deprecated("Deprecated in Java")

        override fun onCharacteristicChanged(

            gatt: BluetoothGatt,

            characteristic: BluetoothGattCharacteristic

        ) {

            characteristic.value?.let { appendResponse(it) }

        }



        override fun onCharacteristicWrite(

            gatt: BluetoothGatt,

            characteristic: BluetoothGattCharacteristic,

            status: Int

        ) {

            if (characteristic.uuid == writeChar?.uuid) {

                pendingWrite?.complete(status)

            }

        }



        override fun onDescriptorWrite(

            gatt: BluetoothGatt,

            descriptor: BluetoothGattDescriptor,

            status: Int

        ) {

            pendingDescriptor?.complete(status)

        }

    }



    private fun appendResponse(bytes: ByteArray) {

        val text = String(bytes, Charsets.US_ASCII)
        synchronized(responseBuffer) { responseBuffer.append(text) }

    }



    @SuppressLint("MissingPermission")

    private fun resolveUartCharacteristics(gatt: BluetoothGatt): Boolean {
        val services = gatt.services.orEmpty()
            .filter { it.uuid.toString().take(8).lowercase() !in GENERIC_SERVICES }
            .sortedBy { service ->
                SERVICE_CANDIDATES.indexOf(service.uuid.toString().lowercase())
                    .let { if (it < 0) SERVICE_CANDIDATES.size else it }
            }
        for (service in services) {
            val channels = service.characteristics.orEmpty()
            ObdDebugLog.logInfo(
                "Service BLE ${service.uuid} : " +
                    channels.joinToString { "${it.uuid.toString().take(8)}=0x${it.properties.toString(16)}" }
            )
        }
        for (service in services) {
            val channels = service.characteristics.orEmpty()
            val (writeId, notifyId) =
                chooseUart(channels.map { it.uuid.toString() to it.properties }) ?: continue
            writeChar = channels.first { it.uuid.toString() == writeId }
            notifyChar = channels.first { it.uuid.toString() == notifyId }
            ObdDebugLog.logInfo("Liaison BLE : écriture=$writeId, réception=$notifyId")
            return true
        }
        return false
    }



    @SuppressLint("MissingPermission")

    private suspend fun enableNotificationsAsync(gatt: BluetoothGatt) = gattOpMutex.withLock {

        withContext(Dispatchers.Main) {

            val notify = notifyChar ?: run {

                _connectionState.value = ObdConnectionState.ERROR

                return@withContext

            }

            gatt.setCharacteristicNotification(notify, true)

            val cccd = notify.getDescriptor(CLIENT_CONFIG)

            if (cccd != null) {

                pendingDescriptor = CompletableDeferred()

                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==

                        BluetoothStatusCodes.SUCCESS

                } else {

                    @Suppress("DEPRECATION")

                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE

                    gatt.writeDescriptor(cccd)

                }

                if (!started) {

                    pendingDescriptor?.complete(BluetoothGatt.GATT_FAILURE)

                    pendingDescriptor = null

                    _connectionState.value = ObdConnectionState.ERROR

                    return@withContext

                }

                val status = withTimeoutOrNull(5_000L) { pendingDescriptor?.await() }

                pendingDescriptor = null

                if (status != BluetoothGatt.GATT_SUCCESS) {

                    _connectionState.value = ObdConnectionState.ERROR

                    return@withContext

                }

                servicesReady = true

                _connectionState.value = ObdConnectionState.CONNECTED

                scope.launch { initializeElm() }

            } else {

                servicesReady = true

                _connectionState.value = ObdConnectionState.CONNECTED

                scope.launch { initializeElm() }

            }

        }

    }



    private fun writeTypesFor(properties: Int): List<Int> {

        val types = mutableListOf<Int>()

        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {

            types.add(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)

        }

        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {

            types.add(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)

        }

        if (types.isEmpty()) types.add(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)

        return types.distinct()

    }



    @SuppressLint("MissingPermission")

    private suspend fun writeGattWithRetry(

        gatt: BluetoothGatt,

        characteristic: BluetoothGattCharacteristic,

        payload: ByteArray,

        maxAttempts: Int = 5

    ): Boolean = gattOpMutex.withLock {

        val types = writeTypesFor(characteristic.properties)

        repeat(maxAttempts) { attempt ->

            for (writeType in types) {

                if (writeGattOnce(gatt, characteristic, payload, writeType)) return@withLock true

                delay(80L * (attempt + 1))

            }

        }

        false

    }



    @SuppressLint("MissingPermission")

    private suspend fun writeGattOnce(

        gatt: BluetoothGatt,

        characteristic: BluetoothGattCharacteristic,

        payload: ByteArray,

        writeType: Int

    ): Boolean = withContext(Dispatchers.Main) {

        val needsCallback = writeType == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

        pendingWrite = CompletableDeferred()



        val started = performWrite(gatt, characteristic, payload, writeType)

        if (!started) {

            pendingWrite?.complete(BluetoothGatt.GATT_FAILURE)

            pendingWrite = null

            return@withContext false

        }



        if (needsCallback) {

            val status = withTimeoutOrNull(4_000L) { pendingWrite?.await() }

            pendingWrite = null

            status == BluetoothGatt.GATT_SUCCESS

        } else {

            // Android prévient dès que la trame est partie ; attendre plus ralentirait tout le cycle.
            withTimeoutOrNull(150L) { pendingWrite?.await() }

            pendingWrite = null

            true

        }

    }



    @SuppressLint("MissingPermission")

    private fun performWrite(

        gatt: BluetoothGatt,

        characteristic: BluetoothGattCharacteristic,

        payload: ByteArray,

        writeType: Int

    ): Boolean {

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

            gatt.writeCharacteristic(characteristic, payload, writeType) ==

                BluetoothStatusCodes.SUCCESS

        } else {

            @Suppress("DEPRECATION")

            characteristic.value = payload

            characteristic.writeType = writeType

            gatt.writeCharacteristic(characteristic)

        }

    }



    @SuppressLint("MissingPermission")

    private fun disconnectGatt() {

        servicesReady = false

        elmReady = false

        probed = false

        promptPending = false

        mtuRequested = false

        pendingWrite?.complete(BluetoothGatt.GATT_FAILURE)

        pendingWrite = null

        pendingDescriptor?.complete(BluetoothGatt.GATT_FAILURE)

        pendingDescriptor = null

        writeChar = null

        notifyChar = null

        gatt?.close()

        gatt = null

    }

}


