package com.gtrack.gnss

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.TimeZone

/**
 * Parseur du protocole UART-over-BLE RaceBox (Mini / Mini S / Micro),
 * d'après « RaceBox BLE Protocol Description rev 9 ».
 *
 * Trame : B5 62 | FF 01 | 50 00 (80 octets) | payload | CK_A CK_B  = 88 octets.
 * Le device émet jusqu'à 25 trames/s et peut les découper en plusieurs notifications :
 * [RaceBoxFrameParser.feed] accumule et reassemble les octets.
 */
object RaceBoxFrameParser {

    private const val SYNC_1 = 0xB5.toByte()
    private const val SYNC_2 = 0x62.toByte()
    private const val CLASS_RACEBOX = 0xFF.toByte()
    private const val ID_DATA = 0x01.toByte()
    private const val PAYLOAD_SIZE = 80
    private const val FRAME_SIZE = 6 + PAYLOAD_SIZE + 2

    private val buffer = ByteArrayOutputStream()

    /** Retourne tous les fixes complets contenus dans [chunk] (0, 1 ou plusieurs). */
    @Synchronized
    fun feed(chunk: ByteArray, elapsedOriginMs: Long, source: GnssSourceKind = GnssSourceKind.RACEBOX_BLE): List<GnssFix> {
        buffer.write(chunk)
        val out = ArrayList<GnssFix>()
        while (true) {
            val data = buffer.toByteArray()
            val start = indexOfSync(data)
            if (start < 0) {
                buffer.reset()
                break
            }
            if (start > 0) {
                val rest = data.copyOfRange(start, data.size)
                buffer.reset()
                buffer.write(rest)
            }
            val frame = buffer.toByteArray()
            if (frame.size < FRAME_SIZE) break
            if (!checksumValid(frame)) {
                buffer.reset() // trame corrompue : on repart de zéro
                break
            }
            val fix = parse(frame, elapsedOriginMs, source)
            val rest = if (frame.size > FRAME_SIZE) {
                frame.copyOfRange(FRAME_SIZE, frame.size)
            } else {
                ByteArray(0)
            }
            buffer.reset()
            if (rest.isNotEmpty()) buffer.write(rest) // trame suivante déjà reçue
            if (fix != null) out.add(fix)
        }
        return out
    }

    @Synchronized
    fun reset() { buffer.reset() }

    private fun indexOfSync(data: ByteArray): Int {
        for (i in 0..data.size - 2) {
            if (data[i] == SYNC_1 && data[i + 1] == SYNC_2) return i
        }
        return -1
    }

    private fun checksumValid(frame: ByteArray): Boolean {
        if (frame[2] != CLASS_RACEBOX || frame[3] != ID_DATA) return false
        val payloadLen = u16(frame, 4)
        if (payloadLen != PAYLOAD_SIZE || frame.size != FRAME_SIZE) return false
        var a = 0
        var b = 0
        for (i in 2 until frame.size - 2) {
            a = (a + frame[i].toInt() and 0xFF) and 0xFF
            b = (b + a) and 0xFF
        }
        return frame[frame.size - 2] == a.toByte() && frame[frame.size - 1] == b.toByte()
    }

