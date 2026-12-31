package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PairingDialogParserTest {
    @Test fun parsesStockAndroidWirelessDebuggingDialog() {
        val nodes = listOf(
            "Pair with device",
            "Wi-Fi pairing code",
            "482913",
            "IP address & Port",
            "192.168.1.42:37845",
            "Cancel",
        )
        val match = PairingDialogParser.parse(nodes)
        assertNotNull(match)
        assertEquals("482913", match!!.code)
        assertEquals(37845, match.port)
    }

    @Test fun parsesOneUiSpacedCodeAndIpv6Port() {
        val nodes = listOf(
            "Pair device with pairing code",
            "Wi-Fi pairing code",
            "739 204",
            "IP address and port",
            "[::1]:41235",
        )
        val match = PairingDialogParser.parse(nodes)
        assertNotNull(match)
        assertEquals("739204", match!!.code)
        assertEquals(41235, match.port)
    }

    @Test fun returnsCodeWithNullPortWhenEndpointLabelPresentForMdnsFallback() {
        val nodes = listOf(
            "Pair device with pairing code",
            "Wi-Fi pairing code",
            "112233",
            "IP address & Port",
            "Unavailable",
        )
        val match = PairingDialogParser.parse(nodes)
        assertNotNull(match)
        assertEquals("112233", match!!.code)
        assertNull(match.port)
    }

    @Test fun rejectsUnrelatedSettingsScreens() {
        assertNull(PairingDialogParser.parse(listOf("Bluetooth", "Pair new device", "123456")))
        assertNull(PairingDialogParser.parse(listOf("Screen lock", "Enter PIN", "654321")))
        assertNull(PairingDialogParser.parse(listOf("Wi-Fi", "IP address", "192.168.1.10", "123456")))
        assertNull(PairingDialogParser.parse(listOf("About phone", "Build number", "123456")))
    }

    @Test fun rejectsInvalidOrLongerNumbersAndOutOfRangePorts() {
        assertNull(
            PairingDialogParser.parse(
                listOf("Wi-Fi pairing code", "12345678", "IP address & Port", "192.168.1.2:80"),
            ),
        )
        val match = PairingDialogParser.parse(
            listOf("Wi-Fi pairing code", "556677", "IP address & Port", "192.168.1.2:80"),
        )
        assertNotNull(match)
        assertEquals("556677", match!!.code)
        assertNull(match.port)
    }
}
