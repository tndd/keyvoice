#!/usr/bin/env python3
"""公開の評価データを取得し、1つの TSV（data/cases.tsv）にまとめる。

列: 組 / 種別 / 左文脈 / 読み / 正解（複数は ␟ 区切り）/ 許す順位
種別: expect（正解と一致）, match（正規表現に一致）, notmatch（一致しない）
"""

from __future__ import annotations

import json
import pathlib
import re
import sys
import unicodedata
import urllib.request

MOZC = "https://raw.githubusercontent.com/google/mozc/83e3c2bc7dd937cdfaeefc12dffce68a1e4a58bb/src/data/test/quality_regression_test"
SOURCES = {
    "ajimee.json": "https://raw.githubusercontent.com/azooKey/AJIMEE-Bench/main/JWTD_v2/v1/evaluation_items.json",
    "mozc_oss.tsv": f"{MOZC}/oss.tsv",
    "mozc_regression.tsv": f"{MOZC}/regression.tsv",
}
DATA = pathlib.Path(__file__).resolve().parent / "data"
SEP = "\u241f"


def hiragana(text: str) -> str:
    return "".join(chr(ord(c) - 0x60) if "ァ" <= c <= "ヶ" else c for c in text)


def main() -> int:
    DATA.mkdir(exist_ok=True)
    # 引数に取得済みのディレクトリを渡すと、そこから読む。
    source = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else DATA
    for name, url in SOURCES.items():
        if not (source / name).exists():
            urllib.request.urlretrieve(url, source / name)

    rows = []
    for item in json.loads((source / "ajimee.json").read_text(encoding="utf-8")):
        name = "ajimee-文脈あり" if item["context_text"] else "ajimee"
        rows.append((name, "expect", item["context_text"], hiragana(item["input"]), SEP.join(item["expected_output"]), 1))
    for name in ("mozc_oss", "mozc_regression"):
        for line in (source / f"{name}.tsv").read_text(encoding="utf-8").splitlines():
            if line.startswith("#") or not line.strip():
                continue
            _, key, value, command = line.split("\t")[:4]
            found = re.fullmatch(r"Conversion (Expected|Match|Not Match)(?: (\d+))?", command.strip())
            if not found:
                continue
            kind = {"Expected": "expect", "Match": "match", "Not Match": "notmatch"}[found[1]]
            rows.append((name, kind, "", unicodedata.normalize("NFC", key), value, int(found[2] or 0) + 1))
    with (DATA / "cases.tsv").open("w", encoding="utf-8") as out:
        for row in rows:
            out.write("\t".join(str(v).replace("\t", " ") for v in row) + "\n")
    print(f"{len(rows)} 件を {DATA / 'cases.tsv'} に書き出しました")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
