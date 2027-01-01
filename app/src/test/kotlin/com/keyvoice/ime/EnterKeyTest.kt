package com.keyvoice.ime

import android.view.inputmethod.EditorInfo
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.ime.EnterKey
import com.keyvoice.ime.ime.enterKey
import com.keyvoice.ime.ime.ui.qwertyHint
import org.junit.Assert.assertEquals
import org.junit.Test

class EnterKeyTest {
    @Test
    fun labelFollowsEditorAction() {
        assertEquals(EnterKey.SEARCH, enterKey(EditorInfo.IME_ACTION_SEARCH))
        assertEquals(EnterKey.SEND, enterKey(EditorInfo.IME_ACTION_SEND))
        assertEquals(EnterKey.NEWLINE, enterKey(EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(EnterKey.NEWLINE, enterKey(EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION))
    }

    @Test
    fun romajiLayoutOffersLongVowel() {
        assertEquals('ー', qwertyHint('h', KeyboardLayoutMode.QWERTY_JP))
        assertEquals('-', qwertyHint('h', KeyboardLayoutMode.QWERTY_EN))
    }
}
