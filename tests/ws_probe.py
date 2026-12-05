# -*- coding: utf-8 -*-
"""最小 WS 客户端复现：同一 URL、同样的 Identify，确认服务端是否回 READY。

用途：把「服务端不认」与「我的 Java 客户端有 bug」区分开。
"""
import asyncio
import io
import json
import sys
import urllib.request

import websockets

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

APPID = "1904062621"
SECRET = "9HPYis3EQcp3HWl1HYp7Qj3Ni3Pm9XvK"


def get_token():
    req = urllib.request.Request(
        "https://bots.qq.com/app/getAppAccessToken",
        data=json.dumps({"appId": APPID, "clientSecret": SECRET}).encode(),
        headers={"Content-Type": "application/json", "User-Agent": "kele"},
        method="POST")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read())["access_token"]


async def main():
    token = get_token()
    print("token len:", len(token))
    url = "wss://api.sgroup.qq.com/websocket"
    print("connecting:", url)
    async with websockets.connect(url) as ws:
        hello = json.loads(await asyncio.wait_for(ws.recv(), timeout=15))
        print("RECV:", json.dumps(hello, ensure_ascii=False))
        interval = hello.get("d", {}).get("heartbeat_interval", 41250) / 1000.0

        identify = {
            "op": 2,
            "d": {
                "token": "QQBot " + token,
                "intents": 1 << 25,
                "shard": [0, 1],
                "properties": {"$os": "linux", "$browser": "kele",
                               "$device": "kele"},
            },
        }
        await ws.send(json.dumps(identify))
        print("SENT identify, waiting 20s for READY / close ...")

        async def heartbeat():
            while True:
                await asyncio.sleep(interval)
                await ws.send(json.dumps({"op": 1, "d": None}))
                print("SENT heartbeat")

        hb = asyncio.create_task(heartbeat())
        try:
            while True:
                raw = await asyncio.wait_for(ws.recv(), timeout=20)
                msg = json.loads(raw)
                print("RECV:", json.dumps(msg, ensure_ascii=False)[:400])
                if msg.get("t") == "READY":
                    print(">>> READY OK! 服务端鉴权成功")
                    break
        except asyncio.TimeoutError:
            print(">>> 20s 内没收到任何帧（服务端沉默）")
        except Exception as e:
            print(">>> 连接异常:", type(e).__name__, e)
        finally:
            hb.cancel()


asyncio.run(main())
