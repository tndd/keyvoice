"""同一発話で比較する。欠落や重複がある計測は集計しない。"""
import json
from pathlib import Path
import sys
import unicodedata

import numpy as np
from rapidfuzz.distance.Levenshtein import distance


def norm(text):
    return "".join(
        c for c in unicodedata.normalize("NFKC", text).lower()
        if not c.isspace() and not unicodedata.category(c).startswith("P")
    )


if len(sys.argv) < 2:
    raise SystemExit("採点する JSONL ファイルを指定してください")

refs = json.loads(Path("refs.json").read_text())
errors = {}
for file in sys.argv[1:]:
    results = [json.loads(line) for line in Path(file).read_text().splitlines()]
    rows = {r["id"]: r for r in results}
    if len(rows) != len(results) or rows.keys() != refs.keys():
        raise ValueError(f"{file} の検体が一致しません")
    print(file, "無音出力", repr(rows["silence"]["text"]))
    print("集合 件数 誤り 文字数 CER(%) 生編集距離 空出力 処理時間ms(p50/p95)")
    for group in ("f", "r", "fr", "n", "t"):
        keys = sorted(k for k in refs if k[0] in group)
        if not keys:
            continue
        pairs = [(refs[k][1], rows[k]["text"]) for k in keys]
        size = np.array([len(norm(a)) for a, _ in pairs])
        edits = np.array([distance(norm(a), norm(b)) for a, b in pairs])
        raw = sum(distance(a, b) for a, b in pairs)
        ms = np.percentile([rows[k]["ms"] for k in keys], [50, 95])
        print(group, len(keys), edits.sum(), size.sum(), round(100 * edits.sum() / size.sum(), 2),
              raw, sum(not b for _, b in pairs), ms.round(1))
        if group == "fr":
            errors[file] = edits
            lengths = size

# 第1引数のモデルと各モデルの差を発話単位でペアにして再抽出。
if len(errors) > 1:
    base = sys.argv[1]
    idx = np.random.default_rng(53).integers(len(lengths), size=(10000, len(lengths)))
    for other in sys.argv[2:]:
        delta = errors[base] - errors[other]
        spread = 100 * delta[idx].sum(1) / lengths[idx].sum(1)
        print(base, "-", other, "勝/同/負", (delta < 0).sum(), (delta == 0).sum(), (delta > 0).sum(),
              "CER差の95%区間(pt)", np.percentile(spread, [2.5, 97.5]).round(2))
