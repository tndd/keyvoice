#!/usr/bin/env python3
"""Mozc OSS の辞書と接続コスト表から、Viterbi ラティス用の辞書を生成するスクリプト。

base_dict.tsv（単語候補・予測・曖昧補正用）はそのまま使い、文節変換だけがここの出力を読む。
先に build_base_dict.py を実行しておくこと。

出力（core-converter/src/main/resources/dict/、すべてビッグエンディアン）:
  connection.dat  int32 右ID数 R, int32 左ID数 L, int32 名詞の右ID, int32 名詞の左ID,
                  int32 数詞の左IDの先頭, int32 数詞の左IDの末尾, int16[R*L]
                  ID は使っているものだけに詰め直す。0 は文頭・文末。
  lattice.dat     int32 読み数 N, int32 品詞の組の数 P, int32 記号の数 S,
                  P 個の (u16 左ID, u16 右ID), S 個の (u16 文字, u16 品詞の組), int32[N+1] 各読みの開始位置, 本体
                  読みは1字を下位1バイトで持つ（かなは U+30xx に収まる）。並びはその符号順。1件分は
                  u8 読みの字数, u8[] 読み, u8 語数,
                  語ごとに u8 表記の長さ, 表記(UTF-16), u16 品詞の組, u16 コスト
                  表記の長さ 0 は読みと同じ、255 は読みのカタカナ。
                  コストの最上位ビットは「前の語にくっつく語」（区切りをまとめる）の印。
"""

from __future__ import annotations

import array
import pathlib
import struct
import sys
import urllib.request

from build_base_dict import ARCHAIC_PATTERNS, CORE_SEEDS, NATURAL_HIRAGANA, is_hiragana_only, is_valid_reading

# 接続表と辞書の ID は対応しているので、同じコミットから取る。
MOZC_COMMIT = "83e3c2bc7dd937cdfaeefc12dffce68a1e4a58bb"
MOZC_BASE_URL = f"https://raw.githubusercontent.com/google/mozc/{MOZC_COMMIT}/src/data/dictionary_oss"

DICT_DIR = pathlib.Path(__file__).resolve().parent.parent / "core-converter/src/main/resources/dict"

# 自立語のひらがな表記は、漢字の表記より後ろにする（もうすぐつきます → 付きます・着きます）。
HIRAGANA_PENALTY = 1500
# base_dict の独自語（Android など Mozc にない表記）に使う名詞の ID とコスト。
NOUN_ID_DESC = "名詞,一般,*,*,*,*,*"
EXTRA_NOUN_COST = 5000
# 「居る」「事」は、ふだんかなで書く表記を先にする。
FORMAL_KANJI_PENALTY = 1500
SHORT_KATAKANA_PENALTY = 1000
# 接続表は時の名詞の直後に名詞が来る形を高く見るので、基本語の時の名詞は安くする（昨日会社に > 機能会社に）。
TIME_NOUN_BONUS = 2800
# 必須語彙の名詞は、コスト差の小さい同音語より先にする（変換精度 > 変換制度、その件 > その県）。
SEED_BONUS = 1000
PREFERRED_NOUNS = {("けん", "件")}

# 打ったまま通す記号・数字。Mozc の辞書にないものも、品詞の ID を付けて前後とつなぐ。
SYMBOL_CLASSES = {
    "記号,読点,*,*,*,*,、": "、，,",
    "記号,句点,*,*,*,*,。": "。．.",
    "記号,句点,*,*,*,*,?": "？?",
    "記号,句点,*,*,*,*,!": "！!",
    "記号,括弧開,*,*,*,*,*": "「『（(【［[〈《〔｛{“",
    "記号,括弧閉,*,*,*,*,*": "」』）)】］]〉》〕｝}”",
    "記号,一般,*,*,*,*,*": "・…‥〜～：；:;／/＆&＋+－-＝=％%＃#＠@＊*※→←↑↓　 ",
    "名詞,数,アラビア数字,*,*,*,*": "0123456789０１２３４５６７８９",
    "記号,アルファベット,*,*,*,*,*": "".join(chr(c + o) for o in (0, 0xFEE0) for b in (65, 97) for c in range(b, b + 26)),
}


def katakana(text: str) -> str:
    return "".join(chr(ord(c) + 0x60) if "ぁ" <= c <= "ゖ" else c for c in text)


def fetch(name: str, source: pathlib.Path | None) -> list[str]:
    if source is not None:
        return (source / name).read_text(encoding="utf-8").splitlines()
    url = f"{MOZC_BASE_URL}/{name}"
    print(f"Fetching {url} ...", file=sys.stderr)
    with urllib.request.urlopen(url, timeout=60) as resp:
        return resp.read().decode("utf-8").splitlines()


