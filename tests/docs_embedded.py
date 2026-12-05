# -*- coding: utf-8 -*-
"""文档同步：三种连接方式 + 官方模式虚拟号说明。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
REPO = r"F:\vibe coding工程\gugubot-qq-ws"

# ---- 配置模板：admin_ids 注释补充 ----
P1 = REPO + r"\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"
t1 = io.open(P1, encoding="utf-8").read()
old = '''                "      # 管理员 QQ 号（能用 #执行 / #重载配置 / #违禁词 等）",'''
new = '''                "      # 管理员号（能用 #执行 / #重载配置 / #违禁词 等）",
                "      # · 外部 OneBot 服务端：填真实 QQ 号",
                "      # · 内置转接器 / ws 直连：官方协议拿不到真实号，填**虚拟号**",
                "      #   （群里发 #我是谁 可查自己的虚拟号，9 位数字）",'''
if old in t1:
    t1 = t1.replace(old, new, 1)
    io.open(P1, "w", encoding="utf-8", newline="\n").write(t1)
    print("template admin_ids comment ok")
else:
    print("template anchor MISS")

# ---- README：三种连接方式 + 虚拟号说明 ----
P2 = REPO + r"\README.md"
t2 = io.open(P2, encoding="utf-8").read()
old2 = """#### 情况 B：用 QQ 官方机器人

```yaml
connector:
  QQ:
    connection:
      type: ws
      official:
        appid: "你的AppID"
        secret: "你的AppSecret"
```

> 官方模式只给 openid，本 mod 用虚拟号自动对应你填的群号；
> 也可以用 `#绑群 <群号>` 手动指定。"""
new2 = """#### 情况 B：内置官方转接器（不装 gensokyo 也能用 onebot 模式）

```yaml
connector:
  QQ:
    connection:
      type: onebot
      onebot:
        mode: embedded       # 内置官方转接器（重写版 gensokyo，进程内转换）
      official:
        appid: "你的AppID"
        secret: "你的AppSecret"
```

上层仍然是 OneBot v11 语义，所以绑定/投票/关键词等行为与「外面真跑一个
gensokyo」完全一致，而且不需要额外程序。

#### 情况 C：直连官方（官方语义）

```yaml
connector:
  QQ:
    connection:
      type: ws
      official:
        appid: "你的AppID"
        secret: "你的AppSecret"
```

### 三种方式对比

| | 真实 QQ 号 | 需要外部程序 | 绑定功能 |
|---|---|---|---|
| `onebot` + `mode: external` | ✅ 有（OneBot 侧提供） | 需要（NapCat/Lagrange/gensokyo） | ✅ |
| `onebot` + `mode: embedded` | ❌ 只有虚拟号 | **不需要** | ✅（虚拟号） |
| `type: ws` | ❌ 只有虚拟号 | 不需要 | ✅（虚拟号） |

> **关于虚拟号**：官方协议只给 openid，本 mod 把它映射成 **9 位虚拟号**
> （用户 `300xxxxxx`、群 `400xxxxxx`），**同一个人在群里和私聊是同一个号**，
> 重启也不变（持久化在 `qq_official_ids.json`）。
> 群里发 `#我是谁` 能看到自己的虚拟号 —— 官方模式下 `admin_ids` 就要填这个号。"""
if old2 in t2:
    t2 = t2.replace(old2, new2, 1)
    io.open(P2, "w", encoding="utf-8", newline="\n").write(t2)
    print("README ok")
else:
    print("README anchor MISS")
