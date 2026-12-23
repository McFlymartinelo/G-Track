package com.gtrack.diagnostic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DiagnosticPrivacyTest {
    @Test
    fun `le numero de chassis est masque`() {
        assertEquals("(masqué)", DiagnosticLog.maskPrivate("0902", "49 02 01 56 46 41"))
        assertEquals("41 00 BE", DiagnosticLog.maskPrivate("0100", "41 00 BE"))
        DiagnosticLog.recordPid("7E0", "0902", "490201564641", ok = true)
        assertFalse(DiagnosticLog.pids().any { it.lastResponse?.contains("5646") == true })
    }

    @Test
    fun `adresse Bluetooth tronquee`() {
        assertEquals("AA:BB:CC:**:**:**", DiagnosticReport.maskAddress("AA:BB:CC:11:22:33"))
    }
}