    private fun parse(frame: ByteArray, elapsedOriginMs: Long, source: GnssSourceKind): GnssFix? {
        val p = 6 // début du payload
        val fixStatus = u8(frame, p + 20).toInt()
        val fixFlags = u8(frame, p + 21).toInt()
        if (fixStatus != 3 || fixFlags and 0x01 == 0) return null // pas de fix 3D valide

        val year = u16(frame, p + 4)
        val month = u8(frame, p + 6).toInt()
        val day = u8(frame, p + 7).toInt()
        val hour = u8(frame, p + 8).toInt()
        val minute = u8(frame, p + 9).toInt()
        val second = u8(frame, p + 10).toInt()
        val nanos = i32(frame, p + 16)
        val epochMs = utcToEpochMs(year, month, day, hour, minute, second) + nanos / 1_000_000L

        val lon = i32(frame, p + 24) / 1e7
        val lat = i32(frame, p + 28) / 1e7
        val altMsl = i32(frame, p + 36) / 1000f
        val speed = i32(frame, p + 48) / 1000f          // mm/s → m/s
        val heading = i32(frame, p + 52) / 1e5f          // degrés × 1e5
        val hAcc = u32(frame, p + 40) / 1000f            // mm → m
        val sats = u8(frame, p + 23).toInt()
        val battery = u8(frame, p + 67).toInt() and 0x7F

        return GnssFix(
            epochMs = epochMs,
            elapsedMs = SystemClock.elapsedRealtime() - elapsedOriginMs,
            latitude = lat,
            longitude = lon,
            altitudeMslM = altMsl,
            speedKmh = speed * 3.6f,
            headingDeg = heading,
            accuracyM = hAcc,
            satellites = sats,
            fixOk = true,
            source = source,
            gForceX = i16(frame, p + 68) / 1000f,
            gForceY = i16(frame, p + 70) / 1000f,
            gForceZ = i16(frame, p + 72) / 1000f,
            gyroZ = i16(frame, p + 78) / 100f,
            batteryPct = battery.takeIf { it in 1..100 }
        )
    }

    private fun utcToEpochMs(
        year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int
    ): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(Calendar.YEAR, year)
        cal.set(Calendar.MONTH, month - 1) // RaceBox : 1 = janvier
        cal.set(Calendar.DAY_OF_MONTH, day)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, second)
        return cal.timeInMillis
    }

    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int): Int = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun i16(b: ByteArray, i: Int): Int = u16(b, i).toShort().toInt()
    private fun i32(b: ByteArray, i: Int): Int =
        u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16) or (u8(b, i + 3) shl 24)
    private fun u32(b: ByteArray, i: Int): Long = i32(b, i).toLong() and 0xFFFFFFFFL
}

/** État de liaison BLE. */
enum class RaceBoxState { IDLE, SCANNING, CONNECTING, CONNECTED, ERROR }

/**
 * Client BLE : s'abonne à la caractéristique TX (NUS) et publie les fixes.
 * L'initialisation de la config GNSS (class FF / ID 27, payload 04 00 00)
 * est volontairement laissée à l'appelant : mode automotive + vitesse sol
 * est déjà le réglage d'usine et évite d'écrire une config persistante.
 */
class RaceBoxBleClient {

    private val _fixes = MutableStateFlow<GnssFix?>(null)
    val fixes: StateFlow<GnssFix?> = _fixes.asStateFlow()

    private val _state = MutableStateFlow(RaceBoxState.IDLE)
    val state: StateFlow<RaceBoxState> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var elapsedOriginMs = 0L

    fun connect(device: BluetoothDevice) {
        elapsedOriginMs = SystemClock.elapsedRealtime()
        RaceBoxFrameParser.reset()
        _state.value = RaceBoxState.CONNECTING
        gatt = device.connectGatt(null, false, callback)
    }

    fun disconnect() {
        gatt?.close()
        gatt = null
        RaceBoxFrameParser.reset()
        _state.value = RaceBoxState.IDLE
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.value = RaceBoxState.ERROR
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _state.value = RaceBoxState.CONNECTED
                g.requestMtu(247) // DLE : évite le découpage des trames 88 octets
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _state.value = RaceBoxState.IDLE
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val service = g.getService(RaceBoxUuids.SERVICE) ?: return
            val tx = service.getCharacteristic(RaceBoxUuids.TX) ?: return
            g.setCharacteristicNotification(tx, true)
            val cccd = tx.getDescriptor(RaceBoxUuids.CCCD)
            if (cccd != null) {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(cccd)
            }
        }

        /** API ≤ 32 : la valeur est dans la caractéristique. */
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleNotification(characteristic.value ?: ByteArray(0))
        }

        /** API ≥ 33 : variante avec valeur explicite. */
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleNotification(value)
        }
    }

    private fun handleNotification(value: ByteArray) {
        val fixes = RaceBoxFrameParser.feed(value, elapsedOriginMs)
        if (fixes.isNotEmpty()) _fixes.value = fixes.last()
    }

    private object RaceBoxUuids {
        val SERVICE = java.util.UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val RX = java.util.UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val TX = java.util.UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val CCCD = java.util.UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
