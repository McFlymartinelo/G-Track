package com.gtrack.obd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdPriorityPollerTest {

    /** ELM327 simulé : seule la vitesse répond, le reste renvoie NO DATA. */
    private class FakeElm(@Volatile var ready: Boolean = true) : ObdConnector {
        override val connectionState = MutableStateFlow(ObdConnectionState.CONNECTED)
        override val isReady: Boolean get() = ready
        val sent = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun bindDeviceAddress(address: String) = Unit
        override fun connect() = Unit
        override fun disconnect() = Unit
        override suspend fun sendCommand(command: String): String? {
            sent.add(command)
            return when {
                !ready -> null
                command.startsWith("ATSH") -> "OK\r\r>"
                command == "221102" -> "6211022710\r\r>"
                else -> "NO DATA\r\r>"
            }
        }
    }

    private fun withPoller(elm: ObdConnector, block: suspend (ObdPriorityPoller) -> Unit) = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val poller = ObdPriorityPoller(elm, scope, ObdPollConfig(cyclePeriodMs = 10L))
        val metrics = ObdAlpinePidCatalog.allMetricKeys()
        poller.configure(metrics, metrics)
        poller.startSession()
        poller.start()
        try {
            withTimeout(10_000L) { block(poller) }
        } finally {
            poller.stop()
            scope.cancel()
        }
    }

    @Test
    fun `une commande se termine par un seul retour chariot`() {
        assertEquals("221102\r", elmCommandLine("221102"))
        assertEquals("ATZ\r", elmCommandLine("ATZ\r"))
    }

    @Test
    fun `la fraicheur est publiee sous la cle lue par les ecrans`() = withPoller(FakeElm()) { poller ->
        val snapshot = poller.snapshot.first { it.cycleIndex >= 5 }
        assertEquals(MetricStatus.FRESH, snapshot.statusOf("speed"))
        assertTrue(snapshot.values.speedKmh != null)
        assertEquals(MetricStatus.UNSUPPORTED, snapshot.statusOf("rpm"))
    }

    /** Voiture simulée : l'ELM327 ne transmet que les réponses de l'adresse écoutée (ATCRA). */
    private class FakeAlpine : ObdConnector {
        override val connectionState = MutableStateFlow(ObdConnectionState.CONNECTED)
        private var header = "7DF"
        private var listening = "7E8"
        private val ecus = mapOf(
            "7E0" to ("7E8" to mapOf("221201" to "0140", "22111F" to "96", "221278" to "02BC")),
            "7E1" to ("7E9" to mapOf("2220A1" to "0140")),
            "745" to ("765" to mapOf("228010" to "012C", "228011" to "46"))
        )
        override fun bindDeviceAddress(address: String) = Unit
        override fun connect() = Unit
        override fun disconnect() = Unit
        override suspend fun sendCommand(command: String): String {
            if (command.startsWith("ATSH")) { header = command.drop(4); return "OK\r\r>" }
            if (command.startsWith("ATCRA")) { listening = command.drop(5); return "OK\r\r>" }
            val (address, values) = ecus[header] ?: return "NO DATA\r\r>"
            val data = values[command]?.takeIf { address == listening } ?: return "NO DATA\r\r>"
            return "62${command.drop(2)}$data\r\r>"
        }
    }

    @Test
    fun `moteur, boite et pneus sont lus sur leurs calculateurs respectifs`() = withPoller(FakeAlpine()) { poller ->
        val values = poller.snapshot.first { it.cycleIndex >= 11 }.values
        assertEquals(4000, values.rpm)
        assertEquals(100f, values.oilTempC!!, 0.1f)
        assertEquals(3.5f, values.oilPressureBar!!, 0.01f)
        assertEquals(80f, values.gearboxOilTempC!!, 0.1f)
        assertEquals(2.25f, values.tirePressureFLBar!!, 0.01f)
        assertEquals(40f, values.tireTempFLC!!, 0.1f)
    }

    @Test
    fun `aucune requete ni PID desactive pendant l'initialisation`() {
        val elm = FakeElm(ready = false)
        withPoller(elm) { poller ->
            delay(500)
            assertTrue(elm.sent.isEmpty())
            elm.ready = true
            val snapshot = poller.snapshot.first { it.cycleIndex >= 1 }
            assertEquals(0, snapshot.disabledCount)
            assertEquals(MetricStatus.FRESH, snapshot.statusOf("speed"))
        }
    }
}
