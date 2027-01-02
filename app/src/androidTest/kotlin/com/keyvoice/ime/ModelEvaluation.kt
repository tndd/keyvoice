package com.keyvoice.ime

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/** 多くの文で正解率を測る試験。数十分かかるので、推測・変換の処理やモデルを変えたときに `-e modelEval true` で実行する。 */
internal fun assumeModelEvaluation() =
    assumeTrue(InstrumentationRegistry.getArguments().getString("modelEval") == "true")
