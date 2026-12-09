# -*- coding: utf-8 -*-
"""直接读 MCDR 的 server stdout 管道机制，确认为什么伪造行没被读取。"""
import sys, os, inspect
sys.stdout.reconfigure(encoding="utf-8", errors="replace")

# 1) MCDR 怎么读服务器 stdout
from mcdreforged.server import Server
import mcdreforged.server as srv_mod
for name, obj in vars(Server).items():
    if callable(obj) and ('stdout' in name.lower() or 'read' in name.lower()
                          or 'process' in name.lower()):
        try:
            src = inspect.getsource(obj)
            print('===', name, '===')
            print(src[:1200])
        except Exception:
            pass
