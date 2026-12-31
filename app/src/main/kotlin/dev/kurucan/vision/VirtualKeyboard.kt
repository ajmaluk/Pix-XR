package dev.kurucan.vision

/**
 * Pure Kotlin virtual keyboard model supporting English (QWERTY + symbols) and
 * Malayalam (Unicode vowel/consonant/matra path), with per-hand tap cooldown for two-hand typing.
 */
class VirtualKeyboard {
    enum class Language { EN, ML }
    enum class Page { ALPHA, SYMBOLS }
    enum class KeyAction { TEXT, BACKSPACE, SPACE, ENTER, SHIFT, TOGGLE_LANG, TOGGLE_SYM, CLOSE }

    data class KeyDef(
        val label: String,
        val action: KeyAction = KeyAction.TEXT,
        val text: String = label,
        val widthUnits: Float = 1f,
    )

    var language: Language = Language.EN
        private set
    var page: Page = Page.ALPHA
        private set
    var shifted: Boolean = false
        private set
    var preview: String = ""
        private set

    private val lastTapMs = LongArray(2) { -COOLDOWN_MS }

    /** Returns true if hand [handIndex] (0 or 1) is allowed to trigger a key press right now. */
    fun allowHandTap(handIndex: Int, nowMs: Long): Boolean {
        val idx = handIndex.coerceIn(0, 1)
        if (nowMs - lastTapMs[idx] < COOLDOWN_MS) return false
        lastTapMs[idx] = nowMs
        return true
    }

    fun rows(): List<List<KeyDef>> = when {
        page == Page.SYMBOLS -> listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { KeyDef(it) },
            listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/").map { KeyDef(it) },
            listOf("!", "\"", "'", ":", ";", ",", ".", "?", "_").map { KeyDef(it) } + KeyDef("⌫", KeyAction.BACKSPACE, widthUnits = 1.4f),
            bottomRow(),
        )
        language == Language.ML -> listOf(
            listOf("അ", "ആ", "ഇ", "ഈ", "ഉ", "ഊ", "എ", "ഏ", "ഐ", "ഒ", "ഓ").map { KeyDef(it) },
            listOf("ക", "ഖ", "ഗ", "ഘ", "ച", "ജ", "ഞ", "ട", "ഡ", "ണ").map { KeyDef(it) },
            listOf("ത", "ദ", "ധ", "ന", "പ", "ബ", "ഭ", "മ", "യ", "ര", "ല").map { KeyDef(it) },
            listOf("വ", "ശ", "സ", "ഹ", "ാ", "ി", "ീ", "ു", "ൂ", "െ", "്").map { KeyDef(it) } + KeyDef("⌫", KeyAction.BACKSPACE, widthUnits = 1.4f),
            bottomRow(),
        )
        else -> {
            fun ch(c: String) = if (shifted) c.uppercase() else c
            listOf(
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map { KeyDef(ch(it)) },
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map { KeyDef(ch(it)) },
                listOf(KeyDef(if (shifted) "⇧" else "↑", KeyAction.SHIFT, widthUnits = 1.4f)) +
                    listOf("z", "x", "c", "v", "b", "n", "m").map { KeyDef(ch(it)) } +
                    listOf(KeyDef("⌫", KeyAction.BACKSPACE, widthUnits = 1.4f)),
                bottomRow(),
            )
        }
    }

    private fun bottomRow(): List<KeyDef> = listOf(
        KeyDef(if (page == Page.SYMBOLS) "ABC" else "123", KeyAction.TOGGLE_SYM, widthUnits = 1.4f),
        KeyDef(if (language == Language.EN) "ML" else "EN", KeyAction.TOGGLE_LANG, widthUnits = 1.3f),
        KeyDef("Space", KeyAction.SPACE, text = " ", widthUnits = 4.0f),
        KeyDef("↵", KeyAction.ENTER, widthUnits = 1.4f),
        KeyDef("✕", KeyAction.CLOSE, widthUnits = 1.1f),
    )

    sealed class Output {
        data class Text(val value: String) : Output()
        data object Backspace : Output()
        data object Space : Output()
        data object Enter : Output()
        data object Close : Output()
        data object StateChanged : Output()
    }

    fun press(key: KeyDef): Output = when (key.action) {
        KeyAction.TEXT -> {
            preview = (preview + key.text).takeLast(MAX_PREVIEW_CHARS)
            if (language == Language.EN && page == Page.ALPHA && shifted) shifted = false
            Output.Text(key.text)
        }
        KeyAction.SPACE -> {
            preview = (preview + " ").takeLast(MAX_PREVIEW_CHARS)
            Output.Space
        }
        KeyAction.BACKSPACE -> {
            if (preview.isNotEmpty()) preview = preview.dropLast(1)
            Output.Backspace
        }
        KeyAction.ENTER -> {
            preview = ""
            Output.Enter
        }
        KeyAction.SHIFT -> {
            shifted = !shifted
            Output.StateChanged
        }
        KeyAction.TOGGLE_LANG -> {
            language = if (language == Language.EN) Language.ML else Language.EN
            page = Page.ALPHA
            shifted = false
            Output.StateChanged
        }
        KeyAction.TOGGLE_SYM -> {
            page = if (page == Page.ALPHA) Page.SYMBOLS else Page.ALPHA
            Output.StateChanged
        }
        KeyAction.CLOSE -> Output.Close
    }

    fun clearPreview() {
        preview = ""
    }

    companion object {
        const val COOLDOWN_MS = 160L
        const val MAX_PREVIEW_CHARS = 32
    }
}
