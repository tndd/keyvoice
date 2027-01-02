package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.llm.SpeechContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 同梱の zenz で、正しい文に印が付かず、同音の誤りに付くことを確かめる。結果は logcat の KVPROBE に出る。 */
class SuspectProbeTest {
    private val correct = listOf(
        "明日の会議は3時からです。", "それ以外の方法も検討したいと思います。", "今日は雨なので傘を持って行ってください。",
        "資料を確認したらあとで連絡します。", "先週お願いした件ですが進捗はいかがでしょうか。", "駅に着いたら電話してください。",
        "この機会にぜひご利用ください。", "彼の意見には賛成できません。", "新しい機械の使い方を教えてください。",
        "体調に気を付けて過ごしてください。", "来週の予定を教えてもらえますか。", "お世話になっております。",
        "写真を撮ってもいいですか。", "部屋が暑いので窓を開けます。", "温かいお茶を飲みたいです。",
        "結果は追って報告します。", "この辺りは静かで住みやすいです。", "返事が遅くなってすみません。",
        "会社の前で待ち合わせましょう。", "週末は家でゆっくりするつもりです。", "最近は朝早く起きるようにしています。",
        "料金は現金でも支払えます。", "詳しい内容はメールで送ります。", "子供を迎えに行ってから帰ります。",
    )

    /** 誤った文と、直すべき語。 */
    private val wrong = listOf(
        "それ意外の方法も検討したいと思います。" to "以外",
        "この機械にぜひご利用ください。" to "機会",
        "彼の意見には参政できません。" to "賛成",
        "体調に木を付けて過ごしてください。" to "気",
        "結果は追って方向します。" to "報告",
        "部屋が厚いので窓を開けます。" to "暑い",
        "会社の前で町合わせましょう。" to "待ち合わせ",
        "詳しい内容はメールで贈ります。" to "送り",
        "資料を確認したら後で連絡します。会議は以上で週料です。" to "終了",
        "明日の会議の次官を変更してください。" to "時間",
    )

    @Test fun marksOnlyUnnaturalWords() = runBlocking {
        assumeModelEvaluation()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.llmEngine.isZenzAvailable())
        app.speechVariants("試し", SpeechContext(), null)
        suspend fun check(text: String, expected: String?): Boolean {
            val start = System.nanoTime()
            val found = app.dictationSuspects(text, "", minGain = 0f)
            Log.i("KVPROBE", "${if (expected == null) "正" else "誤"} ${(System.nanoTime() - start) / 1_000_000}ms $text " +
                found.joinToString { (s, gain) -> "${text.substring(s.start, s.end)}→${s.replacement} %.1f".format(gain) })
            val marked = app.dictationSuspects(text, "")
            return if (expected == null) marked.isEmpty() else marked.any { expected in it.first.replacement }
        }
        val clean = correct.count { check(it, null) }
        val detected = wrong.count { (text, word) -> check(text, word) }
        Log.i("KVPROBE", "印なし $clean/${correct.size} 検出 $detected/${wrong.size}")
        // 正しい文に印が付くと邪魔になるので、こちらを厳しく見る。
        assertTrue("$clean/${correct.size}", clean >= correct.size * 9 / 10)
        assertTrue("$detected/${wrong.size}", detected >= wrong.size / 2)
    }

    /** 検出の仕組みが動いていることだけを、短い文で確かめる。 */
    @Test fun marksAnObviousMistake() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.llmEngine.isZenzAvailable())
        val (text, word) = wrong.first()
        // 続けて呼んでも結果が変わらない。
        repeat(2) { assertTrue(app.dictationSuspects(text, "").any { word in it.first.replacement }) }
        assertTrue(app.dictationSuspects(correct.first(), "").isEmpty())
    }
}
