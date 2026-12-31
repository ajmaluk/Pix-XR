package dev.kurucan.vision

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class NewFeaturesTest {
    @Test fun depthOcclusionMathAndStatusAreHonest() {
        assertEquals(DepthOcclusion.Status.UNSUPPORTED, DepthOcclusion.resolveStatus(true, false, true, false))
        assertEquals(DepthOcclusion.Status.THERMAL_PAUSED, DepthOcclusion.resolveStatus(true, true, true, true))
        assertEquals(DepthOcclusion.Status.ACTIVE, DepthOcclusion.resolveStatus(true, true, true, false))
        assertTrue(DepthOcclusion.shouldOcclude(panelDistM = 2.0f, depthSampleM = 1.2f))
        assertFalse(DepthOcclusion.shouldOcclude(panelDistM = 2.0f, depthSampleM = 2.2f))
        assertFalse(DepthOcclusion.shouldOcclude(panelDistM = 2.0f, depthSampleM = Float.NaN))
        assertTrue(DepthOcclusion.occlusionAlpha(2.0f, 1.0f) < 0.4f)
        assertEquals(1f, DepthOcclusion.occlusionAlpha(1.0f, 2.0f), 1e-4f)
    }

    @Test fun spatialAnchorStoreRoundTripsAndBounds() {
        val store = SpatialAnchorStore(maxAnchors = 2)
        store.put(SpatialAnchorStore.AnchorRecord("a1", "Desk", "com.a/A", "App A", 0.1f, 0.2f, -2.0f, 0f, 0f, 1f, 2f, 100L))
        store.put(SpatialAnchorStore.AnchorRecord("a2", "Wall|1", "com.b/B", "App B", -1f, 0f, -2.5f, 20f, 5f, 1.1f, 2.5f, 200L))
        val raw = store.serialize()
        val loaded = SpatialAnchorStore(maxAnchors = 2).apply { loadFrom(raw) }
        assertEquals(2, loaded.count())
        assertEquals("Wall_1", loaded.get("a2")?.name)
        assertEquals(-2.5f, loaded.get("a2")!!.z, 1e-4f)
        // Inserting a 3rd evicts oldest ("a1").
        loaded.put(SpatialAnchorStore.AnchorRecord("a3", "Sofa", "com.c/C", "App C", 0f, 0f, -3f, 0f, 0f, 1f, 3f, 300L))
        assertNull(loaded.get("a1"))
        assertNotNull(loaded.get("a3"))
    }

    @Test fun sphereRendererProducesValidUnitRadiusMeshes() {
        for (proj in SphereRenderer.Projection.entries) {
            val mesh = SphereRenderer.buildMesh(proj, stacks = 8, slices = 16)
            assertEquals(8 * 16 * 6, mesh.indices.size)
            val vertCount = mesh.vertices.size / 5
            for (i in 0 until vertCount) {
                val x = mesh.vertices[i * 5]
                val y = mesh.vertices[i * 5 + 1]
                val z = mesh.vertices[i * 5 + 2]
                val u = mesh.vertices[i * 5 + 3]
                val v = mesh.vertices[i * 5 + 4]
                assertEquals(1f, sqrt(x * x + y * y + z * z), 1e-3f)
                assertTrue(u in 0f..1f && v in 0f..1f)
            }
            for (idx in mesh.indices) assertTrue(idx.toInt() in 0 until vertCount)
        }
    }

    @Test fun notificationsPanelDedupesAndTracksUnread() {
        val np = NotificationsPanel(maxItems = 3)
        np.post(NotificationsPanel.Kind.BRIDGE, "Connected", nowMs = 1000L)
        np.post(NotificationsPanel.Kind.BRIDGE, "Connected", nowMs = 1500L) // deduped
        assertEquals(1, np.unreadCount())
        np.post(NotificationsPanel.Kind.THERMAL, "Warm", nowMs = 2000L)
        np.post(NotificationsPanel.Kind.MEDIA, "Saved shot", nowMs = 3000L)
        np.post(NotificationsPanel.Kind.WINDOW, "Opened", nowMs = 4000L)
        assertEquals(3, np.list().size)
        np.markAllRead()
        assertEquals(0, np.unreadCount())
        np.clear()
        assertTrue(np.list().isEmpty())
    }

    @Test fun browserPolishAndVoiceRouterEnMlWork() {
        assertTrue(BrowserPolish.isBrowserComponent("com.android.chrome/com.google.android.apps.chrome.Main"))
        assertFalse(BrowserPolish.isBrowserComponent("in.org.npci.upiapp/.HomeActivity"))
        assertEquals(3, BrowserPolish.SIZE_PRESETS.size)

        assertEquals(VoiceCommandRouter.Command.OpenBrowser, VoiceCommandRouter.route("open chrome"))
        assertEquals(VoiceCommandRouter.Command.OpenBrowser, VoiceCommandRouter.route("ക്രോം തുറക്കുക"))
        assertEquals(VoiceCommandRouter.Command.ToggleCinema, VoiceCommandRouter.route("സിനിമ"))
        assertEquals(VoiceCommandRouter.Command.ToggleKeyboard, VoiceCommandRouter.route("കീബോർഡ്"))
        assertEquals(VoiceCommandRouter.Command.Recenter, VoiceCommandRouter.route("റീസെന്റർ"))
        assertEquals(VoiceCommandRouter.Command.CloseFocused, VoiceCommandRouter.route("അടക്കുക"))
        assertEquals(VoiceCommandRouter.Command.Screenshot, VoiceCommandRouter.route("take screenshot"))
        assertEquals(VoiceCommandRouter.Command.Unknown, VoiceCommandRouter.route("blah blah"))
    }

    @Test fun controllerPresetsAndConnectHooksBehaveProperly() {
        assertEquals(
            AccessibilityAndController.ControllerAction.SUMMON_FOCUSED,
            AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_X, isGamepad = true, preset = AccessibilityAndController.ControllerPreset.ONE_HANDED),
        )
        assertEquals(
            AccessibilityAndController.ControllerAction.SCREENSHOT,
            AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_R1, isGamepad = true, preset = AccessibilityAndController.ControllerPreset.GAMEPAD_PRO),
        )
        assertEquals(ConnectHooks.Status.NOT_IMPLEMENTED_FUTURE, ConnectHooks.currentStatus)
        assertTrue(object : ConnectHooks.LocalDiscoveryHook {}.isAllowedEndpoint("127.0.0.1", 40000))
        assertFalse(object : ConnectHooks.LocalDiscoveryHook {}.isAllowedEndpoint("8.8.8.8", 40000))
    }
}
