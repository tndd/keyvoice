package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.llm.SpeechContext
import com.keyvoice.converter.JapaneseReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 崩れた文から本来の文を推測できるか、正しい文に余計な推測を出さないかを、同梱の zenz で測る。結果は logcat の KVPROBE に出る。 */
class SpeechGuessesProbeTest {
    /** [expected] は | 区切りで、どれかが出ればよい。 */
    private class Case(val raw: String, val expected: String, val before: String = "")

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
    private val reader = JapaneseReader()

    private val garbled = listOf(
        Case("きょはれ", "今日は晴れ", ""),
        Case("おせいへんかん", "音声変換", ""),
        Case("でじあんみなおし", "デザイン見直し", ""),
        Case("きょはれ", "今日は晴れ", "明日の天気は雨です。"),
        Case("おせいへんかん", "音声変換", "マイクに話した言葉を文字にする。"),
        Case("でじあんみなおし", "デザイン見直し", "画面の配色とレイアウトを直す。"),
        Case("あしたのよていおしえ", "明日の予定教えて", ""),
        Case("いまからかえりす", "今から帰ります", ""),
        Case("ちょとおくれます", "ちょっと遅れます", ""),
        Case("でんしゃがちえんしてす", "電車が遅延してます", ""),
        Case("きょうのばごはんなに", "今日の晩ご飯何|今日の晩御飯何|今日の晩ごはん何", ""),
        Case("びょいんによやくした", "病院に予約した", ""),
        Case("めるをおくりました", "メールを送りました", ""),
        Case("しりょかくにんしました", "資料確認しました", ""),
        Case("かいぎのじかんへんこ", "会議の時間変更", ""),
        Case("ごれんらくありがとござます", "ご連絡ありがとうございます", ""),
        Case("おせわにってります", "お世話になっております", ""),
        Case("すくりんしょっとをとる", "スクリーンショットを撮る|スクリーンショットをとる|スクリーンショットを取る", ""),
        Case("ぱすわどをわすれた", "パスワードを忘れた", ""),
        Case("あぷりをあっぷでとする", "アプリをアップデートする", ""),
        Case("ばってりがきれそう", "バッテリーが切れそう", ""),
        Case("きぼどのせってい", "キーボードの設定", ""),
        Case("こどをかくにんする", "コードを確認する", "プルリクエストをレビューします。"),
        Case("てすとがしぱいした", "テストが失敗した", ""),
        Case("ばぐをしゅせいした", "バグを修正した", ""),
        Case("りりすのじゅんび", "リリースの準備", ""),
        Case("えきについたられんらくてね", "駅に着いたら連絡してね|駅についたら連絡してね", ""),
        Case("すぱでぎゅうにゅうかう", "スーパーで牛乳買う", ""),
        Case("こんしゅまつあいてる", "今週末空いてる|今週末あいてる", ""),
        Case("たんじょびおめでとう", "誕生日おめでとう", ""),
        Case("きのうはたのしかた", "昨日は楽しかった", ""),
        Case("またこんどのみいこ", "また今度飲みに行こう", ""),
        Case("りょこのけいかく", "旅行の計画", ""),
        Case("ほてるをよやくし", "ホテルを予約した", ""),
        Case("ひこきのじかん", "飛行機の時間", ""),
        Case("てんきよほをみる", "天気予報を見る|天気予報をみる", ""),
        Case("あたまがいたいでくすりのむ", "頭が痛いので薬飲む", ""),
        Case("かぜひたかも", "風邪ひいたかも|風邪引いたかも", ""),
        Case("しごとおわた", "仕事終わった", ""),
        Case("しゅちょのほこくしょ", "出張の報告書", ""),
        Case("みつもりしょをおくてください", "見積書を送ってください|見積もり書を送ってください", ""),
        Case("せきゅしょをかくにん", "請求書を確認", ""),
        Case("けやくしょにさいん", "契約書にサイン", ""),
        Case("うちあせはごごから", "打ち合わせは午後から|打合せは午後から", ""),
        Case("さんじにしゅごう", "三時に集合|3時に集合", ""),
        Case("しんかんせんのきぷをかう", "新幹線の切符を買う|新幹線のきっぷを買う", ""),
        Case("じんこちのうのけんきゅ", "人工知能の研究", ""),
        Case("おんがくおきく", "音楽を聴く|音楽を聞く", ""),
        Case("ほんおよむ", "本を読む", ""),
        Case("どこにいますが", "どこにいますか", ""),
        Case("なんじにつぎますか", "何時に着きますか|何時につきますか", ""),
        Case("ごみをたしておいて", "ゴミを出しておいて|ごみを出しておいて", ""),
        Case("たくはいひんがどとく", "宅配便が届く", ""),
        Case("かきをかけわすれた", "鍵をかけ忘れた|鍵を掛け忘れた", ""),
        Case("せんたくもほしといて", "洗濯物干しといて", ""),
        Case("こどものおむかいにいく", "子供のお迎えに行く|子どものお迎えに行く", ""),
        Case("がっこのしゅくだい", "学校の宿題", ""),
        Case("でんわばんごをおしえて", "電話番号を教えて", ""),
        Case("あとでかけなおしす", "後でかけ直します|あとでかけ直します", ""),
        Case("いんたねっとがおそい", "インターネットが遅い", ""),
        Case("ぱそこをさいきどうする", "パソコンを再起動する", ""),
    )

