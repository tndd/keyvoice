#!/usr/bin/env python3
"""評価文の読みを Google CGI API for Japanese Input で変換し、out/google.tsv に保存する。

送るのは公開の評価データだけ。左文脈は API にないので渡さない。
"""

from __future__ import annotations

import http.client
import json
import pathlib
import re
import time
import urllib.parse

HERE = pathlib.Path(__file__).resolve().parent
# IPv6 がつながらない環境で待たされないよう、IPv4 から張る。
CONNECTION = http.client.HTTPSConnection("www.google.com", timeout=20, source_address=("0.0.0.0", 0))


def convert(reading: str) -> list[str]:
    query = urllib.parse.urlencode({"langpair": "ja-Hira|ja", "text": reading})
    CONNECTION.request("GET", f"/transliterate?{query}")
    response = CONNECTION.getresponse()
    body = response.read()
    if response.status != 200:
        raise RuntimeError(f"HTTP {response.status}: {reading}")
    segments = json.loads(body)
    if not segments:
        # 長い文は空で返るので、読点などで分けて送る。
        parts = [p for p in re.split(r"(?<=[、。」）])", reading) if p]
        if len(parts) < 2:
            return [""]
        half = len(parts) // 2
        left, right = convert("".join(parts[:half])), convert("".join(parts[half:]))
        return [left[0] + right[0], *(t + right[0] for t in left[1:5]), *(left[0] + t for t in right[1:5])]
    best = "".join(s[1][0] for s in segments)
    results = [best]
    # 2位以下は、文節を1つだけ次の候補に替えたもの。
    for rank in range(1, 5):
        for i, segment in enumerate(segments):
            if rank < len(segment[1]):
                results.append("".join(s[1][rank if i == j else 0] for j, s in enumerate(segments)))
    return list(dict.fromkeys(results))[:10]


def main() -> int:
    out = HERE / "out/google.tsv"
    out.parent.mkdir(exist_ok=True)
    done = {}
    if out.exists():
        done = dict(line.split("\t", 1) for line in out.read_text(encoding="utf-8").splitlines())
    readings = {line.split("\t")[3] for line in (HERE / "data/cases.tsv").read_text(encoding="utf-8").splitlines()}
    with out.open("a", encoding="utf-8") as file:
        for reading in sorted(readings - done.keys()):
            file.write("\t".join([reading, *convert(reading)]) + "\n")
            file.flush()
            time.sleep(0.05)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
