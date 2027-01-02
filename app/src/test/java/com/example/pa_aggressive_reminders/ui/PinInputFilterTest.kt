package com.example.pa_aggressive_reminders.ui

import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.ui.text.TextRange
import com.example.pa_aggressive_reminders.security.PinPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class PinInputFilterTest {

    @Test
    fun enterDoesNothing() {
        for (allowPaste in listOf(true, false)) {
            for (lineBreak in listOf("\n", "\r", "\r\n", "\u2028")) {
                assertEquals("Ab1!", edit("Ab1!", allowPaste) { append(lineBreak) }.text)
                assertEquals("Ab1!", edit("Ab1!", allowPaste) { replace(0, length, lineBreak) }.text)
            }
        }
    }

    @Test
    fun pastedTextGoesInWithoutItsLineBreaks() {
        val pasted = "Ab1!\r\ncd\n"
        val state = edit("xy", allowPaste = true) {
            insert(1, pasted)
            placeCursorBeforeCharAt(1 + pasted.length)
        }
        assertEquals("xAb1!cdy", state.text)
        assertEquals(TextRange(7), state.selection)
    }

    @Test
    fun otherUnsupportedSymbolsStayForTheErrorMessage() {
        assertEquals("a b\t−", edit("", allowPaste = true) { append("a b\t−") }.text)
    }

    @Test
    fun currentPinTakesOneSymbolAtATime() {
        assertEquals("Ab", edit("A", allowPaste = false) { append("b") }.text)
        assertEquals("A", edit("A", allowPaste = false) { append("b1") }.text)
        assertEquals("A", edit("A", allowPaste = false) { append("b\n") }.text)
        assertEquals("", edit("Ab1!", allowPaste = false) { delete(0, length) }.text)
    }

    @Test
    fun hugePasteIsRejectedAsAWhole() {
        val longest = "x".repeat(PinPolicy.MAX_INPUT_LENGTH)
        assertEquals(longest, edit("", allowPaste = true) { append("$longest\n") }.text)
        assertEquals("", edit("", allowPaste = true) { append("${longest}x") }.text)
    }

    /** The field after an [edit] by the user. */
    private fun edit(text: String, allowPaste: Boolean, edit: TextFieldBuffer.() -> Unit): TextFieldState {
        val state = TextFieldState(text)
        state.edit {
            edit()
            with(pinInputFilter(allowPaste)) { transformInput() }
        }
        return state
    }
}
