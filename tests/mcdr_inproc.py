# -*- coding: utf-8 -*-
"""用 MCDR 进程内 API 完整模拟：stdout 行 → Info → reactor → 命令执行。"""
import sys
import os
sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from mcdreforged.handler.impl.vanilla_handler import VanillaHandler
from mcdreforged.info_reactor.info import Info, InfoSource

h = VanillaHandler()

for line in [
    "[13:43:32] [Server thread/INFO]: <KeleBot> !!MCDR reload all",
    "[13:43:32] [Server thread/INFO]: <KeleBot> !!qb list",
]:
    info = h.parse_server_stdout(line)
    print(line)
    print("  content=%r" % info.content)
    print("  player=%r is_player=%r" % (info.player, info.is_player))
