#!/usr/bin/env python3
"""Mozc OSS 辞書 (BSD-3-Clause) から KeyVoice 用の軽量基礎かな漢字辞書を生成するスクリプト。"""

from __future__ import annotations

import pathlib
import sys
import urllib.request
from collections import defaultdict

MOZC_BASE_URL = "https://raw.githubusercontent.com/google/mozc/master/src/data/dictionary_oss"
DICT_FILES = [f"dictionary{i:02d}.txt" for i in range(10)]
MAX_ENTRIES = 35000
MAX_PER_READING = 8

# 日常入力・挨拶・助詞・基本表現の必須シード語彙（コスト優遇）
CORE_SEEDS: list[tuple[str, str, int]] = [
    ("おはよう", "おはよう", 2500),
    ("おはようございます", "おはようございます", 2400),
    ("こんにちは", "こんにちは", 2400),
    ("こんばんは", "こんばんは", 2400),
    ("ありがとう", "ありがとう", 2400),
    ("ありがとうございます", "ありがとうございます", 2300),
    ("よろしく", "よろしく", 2500),
    ("よろしくおねがいします", "よろしくお願いします", 2200),
    ("おつかれさま", "お疲れ様", 2500),
    ("おつかれさまです", "お疲れ様です", 2300),
    ("すみません", "すみません", 2500),
    ("ごめんなさい", "ごめんなさい", 2500),
    ("おねがいします", "お願いします", 2400),
    ("わかりました", "分かりました", 2500),
    ("わかりました", "わかりました", 2600),
    ("りょうかい", "了解", 2500),
    ("りょうかいです", "了解です", 2400),
    ("きょう", "今日", 2500),
    ("あした", "明日", 2500),
    ("きのう", "昨日", 2500),
    ("いま", "今", 2600),
    ("にほんご", "日本語", 2500),
    ("きーぼーど", "キーボード", 2500),
    ("おんせい", "音声", 2600),
    ("おんせいにゅうりょく", "音声入力", 2400),
    ("にゅうりょく", "入力", 2600),
    ("へんかん", "変換", 2600),
    ("ろーかる", "ローカル", 2600),
    ("すまほ", "スマホ", 2600),
    ("あんどろいど", "Android", 2500),
    ("あぷり", "アプリ", 2600),
    ("かいはつ", "開発", 2600),
    ("じっそう", "実装", 2600),
    ("てすと", "テスト", 2600),
    ("かくにん", "確認", 2600),
    ("しゅうせい", "修正", 2600),
    ("へんしん", "返信", 2600),
    ("れんらく", "連絡", 2600),
    ("よてい", "予定", 2600),
    ("かいぎ", "会議", 2600),
    ("じかん", "時間", 2600),
    ("ばしょ", "場所", 2600),
    ("でんわ", "電話", 2600),
    ("めーる", "メール", 2600),
    ("てんき", "天気", 2600),
    ("はれ", "晴れ", 2700),
    ("あめ", "雨", 2700),
    ("くもり", "曇り", 2700),
    ("わたし", "私", 2600),
    ("ぼく", "僕", 2700),
    ("あなた", "あなた", 2700),
    ("みんな", "みんな", 2700),
    ("これ", "これ", 2600),
    ("それ", "それ", 2600),
    ("あれ", "あれ", 2600),
    ("ここ", "ここ", 2600),
    ("そこ", "そこ", 2600),
    ("どこ", "どこ", 2600),
    ("いつ", "いつ", 2600),
    ("だれ", "誰", 2600),
    ("なに", "何", 2600),
    ("なぜ", "なぜ", 2600),
    ("どう", "どう", 2600),
    ("は", "は", 2200),
    ("が", "が", 2200),
    ("を", "を", 2200),
    ("に", "に", 2200),
    ("で", "で", 2200),
    ("と", "と", 2200),
    ("も", "も", 2200),
    ("の", "の", 2200),
    ("へ", "へ", 2400),
    ("から", "から", 2400),
    ("まで", "まで", 2400),
    ("より", "より", 2500),
    ("です", "です", 2300),
    ("ます", "ます", 2300),
    ("でした", "でした", 2300),
    ("ました", "ました", 2300),
    ("ません", "ません", 2400),
    ("ない", "ない", 2500),
    ("ある", "ある", 2500),
    ("いる", "いる", 2500),
    ("する", "する", 2500),
    ("して", "して", 2500),
    ("した", "した", 2500),
    ("できる", "できる", 2500),
    ("できた", "できた", 2500),
    ("おもう", "思う", 2600),
    ("おもいます", "思います", 2500),
    ("いく", "行く", 2600),
    ("いきます", "行きます", 2500),
    ("くる", "来る", 2600),
    ("みる", "見る", 2600),
    ("たべる", "食べる", 2600),
    ("のむ", "飲む", 2600),
    ("つかう", "使う", 2600),
    ("つくる", "作る", 2600),
    ("かく", "書く", 2600),
    ("よむ", "読む", 2600),
    ("きく", "聞く", 2600),
    ("はなす", "話す", 2600),
    ("いい", "いい", 2600),
    ("よい", "良い", 2700),
    ("わるい", "悪い", 2700),
    ("おおきい", "大きい", 2700),
    ("ちいさい", "小さい", 2700),
    ("はやい", "早い", 2700),
    ("はやい", "速い", 2750),
    ("おそい", "遅い", 2700),
    ("あたらしい", "新しい", 2600),
    ("ふるい", "古い", 2700),
    ("たかい", "高い", 2700),
    ("やすい", "安い", 2700),
    ("たのしい", "楽しい", 2700),
    ("うれしい", "嬉しい", 2700),
    ("むずかしい", "難しい", 2700),
    ("かんたん", "簡単", 2700),
    ("だいじょうぶ", "大丈夫", 2500),
    ("ほんとう", "本当", 2600),
    ("ほんとうに", "本当に", 2500),
    ("ちょっと", "ちょっと", 2600),
    ("すごく", "すごく", 2600),
    ("とても", "とても", 2600),
    ("たぶん", "たぶん", 2600),
    ("たぶん", "多分", 2700),
    ("けっきょく", "結局", 2600),
    ("とりあえず", "とりあえず", 2600),
    ("ちなみに", "ちなみに", 2600),
    ("ところで", "ところで", 2600),
    ("やっぱり", "やっぱり", 2600),
    ("さすが", "さすが", 2600),
]


