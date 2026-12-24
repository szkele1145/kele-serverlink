# -*- coding: utf-8 -*-
"""最小 RCON 客户端：验证 26.4 服务器上 /kele 命令树真实可执行。"""
import socket, struct, sys, io, time
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

HOST, PORT, PW = "127.0.0.1", 25590, "keletest"

def pkt(req_id, ptype, payload):
    body = struct.pack("<ii", req_id, ptype) + payload.encode("utf-8") + b"\x00\x00"
    return struct.pack("<i", len(body)) + body

def read_pkt(s):
    raw = s.recv(4096)
    if len(raw) < 12:
        return None
    ln = struct.unpack("<i", raw[:4])[0]
    rid, rtype = struct.unpack("<ii", raw[4:12])
    return rid, rtype, raw[12:4+ln-2].decode("utf-8", "replace")

s = socket.create_connection((HOST, PORT), timeout=10)
s.sendall(pkt(1, 3, PW))
print("auth:", read_pkt(s)[0] == 1)

for i, cmd in enumerate(["kele", "kele help", "kele language", "kele status"], start=10):
    s.sendall(pkt(i, 2, cmd))
    time.sleep(0.3)
    r = read_pkt(s)
    print(f"$ {cmd} ->", (r[2] if r else "(no response)")[:400])
s.close()
