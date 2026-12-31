package com.keyvoice.ime

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.ime.ime.ui.VoicePanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VoicePanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowDockOffersIndependentActionsAndSelectableAlternatives() {
        val state = mutableStateOf<VoiceSessionState>(
            VoiceSessionState.Listening("きしゃがきた", 0.5f, true, 1, List(32) { it / 32f }))
        val actions = mutableListOf<String>()
        compose.setContent {
            VoicePanel(
                voiceState = state.value, lastVoiceInsert = null, asrReady = true,
                asrModelName = "長いモデル名での表示を確認", isDockMode = true,
                onStartVoice = {}, onStopVoice = { actions.add("send") },
                onReviewVoice = { actions.add("review") },
                onStopVoiceAndPolish = { actions.add("convert") },
                onCancelVoice = {}, onTogglePolishLastVoice = {}, onBackspace = {},
                onEnter = {}, onBackToKeyboard = {}, onOpenSettings = {},
                modifier = Modifier.size(248.dp, 244.dp),
            )
        }
        fun tap(text: String) = compose.onNodeWithText(text).assertIsDisplayed().performClick()
        tap("送信")
        tap("変換")
        tap("停止して確認")
        state.value = VoiceSessionState.Review("きしゃがきた", null) { actions.add(it ?: "generate") }
        tap("変換")
        state.value = VoiceSessionState.Review("きしゃがきた", listOf("記者が来た", "汽車が来た")) {
            actions.add(checkNotNull(it))
        }
        tap("汽車が来た")
        tap("原文を送信")
        assertEquals(listOf("send", "convert", "review", "generate", "汽車が来た", "きしゃがきた"), actions)
    }
}
