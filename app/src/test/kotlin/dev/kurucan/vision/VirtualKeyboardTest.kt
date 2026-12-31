package dev.kurucan.vision

import dev.kurucan.vision.VirtualKeyboard.KeyAction
import dev.kurucan.vision.VirtualKeyboard.Language
import dev.kurucan.vision.VirtualKeyboard.Output
import dev.kurucan.vision.VirtualKeyboard.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualKeyboardTest {
    @Test fun englishShiftSymbolsBackspaceSpaceEnterWork() {
        val kb = VirtualKeyboard()
        assertEquals(Language.EN, kb.language)
        val rows = kb.rows()
        assertEquals("q", rows[0][0].label)

        assertEquals(Output.StateChanged, kb.press(VirtualKeyboard.KeyDef("↑", KeyAction.SHIFT)))
        assertEquals("Q", kb.rows()[0][0].label)
        assertEquals(Output.Text("Q"), kb.press(kb.rows()[0][0]))
        assertFalse(kb.shifted) // auto-unshifts after one uppercase char

        assertEquals(Output.Space, kb.press(VirtualKeyboard.KeyDef("Space", KeyAction.SPACE)))
        assertEquals("Q ", kb.preview)
        assertEquals(Output.Backspace, kb.press(VirtualKeyboard.KeyDef("⌫", KeyAction.BACKSPACE)))
        assertEquals("Q", kb.preview)

        assertEquals(Output.StateChanged, kb.press(VirtualKeyboard.KeyDef("123", KeyAction.TOGGLE_SYM)))
        assertEquals(Page.SYMBOLS, kb.page)
        assertEquals("1", kb.rows()[0][0].label)

        assertEquals(Output.Enter, kb.press(VirtualKeyboard.KeyDef("↵", KeyAction.ENTER)))
        assertEquals("", kb.preview)
    }

    @Test fun malayalamPathEmitsRealUnicodeAndSwitchesBack() {
        val kb = VirtualKeyboard()
        kb.press(VirtualKeyboard.KeyDef("ML", KeyAction.TOGGLE_LANG))
        assertEquals(Language.ML, kb.language)
        val mlRows = kb.rows()
        assertEquals("അ", mlRows[0][0].text)
        assertEquals(Output.Text("അ"), kb.press(mlRows[0][0]))
        assertEquals(Output.Text("ക"), kb.press(mlRows[1][0]))
        assertEquals("അക", kb.preview)

        kb.press(VirtualKeyboard.KeyDef("EN", KeyAction.TOGGLE_LANG))
        assertEquals(Language.EN, kb.language)
    }

    @Test fun twoHandCooldownTracksHandsIndependently() {
        val kb = VirtualKeyboard()
        assertTrue(kb.allowHandTap(0, 1000L))
        // Hand 1 can type immediately while hand 0 is cooling down
        assertTrue(kb.allowHandTap(1, 1010L))
        // Hand 0 duplicate bounce rejected
        assertFalse(kb.allowHandTap(0, 1050L))
        // After cooldown both work again
        assertTrue(kb.allowHandTap(0, 1200L))
    }
}
