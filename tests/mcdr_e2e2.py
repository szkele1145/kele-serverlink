# -*- coding: utf-8 -*-
"""进程内模拟 MCDR 完整链路：stdout 行 → Info → GeneralReactor → 命令执行。"""
import sys
import os
sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from mcdreforged.handler.impl.forge_handler import ForgeHandler
from mcdreforged.info_reactor.info import Info, InfoSource

h = ForgeHandler()

for line in [
    "[13:43:32] [Server thread/INFO]: <KeleBot> !!klsl status",
    "[13:43:32] [Server thread/INFO]: <KeleBot> !!MCDR reload all",
    "[13:43:32] [Server thread/INFO]: <Steve> !!qb list",
]:
    info = h.parse_server_stdout(line)
    print(f"{line}")
    print(f"  content={info.content!r} player={info.player!r} is_player={info.is_player}")
    print(f"  source={info.source}")
