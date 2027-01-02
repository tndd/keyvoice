package com.keyvoice.ime

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.ime.ime.DictationChunk
import com.keyvoice.ime.ime.DictationPhrase
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.ui.CandidateFlow
import com.keyvoice.ime.ime.ui.DeleteCandidateStrip
import com.keyvoice.ime.ime.ui.DictationChunkStrip
import com.keyvoice.ime.ime.ui.OnDemandCandidateStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** 候補の長押しが選択にならず、消すかの確認につながることを、候補の出る場所ごとに確かめる。 */
class DeleteCandidateUiTest {
    @get:Rule val compose = createComposeRule()
    private var held by mutableStateOf<String?>(null)
    private var chosen: String? = null
    private val words = listOf("ご変換", "誤変換").map { Candidate(it, "ごへんかん", 0, CandidateSource.CONVENTIONAL) }

    private fun holdAndCheck() {
        compose.onNodeWithText("ご変換").performTouchInput { longClick() }
        assertEquals("ご変換", held)
        assertNull(chosen)
        compose.onNodeWithText("誤変換").performClick()
        assertEquals("誤変換", chosen)
    }

    @Test fun typedStrip() {
        compose.setContent {
            MaterialTheme {
                OnDemandCandidateStrip({}, false, {}, ImeUiState(composingKana = "ごへんかん", candidates = words),
                    { chosen = it.text }, {}, { held = it.text })
            }
        }
        holdAndCheck()
    }

    @Test fun expandedList() {
        compose.setContent {
            MaterialTheme { CandidateFlow(words.mapIndexed { i, c -> i to c }, 0, { chosen = it.text }, onHold = { held = it.text }) }
        }
        holdAndCheck()
    }

    @Test fun dictationStrip() {
        val chunk = DictationChunk("ご変換", phrase = DictationPhrase(0, 3, "ごへんかん", words.map { it.text }))
        compose.setContent {
            MaterialTheme { DictationChunkStrip(chunk, false, {}, {}, {}, {}, { chosen = it }, {}, { held = it.text }) }
        }
        holdAndCheck()
    }

    @Test fun confirmationFitsNarrowScreen() {
        var deleted = 0
        var cancelled = 0
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(344.dp).testTag("strip")) {
                    DeleteCandidateStrip("とても長い候補の文字列が入っている場合の表示", { deleted++ }, { cancelled++ })
                }
            }
        }
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("delete.png").outputStream().use {
            compose.onNodeWithTag("strip").captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
        }
        compose.onNodeWithText("消す").performClick()
        compose.onNodeWithText("やめる").performClick()
        assertEquals(1 to 1, deleted to cancelled)
    }
}
