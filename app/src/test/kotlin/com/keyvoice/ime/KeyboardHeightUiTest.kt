package com.keyvoice.ime

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.ime.CorrectionSession
import com.keyvoice.ime.ime.ImeController
import com.keyvoice.ime.ime.ui.FlickKeyboard
import com.keyvoice.ime.ime.ui.NumpadKeyboard
import com.keyvoice.ime.ime.ui.QwertyKeyboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 配列を切り替えてもキーボードの高さが変わらないことを確かめる。 */
@RunWith(RobolectricTestRunner::class)
class KeyboardHeightUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyLayoutHasTheSameHeight() {
        var scale by mutableFloatStateOf(1f)
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val edits = CorrectionSession(ImeController(converter, scope), converter, scope,
            { _, _, _ -> emptyList() }, { _, _ -> null }, {})
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.testTag("kana")) {
                    FlickKeyboard(hasComposing = false, heightScale = scale, onFlickChar = {}, onDirectText = {},
                        flickDistanceDp = 20, onCycleModifier = {}, onBackspace = {}, onMoveCursor = { _, _ -> },
                        onSpace = {}, edits = edits, onEnter = {}, onCycleLayout = {}, onSwitchNumpad = {},
                        onOpenQuickMenu = {}, onUndo = {})
                }
                Box(Modifier.testTag("number")) {
                    NumpadKeyboard(heightScale = scale, onDirectText = {}, onBackspace = {}, onMoveCursor = { _, _ -> },
                        onSpace = {}, onEnter = {}, onBackToKana = {}, onOpenQuickMenu = {}, onUndo = {})
                }
                for ((tag, layout, split) in listOf(
                    Triple("english", KeyboardLayoutMode.QWERTY_EN, false),
                    Triple("romaji", KeyboardLayoutMode.QWERTY_JP, false),
                    Triple("split", KeyboardLayoutMode.QWERTY_EN, true),
                )) Box(Modifier.testTag(tag)) {
                    QwertyKeyboard(layoutMode = layout, splitMode = split, shiftActive = false, hasComposing = false,
                        heightScale = scale, flickDistanceDp = 20, englishSwipeEnabled = true, onQwertyChar = {},
                        onEnglishSwipe = { _, _ -> }, onDirectText = {}, onBackspace = {}, onSpace = {}, edits = edits,
                        onEnter = {}, onShift = {}, onCycleLayout = {}, onSwitchNumpad = {}, onOpenQuickMenu = {},
                        onUndo = {})
                }
            }
        }
        // 設定の75%・100%・130%にあたる倍率。
        for (value in listOf(0.9f, 1.2f, 1.56f)) {
            scale = value
            compose.waitForIdle()
            fun height(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().size.height
            val kana = height("kana")
            for (tag in listOf("number", "english", "romaji", "split")) assertEquals("$tag×$value", kana, height(tag))
        }
    }
}
