# -*- coding: utf-8 -*-
import io, json, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))
for k in ["k.60d3f3cf4a", "k.fe50c4fe8a", "k.43ea8d83be", "k.169944091f", "k.6f080f2f3e"]:
    print(k, "->", repr(en.get(k)))