def is_valid_reading(reading: str) -> bool:
    if not reading or len(reading) > 16:
        return False
    for ch in reading:
        if not (
            ("\u3041" <= ch <= "\u3096")
            or ch in ("ー", "・", "ヴ")
        ):
            return False
    return True


def main() -> int:
    out_path = (
        pathlib.Path(__file__).resolve().parent.parent
        / "core-converter"
        / "src"
        / "main"
        / "resources"
        / "dict"
        / "base_dict.tsv"
    )
    out_path.parent.mkdir(parents=True, exist_ok=True)

    best_cost: dict[tuple[str, str], int] = {}
    for reading, surface, cost in CORE_SEEDS:
        best_cost[(reading, surface)] = min(best_cost.get((reading, surface), cost), cost)

    for filename in DICT_FILES:
        url = f"{MOZC_BASE_URL}/{filename}"
        print(f"Fetching {url} ...", file=sys.stderr)
        with urllib.request.urlopen(url, timeout=30) as resp:
            for raw_line in resp:
                line = raw_line.decode("utf-8", errors="ignore").rstrip("\r\n")
                parts = line.split("\t")
                if len(parts) < 5:
                    continue
                reading, _lid, _rid, cost_str, surface = parts[0], parts[1], parts[2], parts[3], parts[4]
                if not is_valid_reading(reading):
                    continue
                if not surface or len(surface) > 20 or "\t" in surface:
                    continue
                try:
                    cost = int(cost_str)
                except ValueError:
                    continue
                # 低コスト（高頻度）語彙のみ採用してサイズを抑える
                if cost > 7200:
                    continue
                key = (reading, surface)
                prev = best_cost.get(key)
                if prev is None or cost < prev:
                    best_cost[key] = cost

    by_reading: dict[str, list[tuple[int, str]]] = defaultdict(list)
    for (reading, surface), cost in best_cost.items():
        by_reading[reading].append((cost, surface))

    selected: list[tuple[int, str, str]] = []
    for reading, items in by_reading.items():
        items.sort(key=lambda x: (x[0], x[1]))
        for cost, surface in items[:MAX_PER_READING]:
            selected.append((cost, reading, surface))

    selected.sort(key=lambda x: (x[0], x[1], x[2]))
    selected = selected[:MAX_ENTRIES]
    # 読み込み時のTrie構築を安定させるため読み順・コスト順でソート
    selected.sort(key=lambda x: (x[1], x[0], x[2]))

    with out_path.open("w", encoding="utf-8", newline="\n") as f:
        for cost, reading, surface in selected:
            f.write(f"{reading}\t{surface}\t{cost}\n")

    size_kb = out_path.stat().st_size / 1024
    print(f"Wrote {len(selected)} entries to {out_path} ({size_kb:.1f} KB)", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
