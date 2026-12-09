# -*- coding: utf-8 -*-
"""验证：伪造玩家加入日志 → MCDR 认为玩家在线。"""
import sys
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from mcdreforged.handler.impl.forge_handler import ForgeHandler

h = ForgeHandler()
join_line = "[20:33:34] [Server thread/INFO] [minecraft/MinecraftServer]: KeleBot[/127.0.0.1:12345] logged in with entity id 1 at (0.0, 64.0, 0.0)"
cmd_line = "[20:33:34] [Server thread/INFO] [minecraft/MinecraftServer]: <KeleBot> !!qb list"

info = h.parse_server_stdout(join_line)
print("join parse: content=%r player=%r" % (info.content, info.player))
print("parse_player_joined:", h.parse_player_joined(info))

info2 = h.parse_server_stdout(cmd_line)
print("cmd parse: content=%r player=%r is_player=%r" % (
    info2.content, info2.player, info2.is_player))
