package com.keyvoice.ime

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ime.data.ToolbarItem
import com.keyvoice.ime.ui.ToolbarEditor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 縦にスクロールする設定画面の中で、ドラッグによる並べ替えが効くことを確かめる。 */
class ToolbarEditorTest {
    @get:Rule val compose = createComposeRule()

    private fun shot(name: String) {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        dir.resolve(name).outputStream().use {
            compose.onNodeWithTag("editor").captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
        }
    }

    @Test fun dragReordersRemovesAndRestores() {
        var items by mutableStateOf(ToolbarItem.entries.toList())
        var saves = 0
        compose.setContent {
            MaterialTheme {
                Surface(Modifier.testTag("editor")) {
                    Column(Modifier.width(360.dp).height(400.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        ToolbarEditor(items) { items = it; saves++ }
                        Column(Modifier.height(800.dp)) {}
                    }
                }
            }
        }
        fun drag(item: ToolbarItem, dx: Float, dy: Float, mid: String? = null) {
            val node = compose.onNodeWithContentDescription(item.label)
            node.performTouchInput { down(center); repeat(10) { moveBy(Offset(dx.dp.toPx() / 10, dy.dp.toPx() / 10)) } }
            if (mid != null) shot(mid)
            node.performTouchInput { up() }
            compose.waitForIdle()
        }
        shot("toolbar-editor.png")
        drag(ToolbarItem.VOICE, -330f, 0f, mid = "toolbar-editor-drag.png")
        assertEquals(listOf(ToolbarItem.VOICE) + (ToolbarItem.entries - ToolbarItem.VOICE), items)
        assertEquals(1, saves)
        // 続けて操作しても、直前の並びが元になる。
        drag(ToolbarItem.EMOJI, 0f, 90f)
        drag(ToolbarItem.REDO, 0f, 90f)
        assertEquals(listOf(ToolbarItem.VOICE, ToolbarItem.MENU, ToolbarItem.REDO, ToolbarItem.CLIPBOARD, ToolbarItem.SETTINGS), items)
        shot("toolbar-editor-removed.png")
        compose.onNodeWithContentDescription(ToolbarItem.EMOJI.label).performClick()
        assertEquals(ToolbarItem.EMOJI, items.last())
        drag(ToolbarItem.REDO, 0f, -90f)
        assertEquals(ToolbarItem.entries.toSet(), items.toSet())
    }
}
