package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixBridgeTest {
    @Test fun pairingCodeValidationAcceptsSixDigitsOnly() {
        assertEquals("123456", PixBridge.validatePairingCode("123456"))
        assertEquals("123456", PixBridge.validatePairingCode("123 456"))
        assertEquals("123456", PixBridge.validatePairingCode("123-456"))
        assertNull(PixBridge.validatePairingCode("12345"))
        assertNull(PixBridge.validatePairingCode("1234567"))
        assertNull(PixBridge.validatePairingCode("12ab56"))
    }

    @Test fun clipboardSixDigitExtractionIsStrict() {
        assertEquals("654321", PixBridge.extractExactSixDigits("654321"))
        assertEquals("654321", PixBridge.extractExactSixDigits(" 654 321 "))
        assertEquals("654321", PixBridge.extractExactSixDigits("654-321"))
        assertNull(PixBridge.extractExactSixDigits("code is 654321"))
        assertNull(PixBridge.extractExactSixDigits("12345"))
        assertNull(PixBridge.extractExactSixDigits("1234567"))
        assertNull(PixBridge.extractExactSixDigits(null))
    }

    @Test fun loopbackHostPolicyRejectsNonLoopbackAddresses() {
        assertTrue(PixBridge.isAllowedLoopbackHost("127.0.0.1"))
        assertTrue(PixBridge.isAllowedLoopbackHost("localhost"))
        assertTrue(PixBridge.isAllowedLoopbackHost("::1"))
        assertTrue(PixBridge.isAllowedLoopbackHost("[::1]"))
        assertFalse(PixBridge.isAllowedLoopbackHost("192.168.1.5"))
        assertFalse(PixBridge.isAllowedLoopbackHost("8.8.8.8"))
        assertFalse(PixBridge.isAllowedLoopbackHost("example.com"))
        assertFalse(PixBridge.isAllowedLoopbackHost(""))
        assertTrue(PixBridge.isValidPort(37123))
        assertFalse(PixBridge.isValidPort(80))
        assertFalse(PixBridge.isValidPort(70000))
    }

    @Test fun commandAllowlistAllowsOnlyPixBridgeServer() {
        val validServerCmd = PixBridge.bridgeStartCommand("/data/app/~~xyz/in.uthakkan.pix-1/base.apk")
        assertTrue(PixBridge.isAllowedBridgeCommand(validServerCmd))
        assertFalse(PixBridge.isAllowedBridgeCommand("sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh"))
        assertFalse(PixBridge.isAllowedBridgeCommand("sh /data/app/~~abc/lib/arm64/libshizuku.so"))
        assertFalse(PixBridge.isAllowedBridgeCommand("$validServerCmd; id"))
        assertFalse(PixBridge.isAllowedBridgeCommand("app_process -Djava.class.path=/data/app/../evil.apk /system/bin dev.kurucan.vision.PixBridgeServer </dev/null >/dev/null 2>&1 &"))
        assertFalse(PixBridge.isAllowedBridgeCommand("app_process -Djava.class.path=/tmp/evil.apk /system/bin dev.kurucan.vision.PixBridgeServer </dev/null >/dev/null 2>&1 &"))
        assertFalse(PixBridge.isAllowedBridgeCommand("pm uninstall com.example.app"))
        assertFalse(PixBridge.isAllowedBridgeCommand("settings put global adb_enabled 0"))
        assertFalse(PixBridge.isAllowedBridgeCommand("input tap 500 500"))
        assertFalse(PixBridge.isAllowedBridgeCommand("echo $(whoami)"))
    }

    @Test fun shortStatusAndRecommendedPageMatchState() {
        val ready = PixBridge.CapabilityReport(
            bridgeReady = true,
            bridgePaired = true,
            arCoreStatus = "SUPPORTED_INSTALLED",
            cameraPermission = true,
            developerOptionsEnabled = true,
            wirelessDebuggingEnabled = true,
            keystoreIdentityPresent = true,
            hasInternetPermission = true,
            notificationsAllowed = true,
        )
        assertTrue(PixBridge.shortStatusHint(ready).contains("active"))
        assertEquals(11, PixBridge.nextRecommendedPage(ready))

        val noCam = ready.copy(cameraPermission = false)
        assertEquals(1, PixBridge.nextRecommendedPage(noCam))

        val noNotif = ready.copy(notificationsAllowed = false)
        assertEquals(2, PixBridge.nextRecommendedPage(noNotif))

        val noBridge = ready.copy(bridgeReady = false)
        assertEquals(3, PixBridge.nextRecommendedPage(noBridge))

        val wifiOff = ready.copy(bridgeReady = false, wirelessDebuggingEnabled = false)
        assertTrue(PixBridge.shortStatusHint(wifiOff).contains("Wireless Debugging"))
    }
}
