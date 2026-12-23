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

    private fun withPoller(elm: FakeElm, block: suspend (ObdPriorityPoller) -> Unit) = runBlocking {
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
