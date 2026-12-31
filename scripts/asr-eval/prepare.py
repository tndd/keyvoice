"""作業ディレクトリの公開データを、端末に送るPCMとホスト側の正解に分離する。"""
import io
import json
from pathlib import Path
import random

import numpy as np
import pyarrow.parquet as pq
import soundfile as sf

root = Path("bench")
root.mkdir(exist_ok=True)
refs = {}


def save(name, source, ref, audio, rate):
    if rate != 16000 or audio.ndim != 1 or not 0 < len(audio) <= 960000:
        raise ValueError(name)
    sf.write(root / (name + ".pcm"), audio, rate, format="RAW", subtype="PCM_16", endian="LITTLE")
    refs[name] = [source, ref, len(audio) / rate]


# 同じ文章の話者違いを二重に抽出しない。
texts = set()
lines = Path("test.tsv").read_text().splitlines()
for line in random.Random(53).sample(lines, len(lines)):
    uid, file, ref, *_ = line.split("\t")
    if uid in texts:
        continue
    texts.add(uid)
    save(f"f{len(texts):03}", file, ref, *sf.read(Path("test") / file))
    if len(texts) == 50:
        break

rng = np.random.default_rng(53)
table = pq.read_table("reazon.parquet")
indices = random.Random(53).sample(range(len(table)), 50)
for i, row in enumerate(table.take(indices).to_pylist()):
    audio, rate = sf.read(io.BytesIO(row["audio"]["bytes"]))
    save(f"r{i:03}", indices[i], row["transcription"], audio, rate)
    if i < 10:
        noise = rng.normal(size=len(audio)) * np.sqrt(np.mean(audio**2) / 10)
        save(f"n{i:03}", indices[i], row["transcription"], audio + noise, rate)

save("silence", "", "", np.zeros(48000), 16000)
commands = Path(__file__).with_name("commands.txt").read_text().splitlines()
for i, text in enumerate(commands):
    key = f"t{i:03}"
    pcm = root / (key + ".pcm")
    if pcm.exists():
        refs[key] = ["Kyoko", text, pcm.stat().st_size / 32000]
Path("refs.json").write_text(json.dumps(refs, ensure_ascii=False))
