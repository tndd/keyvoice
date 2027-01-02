package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.converter.JapaneseReader
import com.keyvoice.converter.SimilarWords
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 1語が音の近い別の語になった文を、文脈から戻せるかを同梱の zenz で測る。結果は logcat の KVPROBE に出る。
 * 例は、正しい文の1語を辞書の音の近い語に機械的に入れ替えたもの。
 */
class SoundAlikeProbeTest {
    private class Case(val raw: String, val expected: String, val before: String)

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
    private val guesses = SpeechGuesses(app.llmEngine, JapaneseReader(), SimilarWords(app.converter.dictionary::allEntries)) { emptyList() }

    private val withoutSimilar = SpeechGuesses(app.llmEngine, JapaneseReader()) { emptyList() }

    /** 基準を決めるときに使った文。 */
    private val tuned = listOf(
        Case("後でテールで送ってください", "後でメールで送ってください", "会議の資料がまだ届いていません。"),
        Case("加算を持っていった方がいいよ", "傘を持っていった方がいいよ", "明日は朝から雨が降るそうです。"),
        Case("今日は病変に行ってきます", "今日は病院に行ってきます", "頭が痛くて熱もある。"),
        Case("新しいデザイナーを確認してください", "新しいデザインを確認してください", "画面の配色とレイアウトを直したい。"),
        Case("運勢入力の精度を上げたい", "音声入力の精度を上げたい", "マイクに話した言葉を文字にする機能です。"),
        Case("変換点の切符を予約した", "新幹線の切符を予約した", "来週の出張の準備をしている。"),
        Case("近くのレスターでご飯を食べよう", "近くのレストランでご飯を食べよう", "お腹が空いた。"),
        Case("発展がすぐに切れる", "バッテリーがすぐに切れる", "スマホの充電がなくなりそう。"),
        Case("アラーの原因を調べています", "エラーの原因を調べています", "アプリが急に落ちるようになった。"),
        Case("プラントを買いに行く", "プレゼントを買いに行く", "母の誕生日が近い。"),
        Case("電子が遅れているみたい", "電車が遅れているみたい", "駅で待ち合わせをしている。"),
        Case("図書館で文京するつもりです", "図書館で勉強するつもりです", "試験が来週に迫っている。"),
        Case("A子をつけてください", "エアコンをつけてください", "部屋がとても暑い。"),
        Case("家族で良に行きたい", "家族で旅行に行きたい", "夏休みの予定を立てよう。"),
        Case("帰りにキーパーに寄ってきて", "帰りにスーパーに寄ってきて", "牛乳がもうない。"),
        Case("六人できなくて困っています", "ログインできなくて困っています", "パスワードを忘れてしまった。"),
        Case("作家は最後まで面白かった", "サッカーは最後まで面白かった", "昨日の試合を見た。"),
        Case("バレーボールに本を入れた", "段ボールに本を入れた", "引っ越しの荷物が多い。"),
        Case("今夜も三共することになりそうだ", "今夜も残業することになりそうだ", "仕事が終わらない。"),
        Case("タグを修正して試してみた", "バグを修正して試してみた", "プログラムの動作がおかしい。"),
        Case("二億円を休ませます", "保育園を休ませます", "子どもが熱を出した。"),
        Case("大変は何時に届きますか", "宅配便は何時に届きますか", "荷物の受け取りがまだです。"),
        Case("会社の予約を取った", "歯医者の予約を取った", "歯が痛い。"),
        Case("会議室の欲をお願いします", "会議室の予約をお願いします", "取引先との打ち合わせが決まった。"),
        Case("ある日にまとめて友達に送る", "アルバムにまとめて友達に送る", "写真をたくさん撮った。"),
        Case("レジを見ながらカレーを作る", "レシピを見ながらカレーを作る", "料理を始めた。"),
        Case("出入りの人に確認します", "経理の人に確認します", "請求書の金額が違っている。"),
        Case("コピーを飲んで休もう", "コーヒーを飲んで休もう", "眠くて集中できない。"),
        Case("キリンを入れてから高速に乗る", "ガソリンを入れてから高速に乗る", "車で出かける。"),
        Case("病院で髪を切ってもらう", "美容院で髪を切ってもらう", "髪が伸びてきた。"),
    )

