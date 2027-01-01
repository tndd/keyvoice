#!/usr/bin/env python3
"""変換結果（読み + 候補の TSV）を採点する。 例: score.py out/keyvoice.tsv out/google.tsv"""

from __future__ import annotations

import pathlib
import re
import sys
import unicodedata

HERE = pathlib.Path(__file__).resolve().parent


def norm(text: str) -> str:
    return unicodedata.normalize("NFKC", text)


def distance(a: str, b: str) -> int:
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        last, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            last, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, last + (x != y))
    return row[-1]


def main() -> int:
    cases = [l.split("\t") for l in (HERE / "data/cases.tsv").read_text(encoding="utf-8").splitlines()]
    misses = "--misses" in sys.argv
    for name in [a for a in sys.argv[1:] if not a.startswith("--")]:
        # キーは「左文脈 + 読み」。左文脈を使わない結果は読みだけで引く。
        results = {}
        for line in pathlib.Path(name).read_text(encoding="utf-8").splitlines():
            key, *texts = line.split("\t")
            results[key] = [norm(t) for t in texts]
        print(f"== {name}")
        totals: dict[str, list[float]] = {}
        for suite, kind, context, reading, answer, rank in cases:
            texts = results.get(f"{context}|{reading}", results.get(reading, []))
            top = texts[0] if texts else ""
            total = totals.setdefault(suite, [0, 0, 0, 0, 0])
            if kind == "expect":
                answers = [norm(a) for a in answer.split("\u241f")]
                first = any(a in texts[: int(rank)] for a in answers)
                five = any(a in texts[: max(5, int(rank))] for a in answers)
                best = min(answers, key=lambda a: distance(top, a))
                total[3] += distance(top, best)
                total[4] += len(best)
            else:
                first = five = (re.search(norm(answer), top) is not None) == (kind == "match")
            total[0] += 1
            total[1] += first
            total[2] += five
            if misses and not first:
                print(f"  {suite}\t{reading}\t{'/'.join(texts[:3])}\t{kind}:{answer}")
        for suite, (count, one, five, errors, length) in totals.items():
            print(f"{suite:16} n={count:.0f} 先頭 {one / count:6.1%} 5位以内 {five / count:6.1%} 文字誤り率 {errors / max(1, length):6.2%}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
