package com.keyvoice.ime

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/** 正解率や打鍵の速さを測る試験。時間がかかるので、測る対象の処理やモデルを変えたときに `-e modelEval true` で実行する。 */
internal fun assumeModelEvaluation() =
    assumeTrue(InstrumentationRegistry.getArguments().getString("modelEval") == "true")