# 拡張子を .bin にすると APK に無圧縮で入る（app の noCompress）ので .dat にする。
def main() -> int:
    # 引数にダウンロード済みのディレクトリを渡すと、そこから読む。
    source = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else None
    ids: dict[int, list[str]] = {}
    for line in fetch("id.def", source):
        number, desc = line.split(" ", 1)
        ids[int(number)] = desc.split(",")
    noun_id = next(i for i, f in ids.items() if ",".join(f) == NOUN_ID_DESC)

    seeds = {(reading, surface) for reading, surface, _, pos in CORE_SEEDS if pos == "N"} | PREFERRED_NOUNS
    words: dict[str, dict[tuple[str, int, int], int]] = {}
    found: set[tuple[str, str]] = set()
    for index in range(10):
        for line in fetch(f"dictionary{index:02d}.txt", source):
            reading, lid, rid, cost, surface = line.split("\t")[:5]
            lid, rid, cost = int(lid), int(rid), int(cost)
            if not is_valid_reading(reading) or any(ch in surface for ch in "ゐゑヰヱ"):
                continue
            reading = reading.replace("ヴ", "ゔ")
            if len(surface) > 254:
                continue
            major, sub = ids[lid][0], ids[lid][1]
            if major in ("記号", "フィラー", "その他"):
                continue
            functional = major in ("助詞", "助動詞") or sub in ("非自立", "接尾")
            independent = major in ("名詞", "動詞", "形容詞") and not functional
            if major in ("動詞", "形容詞") and any(p in ids[lid][4] for p in ARCHAIC_PATTERNS):
                continue
            # 「デス」「デモ」のような付属語のカタカナ表記は、候補を埋めるだけなので入れない。
            if (functional and major != "名詞") and surface == katakana(reading) != reading:
                continue
            if independent and is_hiragana_only(surface) and reading not in NATURAL_HIRAGANA:
                cost += HIRAGANA_PENALTY
            if (major == "動詞" and reading.startswith("い") and surface.startswith("居")) or (reading, surface) == ("こと", "事"):
                cost += FORMAL_KANJI_PENALTY
            # 短いカタカナ語は文中の動詞と紛れやすい（雨がフル → 降る）。
            if len(reading) <= 2 and surface == katakana(reading):
                cost += SHORT_KATAKANA_PENALTY
            if major == "名詞" and (reading, surface) in seeds:
                cost = max(0, cost - (TIME_NOUN_BONUS if sub == "副詞可能" else SEED_BONUS))
            found.add((reading, surface))
            entry = words.setdefault(reading, {})
            key = (surface, lid, rid)
            entry[key] = min(cost, entry.get(key, 65535))

    # Mozc にない独自語。複数の語に分けられる定型句はラティスで組み立つので、名詞だけ足す。
    for reading, surface, _, pos in CORE_SEEDS:
        if pos == "N" and (reading, surface) not in found:
            words.setdefault(reading, {})[(surface, noun_id, noun_id)] = EXTRA_NOUN_COST

    by_desc = {",".join(f): i for i, f in ids.items()}
    symbols = {char: by_desc[desc] for desc, chars in SYMBOL_CLASSES.items() for char in chars}

    lines = fetch("connection_single_column.txt", source)
    size = int(lines[0])
    assert len(lines) == size * size + 1, "接続表の大きさが合いません"

    lids = sorted({0} | {k[1] for e in words.values() for k in e} | set(symbols.values()))
    rids = sorted({0} | {k[2] for e in words.values() for k in e} | set(symbols.values()))
    lid_map = {v: i for i, v in enumerate(lids)}
    rid_map = {v: i for i, v in enumerate(rids)}

    matrix = array.array("h", (int(lines[1 + r * size + l]) for r in rids for l in lids))
    if sys.byteorder == "little":
        matrix.byteswap()
    numbers = [lid_map[i] for i in lids if ids[i][:2] == ["名詞", "数"]]
    assert numbers == list(range(numbers[0], numbers[-1] + 1))
    header = struct.pack(">6i", len(rids), len(lids), rid_map[noun_id], lid_map[noun_id], numbers[0], numbers[-1])
    (DICT_DIR / "connection.dat").write_bytes(header + matrix.tobytes())

    pairs: dict[tuple[int, int], int] = {}

    def pair(lid: int, rid: int) -> int:
        return pairs.setdefault((lid_map[lid], rid_map[rid]), len(pairs))

    symbol_table = b"".join(struct.pack(">HH", ord(c), pair(i, i)) for c, i in sorted(symbols.items()))
    body = bytearray()
    offsets = []
    for reading in sorted(words):
        entries = sorted(words[reading].items(), key=lambda x: (x[1], x[0]))[:255]
        offsets.append(len(body))
        assert all(0x3000 <= ord(c) <= 0x30FF for c in reading), reading
        body += bytes([len(reading)]) + bytes(ord(c) & 0xFF for c in reading) + bytes([len(entries)])
        for (surface, lid, rid), cost in entries:
            if surface == reading:
                body.append(0)
            elif surface == katakana(reading):
                body.append(255)
            else:
                raw = surface.encode("utf-16-be")
                body.append(len(raw) // 2)
                body += raw
            assert cost < 0x8000
            major, sub = ids[lid][0], ids[lid][1]
            attached = major == "助動詞" or sub in ("接尾", "接続助詞")
            body += struct.pack(">HH", pair(lid, rid), cost | (0x8000 if attached else 0))
    offsets.append(len(body))
    assert len(pairs) < 0x10000
    (DICT_DIR / "lattice.dat").write_bytes(
        struct.pack(">3i", len(words), len(pairs), len(symbols))
        + b"".join(struct.pack(">HH", *p) for p in pairs)
        + symbol_table
        + struct.pack(f">{len(offsets)}i", *offsets)
        + body
    )

    total = sum(len(e) for e in words.values())
    print(
        f"Wrote {total} words / {len(words)} readings, connection {len(rids)}x{len(lids)}",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
