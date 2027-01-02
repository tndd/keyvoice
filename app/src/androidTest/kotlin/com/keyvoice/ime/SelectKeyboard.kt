package com.keyvoice.ime

import android.app.UiAutomation
import android.os.ParcelFileDescriptor

private fun UiAutomation.shell(command: String): String =
    ParcelFileDescriptor.AutoCloseInputStream(executeShellCommand(command)).use { it.readBytes().decodeToString().trim() }

/**
 * KeyVoice のキーボードを作り直して選ぶ。同じプロセスで先に流れた試験がキーボードを表示すると、画面の更新が止まったまま残るため。
 * 無効にした直後は、端末が遅れて別のキーボードを選び直すことがあるので、落ち着くまで確かめる。
 */
internal fun UiAutomation.restartKeyboard(packageName: String) {
    val ime = "$packageName/com.keyvoice.ime.ime.KeyVoiceImeService"
    shell("ime disable $ime")
    Thread.sleep(600)
    shell("ime enable $ime")
    var steady = 0
    repeat(40) {
        if (shell("settings get secure default_input_method") == ime) steady++ else {
            steady = 0
            shell("ime set $ime")
        }
        if (steady == 4) return
        Thread.sleep(200)
    }
    error("KeyVoice を選べない: ${shell("settings get secure default_input_method")}")
}
