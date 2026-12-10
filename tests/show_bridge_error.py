import io
import sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
t = io.open(r"C:\mcplugintest\verify2.log", encoding="utf-8", errors="replace").read()
i = t.find("Exception in thread KeleBridge")
print(t[i:i+900])
