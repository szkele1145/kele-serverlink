# SPDX-License-Identifier: GPL-3.0-only
"""Regenerate the QQ face table from PF-GUGUBot v2.2.4 data. See LICENSE."""
import argparse
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]


def generate(module, faces, check):
    base = ROOT / module / "src/main"
    java = base / "java/com/kele/serverlink/util/QQEmoji.java"
    source = java.read_text(encoding="utf-8")
    lang = json.loads((base / "resources/keleserverlink/lang/zh_cn.json").read_bytes())
    keys = dict(re.findall(r'Map.entry\("(\d+)", Lang.t\("([^"]+)"\)\)', source))
    rows = []
    for face, text in faces.items():
        if not face.isdecimal():
            raise ValueError(face)
        if face in keys:
            key = keys[face]
            if lang[key] != text:
                raise ValueError(f"{module}: inconsistent translation for {face} ({key})")
            value = f'Lang.t("{key}")'
        else:
            value = json.dumps(text, ensure_ascii=False)
        rows.append(f'            Map.entry("{face}", {value})')
    marker = "FACES = Map.ofEntries(\n"
    start = source.index(marker) + len(marker)
    end = source.index("\n    );", start)
    result = source[:start] + ",\n".join(rows) + source[end:]
    if result != source:
        if check:
            raise SystemExit(f"Out of date: {java}")
        java.write_text(result, encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    table = json.loads((ROOT / "tests/data/qq_emoji.json").read_bytes())
    for name in ("common", "common26"):
        generate(name, table, args.check)
