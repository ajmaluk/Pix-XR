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

    @Test fun commandAllowlistBlocksUnrestrictedShell() {
        assertTrue(PixBridge.isAllowedBridgeCommand("sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh"))
        assertTrue(PixBridge.isAllowedBridgeCommand("sh /data/app/~~abc/lib/arm64/libshizuku.so"))
        val validServerCmd = PixBridge.bridgeStartCommand("/data/app/~~xyz/in.uthakkan.pix-1/base.apk")
        assertTrue(PixBridge.isAllowedBridgeCommand(validServerCmd))
        assertFalse(PixBridge.isAllowedBridgeCommand("$validServerCmd; id"))
        assertFalse(PixBridge.isAllowedBridgeCommand("app_process -Djava.class.path=/data/app/../evil.apk /system/bin dev.kurucan.vision.PixBridgeServer </dev/null >/dev/null 2>&1 &"))
        assertFalse(PixBridge.isAllowedBridgeCommand("app_process -Djava.class.path=/tmp/evil.apk /system/bin dev.kurucan.vision.PixBridgeServer </dev/null >/dev/null 2>&1 &"))
        assertFalse(PixBridge.isAllowedBridgeCommand("sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh; rm -rf /"))
        assertFalse(PixBridge.isAllowedBridgeCommand("pm uninstall com.example.app"))
        assertFalse(PixBridge.isAllowedBridgeCommand("settings put global adb_enabled 0"))
        assertFalse(PixBridge.isAllowedBridgeCommand("input tap 500 500"))
        assertFalse(PixBridge.isAllowedBridgeCommand("echo $(whoami)"))
    }

    @Test fun recoveryGuidanceReflectsStateHonestly() {
        val ready = PixBridge.CapabilityReport(true, true, true, "SUPPORTED_INSTALLED", true, true, true, true, false, false)
        assertEquals(PixBridge.Backend.SHIZUKU_APP, ready.recommendedBackend)
        assertTrue(PixBridge.recoveryGuidance(ready).contains("Bridge ready"))

        val rebooted = ready.copy(shizukuRunning = false, shizukuPermission = false)
        assertTrue(PixBridge.recoveryGuidance(rebooted).contains("reboot"))

        val fresh = ready.copy(shizukuInstalled = false, shizukuRunning = false, shizukuPermission = false)
        assertTrue(PixBridge.recoveryGuidance(fresh).contains("TLS 1.3 + SPAKE2"))
    }
}
