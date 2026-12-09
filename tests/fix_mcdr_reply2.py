# -*- coding: utf-8 -*-
"""updater：!!klsl 命令结果回传 QQ 群（回传文件机制）。"""
import io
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


# 1) import threading + 回传工具（放在 on_info 之前）
rep('''# --------------------------------------------------------------------------- #
# mod → MCDR 命令转发
# --------------------------------------------------------------------------- #
_MARKER = re.compile(r"\\[KELE_MCDR\\]\\s*(.+)")''',
    '''# --------------------------------------------------------------------------- #
# mod → MCDR 命令转发 + 结果回传 QQ 群
# --------------------------------------------------------------------------- #
_MARKER = re.compile(r"\\[KELE_MCDR\\]\\s*(.+)")

_pending_group = threading.local()


def _reply_file(server):
    """mod ↔ 插件的回传文件（mod 的 config 目录下）。"""
    try:
        base = Path(server.get_data_folder()).parent.parent
        return base / "config" / "keleserverlink" / "mcdr_reply.json"
    except Exception:
        return None


def push_reply(server, group, text):
    """插件 → mod：把一条要发到 QQ 群的结果追加进回传文件。"""
    f = _reply_file(server)
    if f is None or not group:
        return
    try:
        data = {}
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
        arr = data.get("replies") or []
        arr.append({"group": group, "text": text})
        data["replies"] = arr
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception as e:
        try:
            server.logger.warning(f"[Updater] 写回传文件失败: {e}")
        except Exception:
            pass


def read_pending(server):
    """mod → 插件：读取待执行请求（群号 + 命令）。"""
    f = _reply_file(server)
    if f is None or not f.exists():
        return None
    try:
        data = json.loads(f.read_text(encoding="utf-8"))
        p = data.get("pending")
        return p if isinstance(p, dict) and p.get("cmd") else None
    except Exception:
        return None


def pop_pending(server):
    """插件读完 pending 后清掉（避免重复执行）。"""
    f = _reply_file(server)
    if f is None or not f.exists():
        return
    try:
        data = json.loads(f.read_text(encoding="utf-8"))
        data["pending"] = None
        f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception:
        pass''', "reply utils")

# 2) on_info：读 pending，取群号
rep('''    cmd = m.group(1).strip()
    if not cmd:
        return
    cfg = load_config(server)
    allow = cfg.get("mcdr_command_allow") or []''',
    '''    cmd = m.group(1).strip()
    if not cmd:
        return
    # mod 把发起群号写在 pending 里 —— 执行结果要发回那个群
    pending = read_pending(server)
    if pending and pending.get("cmd") == cmd:
        _pending_group.group = pending.get("group")
        pop_pending(server)
    else:
        _pending_group.group = None
    cfg = load_config(server)
    allow = cfg.get("mcdr_command_allow") or []''', "on_info pending")

# 3) !!klsl 命令回传（on_load 内部的三个命令）
rep('''    def cmd_check(src):
        src.reply("§a检查完成（详见控制台日志）")''',
    '''    def cmd_check(src):
        src.reply("§a检查完成（详见控制台日志）")
        g = getattr(_pending_group, "group", None)
        if g:
            push_reply(server, g, "检查完成（详见控制台日志）")''', "cmd_check")

rep('''    def cmd_update(src):
        src.reply("§e开始下载最新版本…")
        check_and_update(server, load_config(server), auto=True)
        src.reply("§a完成，§l重启服务器§r§a后生效")''',
    '''    def cmd_update(src):
        g = getattr(_pending_group, "group", None)
        if g:
            push_reply(server, g, "开始下载最新版本…")
        src.reply("§e开始下载最新版本…")
        check_and_update(server, load_config(server), auto=True, notify_group=g)
        src.reply("§a完成，§l重启服务器§r§a后生效")
        if g:
            push_reply(server, g, "完成，重启服务器后生效")''', "cmd_update")

# 4) check_and_update 关键节点回传
rep('''def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool) -> None:''',
    '''def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool,
                     notify_group=None) -> None:''', "sig")

rep('''                if local_md5 == remote_md5:
                    server.logger.info(
                        f"[Updater] 已是最新（内容一致 {local_size} 字节；"
                        f"远端 {fmt_ts(remote_ts) if remote_ts else '未知'} 上传）")
                    return''',
    '''                if local_md5 == remote_md5:
                    server.logger.info(
                        f"[Updater] 已是最新（内容一致 {local_size} 字节；"
                        f"远端 {fmt_ts(remote_ts) if remote_ts else '未知'} 上传）")
                    if notify_group:
                        push_reply(server, notify_group,
                                   f"已是最新（内容一致 {local_size} 字节），无需更新")
                    return''', "md5 same")

rep('''        server.logger.info(f"[Updater] 发现新版本 {tag} → {name}")
        if not auto:
            return
        installed = install(server, cfg, asset, mods_dir)
        server.logger.info(f"[Updater] 安装完成: {installed}")''',
    '''        server.logger.info(f"[Updater] 发现新版本 {tag} → {name}")
        if notify_group:
            push_reply(server, notify_group, f"发现新版本 {tag} → {name}，开始下载…")
        if not auto:
            return
        installed = install(server, cfg, asset, mods_dir)
        server.logger.info(f"[Updater] 安装完成: {installed}")
        if notify_group:
            push_reply(server, notify_group, f"已安装 {installed}\\n重启服务器后生效")''',
    "install done")

rep('''    except Exception as e:
        server.logger.warning(f"[Updater] 检查更新失败（不影响开服）: {e}")''',
    '''    except Exception as e:
        server.logger.warning(f"[Updater] 检查更新失败（不影响开服）: {e}")
        if notify_group:
            push_reply(server, notify_group, f"更新失败: {e}")''', "except")

# 5) import threading
if "import threading" not in t:
    t = t.replace("import json", "import json\nimport threading", 1)
    print("  ok: import threading")

if t != o:
    io.open(UPD, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
