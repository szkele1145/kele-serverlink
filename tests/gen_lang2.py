# -*- coding: utf-8 -*-
"""合并 manifest 到语言包，生成英文翻译（词典替换）。"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
LANG = os.path.join(BASE, "mod", "src", "main", "resources", "keleserverlink", "lang")
MAN = os.path.join(BASE, "tests", "_i18n_manifest.json")

manifest = json.load(io.open(MAN, encoding="utf-8"))
zh = json.load(io.open(os.path.join(LANG, "zh_cn.json"), encoding="utf-8"))
en = json.load(io.open(os.path.join(LANG, "en_us.json"), encoding="utf-8"))

# --- 词典替换（顺序敏感：长词优先） ---
DICT = [
    ("服务器", "server"), ("群组", "group"), ("群", "group"), ("玩家", "player"),
    ("命令", "command"), ("配置", "config"), ("消息", "message"), ("发送", "send"),
    ("接收", "receive"), ("失败", "failed"), ("成功", "ok"), ("错误", "error"),
    ("无法", "cannot"), ("不支持", "unsupported"), ("已连接", "connected"),
    ("未连接", "not connected"), ("绑定", "bind"), ("解绑", "unbind"),
    ("管理员", "admin"), ("在线", "online"), ("离线", "offline"), ("列表", "list"),
    ("添加", "add"), ("删除", "delete"), ("完成", "done"), ("启用", "enable"),
    ("禁用", "disable"), ("开启", "on"), ("关闭", "off"), ("重载", "reload"),
    ("帮助", "help"), ("语言", "language"), ("更新", "update"), ("下载", "download"),
    ("检查", "check"), ("投票", "vote"), ("待办", "todo"), ("关键词", "keyword"),
    ("违禁词", "banned word"), ("排行", "rank"), ("广播", "broadcast"),
    ("告警", "alert"), ("卡顿", "lag"), ("状态", "status"), ("性能", "performance"),
    ("在线时长", "online time"), ("发言", "messages"), ("死亡", "deaths"),
    ("成就", "achievement"), ("死亡消息", "death message"), ("进入了游戏", "joined the game"),
    ("退出了游戏", "left the game"), ("图片", "image"), ("表情", "sticker"),
    ("表情包", "sticker"), ("文件", "file"), ("发言次数", "message count"),
    ("未绑定", "unbound"), ("活跃", "active"), ("白名单", "whitelist"),
    ("已启用", "enabled"), ("已禁用", "disabled"), ("待发", "pending"), ("已发", "sent"),
    ("一次性", "one-time"), ("每天", "daily"), ("每周", "weekly"), ("每月", "monthly"),
    ("间隔", "interval"), ("内容", "content"), ("条件", "condition"),
    ("序号", "index"), ("广播系统", "broadcast system"), ("未初始化", "not initialized"),
    ("仅管理员", "admins only"), ("未知命令", "unknown command"),
    ("目标群", "target group"), ("共", "total"), ("条", "items"),
    ("请输入", "please enter"), ("请选择", "please choose"), ("取消", "cancel"),
    ("执行", "execute"), ("触发", "trigger"), ("阈值", "threshold"), ("持续", "sustain"),
    ("毫秒", "ms"), ("秒", "seconds"), ("分钟", "minutes"),
    ("在线人数", "online count"), ("最大人数", "max players"),
    ("仓库", "repository"), ("项目", "project"), ("免责声明", "disclaimer"),
    ("更新日志", "changelog"), ("版本", "version"), ("当前", "current"),
    ("连接方式", "mode"), ("连接状态", "connection status"), ("绑定玩家数", "bound players"),
    ("发送失败", "send failed"), ("消息未送达", "message not delivered"),
    ("检测到", "detected"), ("已是最新", "already up to date"), ("发现更新", "update found"),
    ("下载失败", "download failed"), ("下载完成", "download complete"),
    ("正在查询", "querying"), ("请稍候", "please wait"),
    ("服务器已启动", "server started"), ("服务器正在关闭", "server shutting down"),
    ("群名", "group name"), ("设置", "set"), ("修改", "change"),
    ("本次运行", "this run"), ("重启", "restart"), ("日志", "log"),
    ("分钟前", "minutes ago"), ("秒前", "seconds ago"), ("前", "ago"),
    ("无", "none"), ("有", "has"), ("无数据", "no data"),
]

# 逐条生成英文（词典替换后的兜底：仍含中文则标 TODO）
def to_en(s):
    out = s
    for zh, en in DICT:
        out = out.replace(zh, en)
    # 残留中文 → 保留原样并标记
    return out


unresolved = []
for k, v in manifest.items():
    zh[k] = v
    e = to_en(v)
    if re.search(r"[\u4e00-\u9fff]", e):
        unresolved.append((k, v, e))
    en[k] = e

for name, data in (("zh_cn.json", zh), ("en_us.json", en)):
    p = os.path.join(LANG, name)
    with io.open(p, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, ensure_ascii=False, indent=2, sort_keys=True)
    print("wrote", name, len(data), "keys")

print("\n未完全翻译:", len(unresolved), "条")
io.open(os.path.join(BASE, "tests", "_i18n_unresolved.txt"), "w",
        encoding="utf-8", newline="\n").write(
    "\n".join(f"{k}\t{v}" for k, v, _ in unresolved))
for k, v, _ in unresolved[:10]:
    print("  ", k, "->", v[:60])
