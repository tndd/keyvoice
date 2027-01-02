package com.keyvoice.ime

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ime.ime.DictationChunk
import com.keyvoice.ime.ime.DictationRewrite
import com.keyvoice.ime.ime.Suspect
import com.keyvoice.ime.ime.ui.DictationChunkStrip
import com.keyvoice.ime.ime.ui.DictationVariantsPanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 気になる語の印と、その語だけを直す行を、幅の狭い画面で確かめる。 */
class DictationSuspectUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun guessesAreShownApartFromVariants() {
        val chunk = DictationChunk("きぼどの設定", open = true, variants = listOf("規模の設定"), guesses = listOf("キーボードの設定"))
        var chosen = ""
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(344.dp).testTag("dictation")) {
                    DictationVariantsPanel(chunk, { chosen = it }, {}, Modifier.height(280.dp))
                }
            }
        }
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("guesses.png").outputStream().use {
            compose.onNodeWithTag("dictation").captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
        }
        compose.onNodeWithText("もしかして", substring = true).assertExists()
        compose.onNodeWithText("キーボードの設定").performClick()
        assertEquals("キーボードの設定", chosen)
    }

    @Test fun marksWordAndReplacesOnlyIt() {
        val text = "今回の件については、それ意外の方法も検討したいと思います。"
        val at = text.indexOf("意外")
        val chunk = DictationChunk(text, open = true, variants = emptyList(),
            suspects = listOf(Suspect(at, at + 2, "以外")), rewrite = DictationRewrite(text, "整えた文"))
        var chosen = ""
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(344.dp).testTag("dictation")) {
                    DictationChunkStrip(chunk, false, {}, {}, {}, {}, {}, {})
                    DictationVariantsPanel(chunk, { chosen = it }, {}, Modifier.height(240.dp))
                }
            }
        }
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        dir.resolve("suspects.png").outputStream().use {
            compose.onNodeWithTag("dictation").captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
        }
        compose.onNodeWithText("この語だけ直す", substring = true).performClick()
        assertEquals("今回の件については、それ以外の方法も検討したいと思います。", chosen)
    }
}
