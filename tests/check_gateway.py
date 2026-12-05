# -*- coding: utf-8 -*-
"""查官方 /gateway/bot 的 session_start_limit（确认连接是否被占用）。"""
import io
import json
import sys
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

APPID = "1904062621"
SECRET = "9HPYis3EQcp3HWl1HYp7Qj3Ni3Pm9XvK"


def post_json(url, body, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "kele-serverlink"}
    if headers:
        h.update(headers)
    req = urllib.request.Request(url, data=json.dumps(body).encode(), headers=h, method="POST")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read())


def get_json(url, headers):
    req = urllib.request.Request(url, headers=headers, method="GET")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read())


# 1) 取 token
tk = post_json("https://bots.qq.com/app/getAppAccessToken",
               {"appId": APPID, "clientSecret": SECRET})
token = tk.get("access_token", "")
print("token len:", len(token), "| expires_in:", tk.get("expires_in"))
if not token:
    print("TOKEN FAIL:", tk)
    raise SystemExit(1)

# 2) 查 gateway/bot
try:
    g = get_json("https://api.sgroup.qq.com/gateway/bot",
                 {"Authorization": "QQBot " + token, "User-Agent": "kele-serverlink"})
    print("url:", g.get("url"))
    print("shards:", g.get("shards"))
    print("session_start_limit:", json.dumps(g.get("session_start_limit"), ensure_ascii=False))
except Exception as e:
    print("gateway/bot error:", e)

# 3) 也试一下 /gateway（无分片信息）
try:
    g2 = get_json("https://api.sgroup.qq.com/gateway",
                  {"Authorization": "QQBot " + token, "User-Agent": "kele-serverlink"})
    print("gateway url:", g2.get("url"))
except Exception as e:
    print("gateway error:", e)
