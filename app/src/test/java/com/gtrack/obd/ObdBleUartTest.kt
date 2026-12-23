package com.gtrack.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdBleUartTest {
    private val notify = 0x10
    private val write = 0x08
    private val writeNoResponse = 0x04

    @Test
    fun `fff1 en reception et fff2 en ecriture`() {
        assertEquals("0000fff2" to "0000fff1",
            ObdBleConnector.chooseUart(listOf("0000fff1" to notify, "0000fff2" to writeNoResponse)))
    }

    @Test
    fun `boitier aux canaux inverses`() {
        assertEquals("0000fff1" to "0000fff2",
            ObdBleConnector.chooseUart(listOf("0000fff1" to write, "0000fff2" to notify)))
    }

    @Test
    fun `canal unique dans les deux sens`() {
        assertEquals("0000ffe1" to "0000ffe1",
            ObdBleConnector.chooseUart(listOf("0000ffe1" to (notify or writeNoResponse))))
    }

    @Test
    fun `service sans reception ignore`() {
        assertNull(ObdBleConnector.chooseUart(listOf("0000abcd" to write)))
    }

    @Test
    fun `reponse de la voiture reconnue malgre SEARCHING`() {
        assertTrue(isVehicleAnswer("SEARCHING...\r41 00 BE 3E A8 13\r\r>"))
        assertFalse(isVehicleAnswer("SEARCHING...\rUNABLE TO CONNECT\r\r>"))
        assertFalse(isVehicleAnswer(null))
    }

    @Test
    fun `adresse de reponse des calculateurs`() {
        assertEquals("7E8", ObdAlpinePidCatalog.responseAddress("7E0"))
        assertEquals("7E9", ObdAlpinePidCatalog.responseAddress("7E1"))
        assertEquals("760", ObdAlpinePidCatalog.responseAddress("740"))
        assertEquals("765", ObdAlpinePidCatalog.responseAddress("745"))
    }
}
