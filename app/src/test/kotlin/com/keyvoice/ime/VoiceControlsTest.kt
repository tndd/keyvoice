package com.keyvoice.ime

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.ui.SettingsTab
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 設定画面の個人辞書が、アプリ本体の辞書を読む。
@Config(application = KeyVoiceApp::class)
@RunWith(RobolectricTestRunner::class)
class VoiceControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun speechOptionsAreIndependentAndHeightUsesFullSizePreview() {
        val settings = mutableStateOf(KeyVoiceSettings())
        var preview = false
        compose.setContent {
            MaterialTheme {
                SettingsTab(settings.value, { settings.value = it(settings.value) }, { preview = true })
            }
        }
        fun toggle(title: String) {
            compose.onNodeWithContentDescription(title)
                .performScrollTo().performClick()
        }
        assertFalse(settings.value.autoRewrite)
        assertTrue(settings.value.detectSuspects)
        toggle("誤変換の可能性がある箇所を示す")
        assertFalse(settings.value.detectSuspects)
        assertFalse(settings.value.autoRewrite)
        toggle("連続入力の終了時に全文の整形案を作る")
        assertTrue(settings.value.autoRewrite)
        assertFalse(settings.value.detectSuspects)
        assertTrue(settings.value.autoComma)
        assertFalse(settings.value.secondHearing)
        toggle("別のモデルでも聞き直す")
        assertTrue(settings.value.secondHearing)
        assertFalse(settings.value.detectSuspects)
        compose.onNodeWithText("上下ドラッグで調整（実物比率プレビュー）").assertDoesNotExist()
        compose.onNodeWithText("画面下部の実寸キーボードで確認・調整").performScrollTo().performClick()
        assertTrue(preview)
    }
}
