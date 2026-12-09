# -*- coding: utf-8 -*-
import io, sys, os
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
DST = r"C:\mcdrtest"
PY = sys.executable
cfg = f"""language: zh_cn
start_command: "{PY}" fake_server.py
advanced_console: false
working_directory: {DST}
"""
io.open(os.path.join(DST, "config.yml"), "w", encoding="utf-8", newline="\n").write(cfg)
print(cfg)
