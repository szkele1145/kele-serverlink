# -*- coding: utf-8 -*-
"""OneBot v11 模拟器（真机端到端验证用）。

正向 WS 服务端监听 127.0.0.1:15630/ws（带 token 校验），模拟：
- 事件下发：群消息（普通/命令/私聊/违禁词/关键词/图片/AT）
- 动作应答：send_group_msg / send_private_msg / get_login_info 等一律回 ok
- 控制接口：stdin 命令注入事件、退出

验证点由外部测试脚本通过控制台命令驱动，所有动作调用记录到 actions.log。
"""
import asyncio
import json
import sys
import time

import websockets

TOKEN = "test-token-123"
CONNECTED = set()
ACTIONS = []


def log(msg):
    # 控制台是 GBK：直接 print 含 emoji 的文本会 UnicodeEncodeError →
    # handler 死掉 → 连接 1011 断开（端到端验证时抓到的假缺陷）。
    # 输出统一转 UTF-8 字节写 stdout.buffer。
    try:
        sys.stdout.buffer.write(
            f"[{time.strftime('%H:%M:%S')}] {msg}\n".encode("utf-8", "replace"))
        sys.stdout.buffer.flush()
    except Exception:
        pass


async def handler(ws):
    # token 校验：OneBot 正向 WS 用 Authorization: Bearer <token>
    auth = ws.request.headers.get("Authorization", "")
    if auth != f"Bearer {TOKEN}":
        log(f"REJECT token={auth!r}")
        await ws.close(code=4001, reason="bad token")
        return
    CONNECTED.add(ws)
    log(f"CONNECTED ({len(CONNECTED)})")
    try:
        async for raw in ws:
            try:
                data = json.loads(raw)
            except ValueError:
                log(f"NON-JSON: {raw[:120]}")
                continue
            action = data.get("action")
            echo = data.get("echo")
            params = data.get("params") or {}
            ACTIONS.append({"action": action, "params": params, "ts": time.time()})
            log(f"ACTION {action} params={json.dumps(params, ensure_ascii=False)[:200]}")
            if action == "get_login_info":
                resp = {"status": "ok", "retcode": 0, "data": {"user_id": 10086, "nickname": "KeleBot"}}
            elif action in ("send_group_msg", "send_private_msg", "send_group_temp_msg"):
                resp = {"status": "ok", "retcode": 0, "data": {"message_id": len(ACTIONS)}}
            elif action == "get_group_member_list":
                resp = {"status": "ok", "retcode": 0,
                        "data": [{"user_id": 1904062621, "card": "Admin"}, {"user_id": 1904062621, "card": "Steve"}]}
            else:
                resp = {"status": "ok", "retcode": 0, "data": None}
            resp["echo"] = echo
            await ws.send(json.dumps(resp, ensure_ascii=False))
    except websockets.exceptions.ConnectionClosed as e:
        log(f"CLOSED code={e.code}")
    finally:
        CONNECTED.discard(ws)
        log(f"DISCONNECTED ({len(CONNECTED)})")


async def send_event(text):
    """向所有连接的 mod 广播一条群消息事件。"""
    if not CONNECTED:
        log("NO CLIENT CONNECTED")
        return
    event = {
        "post_type": "message",
        "message_type": "group",
        "group_id": 1135458138,
        "user_id": 1904062621,
        "time": int(time.time()),
        "self_id": 10086,
        "sender": {"user_id": 1904062621, "nickname": "测试用户", "card": "群名片Steve"},
        "message": [{"type": "text", "data": {"text": text}}],
        "raw_message": text,
    }
    payload = json.dumps(event, ensure_ascii=False)
    for ws in list(CONNECTED):
        try:
            await ws.send(payload)
            log(f"EVENT SENT: {text[:60]}")
        except Exception as e:
            log(f"SEND FAIL: {e}")


async def send_private(text, user_id=1904062621):
    event = {
        "post_type": "message",
        "message_type": "private",
        "user_id": user_id,
        "time": int(time.time()),
        "self_id": 10086,
        "sender": {"user_id": user_id, "nickname": "管理员"},
        "message": [{"type": "text", "data": {"text": text}}],
        "raw_message": text,
    }
    payload = json.dumps(event, ensure_ascii=False)
    for ws in list(CONNECTED):
        await ws.send(payload)
    log(f"PRIVATE SENT to {user_id}: {text[:60]}")


async def send_image():
    event = {
        "post_type": "message",
        "message_type": "group",
        "group_id": 1135458138,
        "user_id": 1904062621,
        "self_id": 10086,
        "sender": {"user_id": 1904062621, "nickname": "测试用户", "card": "群名片Steve"},
        "message": [
            {"type": "text", "data": {"text": "看图 "}},
            {"type": "image", "data": {"url": "https://example.com/test.png", "summary": "[截图]"}},
            {"type": "at", "data": {"qq": "1904062621"}},
        ],
        "raw_message": "看图 [CQ:image,file=abc] [CQ:at,qq=1904062621]",
    }
    payload = json.dumps(event, ensure_ascii=False)
    for ws in list(CONNECTED):
        await ws.send(payload)
    log("IMAGE EVENT SENT")


async def send_face(face_id):
    """发一条只含 QQ 表情段的消息（验证表情码 → 中文描述）。"""
    event = {
        "post_type": "message",
        "message_type": "group",
        "group_id": 1135458138,
        "user_id": 1904062621,
        "self_id": 10086,
        "sender": {"user_id": 1904062621, "nickname": "测试用户", "card": "群名片Steve"},
        "message": [{"type": "face", "data": {"id": face_id}}],
        "raw_message": "[CQ:face,id=" + face_id + "]",
    }
    payload = json.dumps(event, ensure_ascii=False)
    for ws in list(CONNECTED):
        await ws.send(payload)
    log("FACE EVENT SENT id=" + face_id)


async def control_loop():
    """双通道控制：stdin 命令 + 命令文件轮询（tests/mock_cmds.txt，后台驱动用）。

    命令：msg <文本> | pm <文本> | img | actions | status | quit
    文件里每行一条命令，处理完清空文件。
    """
    import os
    import pathlib
    cmd_file = pathlib.Path(__file__).parent / "mock_cmds.txt"
    loop = asyncio.get_event_loop()
    while True:
        # 文件轮询（非阻塞，每 0.4s 一轮）
        try:
            if cmd_file.exists():
                lines = [
                    l.strip() for l in cmd_file.read_text(encoding="utf-8").splitlines()
                    if l.strip()
                ]
                cmd_file.unlink()
                for line in lines:
                    log(f"CMD-FILE: {line}")
                    if line == "quit":
                        log("BYE")
                        return
                    elif line == "status":
                        log(f"connected={len(CONNECTED)} actions={len(ACTIONS)}")
                    elif line == "actions":
                        for a in ACTIONS[-12:]:
                            log(f"  {a['action']} {json.dumps(a['params'], ensure_ascii=False)[:150]}")
                    elif line.startswith("msg "):
                        await send_event(line[4:])
                    elif line.startswith("pm "):
                        await send_private(line[3:])
                    elif line == "img":
                        await send_image()
                    elif line.startswith("face "):
                        await send_face(line[5:].strip())
                    elif line.startswith("sleep "):
                        await asyncio.sleep(float(line[6:]))
                    else:
                        log(f"UNKNOWN CMD: {line}")
        except Exception as e:
            log(f"CMD-FILE ERR: {e}")
        await asyncio.sleep(0.4)


async def main():
    log("OneBot mock server starting on ws://127.0.0.1:15630/ws")
    async with websockets.serve(handler, "127.0.0.1", 15630):
        await control_loop()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
