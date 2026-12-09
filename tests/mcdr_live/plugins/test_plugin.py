# -*- coding: utf-8 -*-
"""测试插件：注册 !!TESTCMD，执行时写 hit.txt；并记录所有 info。"""
import os
from mcdreforged.api.all import *

BASE = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"
HIT = os.path.join(BASE, "hit.txt")
INFO = os.path.join(BASE, "info.txt")


def on_load(server, prev):
    server.register_command(
        Literal("!!TESTCMD").runs(lambda src: open(HIT, "a", encoding="utf-8").write(
            "HIT by " + type(src).__name__ + " perms=" + str(src.get_permission_level()) + "\n"))
    )
    server.logger.info("TESTPLUGIN LOADED")


def on_info(server, info):
    with open(INFO, "a", encoding="utf-8") as f:
        f.write("content=%r player=%r is_player=%r is_user=%r src=%r\n" % (
            info.content, info.player, info.is_player, info.is_user, info.source))
