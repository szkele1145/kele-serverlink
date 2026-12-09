# -*- coding: utf-8 -*-
"""MCDR 命令结果回传 QQ 群。

机制：
- mod 收到 #mcdr <cmd> 时：伪造玩家聊天（MCDR 接住执行），同时把
  {群号, 命令} 写进 mcdr_reply.json 的 pending 槽
- MCDR 插件执行完后把结果文本追加进 mcdr_reply.json 的 replies 数组
- mod 每秒轮询该文件，把 replies 发到对应群，然后清空

文件格式（JSON）：
{
  "pending": {"group": "...", "cmd": "..."},   # mod 写，插件读
  "replies": [ {"group": "...", "text": "..."} ]  # 插件写，mod 读走即删
}
"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

UPD = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(UPD, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# ---------- 1) 回传文件工具 ----------
rep('''def on_info(server: PluginServerInterface, info):''',
    '''def _reply_file(server: PluginServerInterface):
    """mod ↔ 插件的回传文件（放在 mod 的 config 目录下）。"""
    base = Path(server.get_data_folder()).parent.parent
    return base / "config" / "keleserverlink" / "mcdr_reply.json"


def push_reply(server: PluginServerInterface, group: str, text: str):
    """插件 → mod：把一条要发到 QQ 群的结果追加进回传文件。"""
    f = _reply_file(server)
    data = {}
    try:
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
    except Exception:
        data = {}
    arr = data.get("replies") or []
    arr.append({"group": group, "text": text})
    data["replies"] = arr
    try:
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception as e:
        server.logger.warning(f"[Updater] 写回传文件失败: {e}")


def read_pending(server: PluginServerInterface):
    """mod → 插件：读取待执行的请求（群号 + 命令）。"""
    f = _reply_file(server)
    try:
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
            return data.get("pending") or None
    except Exception:
        pass
    return None


def pop_pending(server: PluginServerInterface):
    """插件读完 pending 后清掉（避免重复执行）。"""
    f = _reply_file(server)
    try:
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
            data["pending"] = None
            f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception:
        pass


def on_info(server: PluginServerInterface, info):''', "reply channel utils")

# ---------- 2) on_info 里处理 pending 请求（代替伪造聊天） ----------
rep('''    server.logger.info(f"[Updater] 转发给 MCDR 执行: {cmd}")
    try:
        server.execute(cmd)
    except Exception as e:
        server.logger.warning(f"[Updater] 执行失败: {e}")''',
    '''    server.logger.info(f"[Updater] 转发给 MCDR 执行: {cmd}")
    try:
        server.execute(cmd)
    except Exception as e:
        server.logger.warning(f"[Updater] 执行失败: {e}")''', "keep marker exec")

print("---- updater side done ----")
io.open(UPD, "w", encoding="utf-8", newline="\n").write(t)
