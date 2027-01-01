# 変換精度の計測

公開の評価データで、かな漢字変換の先頭正解率・5位以内・文字誤り率を測る。データと結果はリポジトリに入れない。

```bash
python3 scripts/conversion-eval/prepare.py            # 評価データを取得して data/cases.tsv を作る
./gradlew :core-converter:conversionBenchmark         # out/keyvoice.tsv を作る
python3 scripts/conversion-eval/score.py scripts/conversion-eval/out/keyvoice.tsv
python3 scripts/conversion-eval/score.py scripts/conversion-eval/out/keyvoice.tsv --misses  # 外した例
```

Google の変換と比べるときは `google.py` を実行し、`out/google.tsv` を同じように採点する。評価文の読みが Google に送られる。

| 組 | 出典 |
|---|---|
| ajimee / ajimee-文脈あり | [AJIMEE-Bench](https://github.com/azooKey/AJIMEE-Bench)（CC BY-SA 3.0） |
| mozc_oss / mozc_regression | [Mozc](https://github.com/google/mozc) の変換品質テスト |

Mozc のテストは Mozc の辞書に合わせて作られているので、他の IME との比較には AJIMEE-Bench を使う。