    /** 基準を決めるときに使っていない文。 */
    private val heldOut = listOf(
        Case("新しい宮城を買わないといけない", "新しい水着を買わないといけない", "週末は海に行く予定だ。"),
        Case("一度西行してみてください", "一度再起動してみてください", "パソコンの動作が遅い。"),
        Case("駅に近いヘアを探しています", "駅に近い部屋を探しています", "来月から一人暮らしを始める。"),
        Case("明日の表記は飛ばないかもしれない", "明日の飛行機は飛ばないかもしれない", "台風が近づいている。"),
        Case("しばらく吸引することになりました", "しばらく入院することになりました", "母が足を骨折した。"),
        Case("細かく切って可憐に混ぜてみた", "細かく切ってカレーに混ぜてみた", "子供が野菜を食べない。"),
        Case("メガを作り直したほうがいいかな", "眼鏡を作り直したほうがいいかな", "目が疲れて文字がぼやける。"),
        Case("ソケットが取れるか心配だ", "チケットが取れるか心配だ", "好きなバンドが来日する。"),
        Case("収支を頼むといくらかかりますか", "修理を頼むといくらかかりますか", "冷蔵庫が壊れてしまった。"),
        Case("界隈に何を贈ろうか迷っている", "お祝いに何を贈ろうか迷っている", "友達が来月結婚する。"),
        Case("朝と夕方にミスをやってください", "朝と夕方に水をやってください", "庭の花がしおれている。"),
        Case("来週の建設がとても不安です", "来週の面接がとても不安です", "履歴書を書き終えた。"),
        Case("合図が合わないので返品したい", "サイズが合わないので返品したい", "ネットで靴を買った。"),
        Case("電気が悪ければ中止にします", "天気が悪ければ中止にします", "山に登る計画を立てた。"),
        Case("すぐに啓発に届けたほうがいい", "すぐに警察に届けたほうがいい", "財布を落としてしまった。"),
        Case("今日は晴れたので外に保持ておきます", "今日は晴れたので外に干しておきます", "洗濯物がたまっている。"),
        Case("通勤が不安定なのかもしれません", "通信が不安定なのかもしれません", "動画を見ていたら止まった。"),
        Case("古い伝達は消しても大丈夫です", "古いデータは消しても大丈夫です", "旅行の写真を整理したい。"),
        Case("最近推進が足りていない気がする", "最近睡眠が足りていない気がする", "夜中に何度も目が覚める。"),
        Case("もっと映画を話せるようになりたい", "もっと英語を話せるようになりたい", "外国人の友達ができた。"),
        Case("毎月の職場を減らす方法を考えよう", "毎月の食費を減らす方法を考えよう", "家計が苦しい。"),
        Case("大宮さんに電話して開けてもらう", "大家さんに電話して開けてもらう", "鍵をなくして家に入れない。"),
        Case("その前にベストを全部通しておいて", "その前にテストを全部通しておいて", "新しい機能を公開する。"),
        Case("強烈ができていて買えなかった", "行列ができていて買えなかった", "駅前に新しいパン屋ができた。"),
        Case("一度停滞に行って診てもらおう", "一度整体に行って診てもらおう", "腰が痛くて座っていられない。"),
        Case("保全の会社に連絡してください", "保険の会社に連絡してください", "車をこすってしまった。"),
        Case("ランドはもう買いましたか", "ランドセルはもう買いましたか", "息子が来年小学校に上がる。"),
        Case("二十人入れる如何を予約しておく", "二十人入れる居酒屋を予約しておく", "忘年会の幹事を任された。"),
        Case("外に出るときはタスクをつけている", "外に出るときはマスクをつけている", "花粉がひどい季節だ。"),
        Case("三方にした文献をまとめておこう", "参考にした文献をまとめておこう", "論文の締め切りが近い。"),
    )

    /** 件数（1位、4件以内、正しい文への余計な案）。 */
    private suspend fun measure(label: String, cases: List<Case>): Triple<Int, Int, Int> {
        val times = mutableListOf<Long>()
        val timesBefore = mutableListOf<Long>()
        suspend fun find(raw: String, before: String): List<String> {
            val start = System.nanoTime()
            return guesses.find(raw, before).also { times += (System.nanoTime() - start) / 1_000_000 }
        }
        var first = 0
        val hits = cases.count { case ->
            val found = find(case.raw, case.before)
            val rank = found.indexOf(case.expected)
            if (rank == 0) first++
            Log.i("KVPROBE", "$label ${if (rank < 0) "×" else "${rank + 1}位"} ${times.last()}ms ${case.raw} $found")
            rank >= 0
        }
        // 音の近い語を探す前からある推測は数えない。
        var already = 0
        val extra = cases.count { case ->
            val start = System.nanoTime()
            val known = withoutSimilar.find(case.expected, case.before)
            timesBefore += (System.nanoTime() - start) / 1_000_000
            if (known.isNotEmpty()) already++
            val added = find(case.expected, case.before) - known.toSet()
            if (added.isNotEmpty()) Log.i("KVPROBE", "$label 余計 ${case.expected} $added")
            added.isNotEmpty()
        }
        times.sort()
        timesBefore.sort()
        Log.i("KVPROBE", "計 $label 追加前 余計 $already 中央値 ${timesBefore[timesBefore.size / 2]}ms")
        Log.i("KVPROBE", "計 $label 1位 $first 4件以内 $hits 余計 $extra /${cases.size} 中央値 ${times[times.size / 2]}ms 最大 ${times.last()}ms")
        return Triple(first, hits, extra)
    }

