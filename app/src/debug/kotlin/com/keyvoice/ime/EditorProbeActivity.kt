package com.keyvoice.ime

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText

/** 計測用。リリース版には含めない。 */
class EditorProbeActivity : Activity() {
    lateinit var field: EditText
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        field = EditText(this).apply {
            gravity = Gravity.TOP
            textSize = 20f
            isSingleLine = false
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSaveEnabled = false
        }
        setContentView(field)
        field.requestFocus()
    }
}
