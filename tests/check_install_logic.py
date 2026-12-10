import io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
p = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(p, encoding="utf-8").read()
for fn in ["def download(", "def install("]:
    i = t.find(fn)
    print("===", fn, "===")
    print(t[i:i+1600])