    @Test fun restoresSoundAlikeWords() = runBlocking {
        assumeModelEvaluation()
        assumeTrue(app.llmEngine.isZenzAvailable())
        guesses.find("試しです", "")
        for ((label, cases) in listOf("調整用" to tuned, "確認用" to heldOut)) {
            val (_, hits, extra) = measure(label, cases)
            assertTrue("$label $hits", hits >= cases.size / 2)
            assertTrue("$label 余計 $extra", extra <= cases.size / 10)
        }
    }

    /** 実際に起きた誤認識。 */
    @Test fun widensWordsWhenCloseSoundsDoNotFit() = runBlocking {
        assumeTrue(app.llmEngine.isZenzAvailable())
        val raw = "混合入力が英語入力よりも難しいからかな"
        val found = guesses.soundAlikes(raw, "", wideMargin = -3f)
        Log.i("KVPROBE", "実例 $found")
        val correct = guesses.soundAlikes("日本語入力が英語入力よりも難しいからかな", "", wideMargin = -3f)
        Log.i("KVPROBE", "実例の正しい文 $correct")
        assertTrue("日本語入力が英語入力よりも難しいからかな" in guesses.find(raw, ""))
    }

    @Test fun batchedScoresMatchOneByOne() = runBlocking<Unit> {
        assumeTrue(app.llmEngine.isZenzAvailable())
        val texts = listOf("資料", "死霊", "治療", "とても長い会議の資料", "し").flatMap { word ->
            listOf("明日の${word}を添付しました。", "明日の${word}を確認", "明日の$word")
        }.let { it + it.map { text -> text + "よろしく" } }
        val single = app.llmEngine.scoreTexts("会議の準備。", texts)
        val many = app.llmEngine.scoreManyTexts("会議の準備。", texts)
        val alone = texts.map { app.llmEngine.scoreManyTexts("会議の準備。", listOf(it)).single() }
        for (i in texts.indices) {
            assertEquals(texts[i], single[i]!!, alone[i]!!, 0.1f)
            // 圧縮したモデルは、一緒に計算する数によって丸め方が変わる。
            assertEquals(texts[i], single[i]!!, many[i]!!, 0.5f)
        }
        val long = (1..3).flatMap { texts }
        suspend fun time(run: suspend () -> Unit): Long { val start = System.nanoTime(); run(); return (System.nanoTime() - start) / 1_000_000 }
        Log.i("KVPROBE", "${long.size}文の採点 1件ずつ ${time { app.llmEngine.scoreTexts("", long) }}ms まとめて ${time { app.llmEngine.scoreManyTexts("", long) }}ms")
    }

    @Test fun fixesRealMisrecognitions() = runBlocking {
        assumeTrue(app.llmEngine.isZenzAvailable())
        // 音声の「変換」と同じ入口。
        assertEquals("明日の会議の資料を添付しました。", app.speechGuesses("明日の会議の死霊を添付しました。", "").first())
        // 直す文の前後に別の文があっても、そこは変えない。
        assertEquals("お疲れ様です。明日の会議の資料を添付しました。確認してください。",
            guesses.find("お疲れ様です。明日の会議の死霊を添付しました。確認してください。", "").first())
    }

    @Test fun neverChangesNumbers() = runBlocking {
        assumeTrue(app.llmEngine.isZenzAvailable())
        val reader = JapaneseReader()
        fun numbers(text: String) = reader.tokens(text).filter { it.number }.map { it.surface }
        for (raw in listOf("二十人入れる居酒屋を予約しておく", "15時30分に会議室の死霊を確認", "三千円の蟹を買う", "3時に駅前でまちあせ", "第二回の回避は5月10日です")) {
            for (found in guesses.find(raw, "")) {
                Log.i("KVPROBE", "数字 $raw $found")
                assertEquals(found, numbers(raw), numbers(found))
            }
        }
    }
}
