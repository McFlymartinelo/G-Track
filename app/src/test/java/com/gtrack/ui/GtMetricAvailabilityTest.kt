package com.gtrack.ui

import com.gtrack.obd.MetricStatus
import com.gtrack.obd.ObdAlpinePidCatalog
import com.gtrack.obd.ObdPollSnapshot
import com.gtrack.ui.gtrack.GtMetricAvailability
import com.gtrack.ui.gtrack.GtWidgets
import com.gtrack.widgets.WidgetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GtMetricAvailabilityTest {

    @Test
    fun `une mesure jamais recue est absente et non nulle`() {
        val live = GtMetricAvailability(ObdPollSnapshot(), nowMs = 1_000L)
        assertTrue(live.isMissing(WidgetType.OIL_PRESSURE))
        assertEquals(MetricStatus.FRESH, live.statusOf(WidgetType.DELTA_CHRONO))
        assertEquals(MetricStatus.FRESH, GtMetricAvailability().statusOf(WidgetType.OIL_PRESSURE))
    }

    @Test
    fun `une liaison coupee rend les valeurs anciennes`() {
        val snapshot = ObdPollSnapshot(status = mapOf("speed" to MetricStatus.FRESH), lastCycleAtEpochMs = 1_000L)
        assertEquals(MetricStatus.FRESH, GtMetricAvailability(snapshot, 2_000L).statusOf(WidgetType.SPEED))
        assertEquals(MetricStatus.STALE, GtMetricAvailability(snapshot, 60_000L).statusOf(WidgetType.SPEED))
    }

    @Test
    fun `les tuiles par defaut correspondent a des mesures interrogees`() {
        val polled = ObdAlpinePidCatalog.allMetricKeys()
        (GtWidgets.defaultPage1() + GtWidgets.defaultPage2()).forEach { type ->
            GtMetricAvailability.metricKeys(type).forEach { assertTrue("$type / $it", it in polled) }
        }
    }
}