    private val correct = listOf(
        "明日の会議は3時からです。", "それ以外の方法も検討したいと思います。", "今日は雨なので傘を持って行ってください。",
        "資料を確認したらあとで連絡します。", "駅に着いたら電話してください。", "この機会にぜひご利用ください。",
        "彼の意見には賛成できません。", "新しい機械の使い方を教えてください。", "来週の予定を教えてもらえますか。",
        "お世話になっております。", "写真を撮ってもいいですか。", "部屋が暑いので窓を開けます。",
        "結果は追って報告します。", "返事が遅くなってすみません。", "会社の前で待ち合わせましょう。",
        "週末は家でゆっくりするつもりです。", "料金は現金でも支払えます。", "詳しい内容はメールで送ります。",
        "鈴木さんは来ないそうです。", "今日は行けません。",
    )

    /** よく使う語。上の例に出るものと、出ないもの。 */
    private val words = listOf(
        "きーぼーど" to "キーボード", "すーぱー" to "スーパー", "でざいん" to "デザイン", "りりーす" to "リリース",
        "しゅっちょう" to "出張", "せんたくもの" to "洗濯物", "ほうこくしょ" to "報告書", "ばってりー" to "バッテリー",
        "きかい" to "機械", "こうせい" to "構成", "さくら" to "桜", "ろぐいん" to "ログイン", "さーばー" to "サーバー",
        "かいぎしつ" to "会議室", "たなかさん" to "田中さん", "きかく" to "企画", "へんしゅう" to "編集", "こうしん" to "更新",
    ).map { Triple(it.first, it.second, 2) }

    @Test fun restoresGarbledSpeech() = runBlocking {
        assumeModelEvaluation()
        assumeTrue(app.llmEngine.isZenzAvailable())
        app.speechVariants("試し", SpeechContext(), null)
        suspend fun measure(label: String, words: List<Triple<String, String, Int>>): Pair<Int, Int> {
            val guesses = SpeechGuesses(app.llmEngine, reader) { words }
            val times = mutableListOf<Long>()
            suspend fun find(raw: String, before: String): List<String> {
                val start = System.nanoTime()
                return guesses.find(raw, before).also { times += (System.nanoTime() - start) / 1_000_000 }
            }
            var first = 0
            val hits = garbled.count { case ->
                val found = find(case.raw, case.before)
                val rank = found.indexOfFirst { it in case.expected.split('|') }
                if (rank == 0) first++
                Log.i("KVPROBE", "$label ${if (rank < 0) "×" else "${rank + 1}位"} ${times.last()}ms ${case.raw} $found")
                rank >= 0
            }
            val extra = correct.count { raw ->
                find(raw, "").also { if (it.isNotEmpty()) Log.i("KVPROBE", "$label 余計 $raw $it") }.isNotEmpty()
            }
            times.sort()
            Log.i("KVPROBE", "$label 1位 $first 4位以内 $hits/${garbled.size} 余計 $extra/${correct.size} 中央値 ${times[times.size / 2]}ms 最大 ${times.last()}ms")
            return hits to extra
        }
        val (plain, plainExtra) = measure("登録なし", emptyList())
        val (registered, registeredExtra) = measure("登録あり", words)
        assertTrue("$plain/${garbled.size}", plain >= garbled.size / 2)
        assertTrue("$registered > $plain", registered > plain)
        assertTrue("$plainExtra $registeredExtra", maxOf(plainExtra, registeredExtra) <= correct.size / 4)
    }

    @Test fun registeredWordIsFoundInMixedText() = runBlocking {
        assumeTrue(app.llmEngine.isZenzAvailable())
        val guesses = SpeechGuesses(app.llmEngine, reader) { words }
        assertEquals("デザイン見直しをお願いします。", guesses.find("でじあん見直しをお願いします。", "").first())
        assertEquals("キーボードの設定を変えたい。", guesses.find("きぼどの設定を変えたい。", "").first())
    }

    @Test fun learnsOnlyNewNouns() {
        val guesses = SpeechGuesses(app.llmEngine, reader) { emptyList() }
        assertEquals(listOf("きーぼーど" to "キーボード"), guesses.wordsToLearn("規模の設定", "キーボードの設定"))
        assertEquals(emptyList<Any>(), guesses.wordsToLearn("今から帰りす", "今から帰ります"))
    }
}
