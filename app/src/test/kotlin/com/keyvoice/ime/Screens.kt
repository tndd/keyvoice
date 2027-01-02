package com.keyvoice.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import java.io.File

/**
 * 見た目を目で確かめられるよう、画面を app/build/screens に残す。
 * captureToImage は画面の描き直しを待つが、Robolectric では起きないので、直接描く。
 */
internal fun SemanticsNodeInteraction.saveScreen(name: String) {
    val node = fetchSemanticsNode()
    val view = (node.root as ViewRootForTest).view
    val area = node.boundsInRoot
    val bitmap = Bitmap.createBitmap(area.width.toInt(), area.height.toInt(), Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap).apply { translate(-area.left, -area.top) })
    val file = File("build/screens/$name").also { it.parentFile!!.mkdirs() }
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
}
