# kele's ServerLink 懒人配置教程 —— 视频脚本

> 交付对象：视频制作方。**教程向**视频，建议时长 3–4 分钟；也可以按方法拆成
> 5 个独立短视频（每个方法一段，见 Part C）。
> 本片假设观众已完成「jar 放 mods + 启动一次」（宣传片的镜头 3），本片专讲
> **每种接入方法到底改哪几行**。所有配置字段均从 v1.0.4 真实 config.yml 核对。

---

## Part A：结构总览

| 段落 | 内容 | 时长 |
|---|---|---|
| 0 | 开场：你要选哪种方法？（决策树） | 20s |
| 1 | 方法 A：QQ + OneBot（NapCat/Lagrange，推荐） | 45s |
| 2 | 方法 B：QQ + 内置官方转接器（什么都不用装） | 40s |
| 3 | 方法 C：QQ + 直连官方（官方机器人） | 25s |
| 4 | 方法 D：Telegram | 35s |
| 5 | 方法 E：Discord | 35s |
| 6 | 收尾：验证通了没有 + 常见翻车点 | 40s |

**全程只动一个文件**：`config/keleserverlink/config.yml`（每项都有中文注释）。
视频里反复强调这一点，观众就不会怕。

---

## Part B：分镜脚本

### 镜头 0｜开场决策树（0:00–0:20）

- **画面**：config.yml 打开，光标停在 `connector:` 上；右侧弹出决策树动画：

  ```
  你有什么？
  ├─ 有 NapCat / Lagrange（自己的 QQ 小号）    → 方法 A
  ├─ 有 QQ 官方机器人（q.qq.com 的 AppID）     → 方法 B 或 C
  ├─ 有 Telegram Bot token                     → 方法 D
  └─ 有 Discord Bot token                      → 方法 E
  ```

- **字幕**：`先想清楚你用什么接，再动配置文件`
- **口播**：配置文件里每一项都有中文注释，你只需要改其中一小段。
  先想好你手上有什么——小号、官方机器人、还是 TG/DC 的 token。

### 镜头 1｜方法 A：QQ + OneBot（0:20–1:05）★ 最推荐

> 适用：自己的 QQ 小号 + NapCat / Lagrange / 任意 OneBot v11 实现。
> 优点：真实 QQ 号、绑定功能完整。缺点：要多跑一个程序。

- **画面 1**（0:20–0:30）：NapCat（或 Lagrange）设置页，开启
  「正向 WebSocket 服务端」，端口填 `15630`；如果设了 token 记下来
- **字幕**：`第 1 步：在 NapCat 里开「正向 WS 服务端」，记下端口和 token`
- **口播**：先在你跑 QQ 协议端的程序里，把正向 WebSocket 打开，端口默认
  15630，设了 token 就记一下。

- **画面 2**（0:30–0:50）：config.yml 定位到 `connector.QQ.connection`，
  逐行高亮填写：

  ```yaml
  connector:
    QQ:
      connection:
        type: onebot        # 保持 onebot
        host: 127.0.0.1     # NapCat 在本机就填这个
        port: 15630         # 和上一步一致
        token: ""           # NapCat 设了就填一样的，没设留空
  ```

  再往下滚到 `connector.QQ.permissions.group_ids`，填入互通群号：

  ```yaml
      permissions:
        group_ids: ["123456789"]     # 你的 QQ 群号
  ```

- **字幕**：`第 2 步：type=onebot，填 host/port/token` → `第 3 步：group_ids 填群号`
- **口播**：回到配置文件，connection 这段保持 onebot，地址端口照抄上一步；
  最重要的是 permissions 里的 group_ids——填你想互通的群号，漏了它什么都不会通。

- **画面 3**（0:50–1:05）：控制台 `#重载配置` 或重启；QQ 群发 `#帮助`，
  bot 秒回命令列表
- **字幕**：`第 4 步：重载 → 群里发 #帮助，有回复就是通了`

### 镜头 2｜方法 B：QQ + 内置官方转接器（1:05–1:45）★ 什么都不用装

> 适用：有 QQ 官方机器人（q.qq.com 申请的 AppID/Secret），但**不想**装
> NapCat/gensokyo。mod 内置了官方转接器，进程内直接转成 OneBot 语义。

- **画面 1**（1:05–1:15）：q.qq.com 机器人管理页，框选 AppID 和 AppSecret
  （演示用打码），提示复制
- **字幕**：`第 1 步：官方机器人页拿到 AppID + AppSecret`
- **口播**：没有小号、或者不想跑第三方程序？用官方机器人 + 内置转接器，
  mod 自己就能转，什么都不用额外装。

- **画面 2**（1:15–1:40）：config.yml 定位到 `connector.QQ.connection`，
  改成：

  ```yaml
  connector:
    QQ:
      connection:
        type: onebot
        onebot:
          mode: embedded      # 关键：内置官方转接器
        official:
          appid: "你的AppID"
          secret: "你的AppSecret"
      permissions:
        group_ids: ["400123456"]   # 官方模式群号是 400 开头的虚拟号
  ```

- **字幕**：`mode: embedded = 不装任何外部程序`
- **口播**：connection 类型还是 onebot，但 mode 改成 embedded，把官方的
  AppID 和 Secret 填进去就行。注意：官方协议拿不到真实 QQ 号，群号要用
  mod 映射的 400 开头虚拟号。

- **画面 3**（1:40–1:45）：群里发 `#我是谁`，bot 回复自己的虚拟号
- **字幕**：`#我是谁 查你的虚拟号（管理员也要填这个）`

### 镜头 3｜方法 C：QQ + 直连官方（1:45–2:10）

> 适用：同上有官方机器人，但想用官方原生语义（不经过 OneBot 层）。
> 行为与方法 B 一致，二选一即可。

- **画面**（2:10 内完成）：config.yml 直接改：

  ```yaml
  connector:
    QQ:
      connection:
        type: ws            # 直连官方
        official:
          appid: "你的AppID"
          secret: "你的AppSecret"
      permissions:
        group_ids: ["400123456"]
  ```

- **字幕**：`方法 C：type 改 ws，只填 appid/secret`
- **口播**：直连官方更简单，type 改成 ws，填 AppID 和 Secret 就完了。
  功能和方法 B 完全一样，两种选一种就行，别同时开。

### 镜头 4｜方法 D：Telegram（2:10–2:45）

> 适用：海外服 / 海外玩家群。国内网络访问 TG 需要代理。

- **画面 1**（2:10–2:18）：@BotFather 对话：`/newbot` → 起名 → 复制 token
- **字幕**：`第 1 步：找 @BotFather 建 bot，拿 token`
- **口播**：Telegram 这边，先找 BotFather 建个机器人，token 长这样：
  数字冒号一串字母。

- **画面 2**（2:18–2:40）：config.yml 的 `connector.Telegram` 段：

  ```yaml
  connector:
    Telegram:
      enable: true           # 默认 false，必须改
      token: "123456:ABC-DEF..."
      proxy: ""              # 国内服务器填代理，如 http://127.0.0.1:7890
      permissions:
        group_ids: ["-1001234567890"]   # 注意是负数，把 bot 拉进群才有
  ```

- **字幕**：`enable 改 true！` （红字强调，这是最常见翻车点）
- **口播**：TG 这段默认是关着的，enable 必须改 true。token 填进去，
  国内服务器记得填 proxy。group_ids 是负数开头的 chat id——把 bot 拉进群
  就能拿到。

- **画面 3**（2:40–2:45）：TG 群里发 `/kele`（或 `#帮助`），bot 回复
- **字幕**：`TG 群里发消息试试`

### 镜头 5｜方法 E：Discord（2:45–3:20）

> 适用：国际服玩家社区。

- **画面 1**（2:45–2:55）：Discord Developer Portal：New Application →
  Bot 页 → Reset Token 复制；提醒开启 MESSAGE CONTENT Intent 开关
- **字幕**：`建应用 → Bot 页拿 token → 别忘了开 Message Content Intent`
- **口播**：Discord 到 Developer Portal 建个应用，Bot 页面重置一次 token
  复制下来。**Message Content Intent 必须打开**，不然 bot 收不到消息内容。

- **画面 2**（2:55–3:15）：config.yml 的 `connector.Discord` 段：

  ```yaml
  connector:
    Discord:
      enable: true
      token: "MTA..."
      guild_ids: ["1234567890"]     # 服务器 ID（开发者模式右键复制）
      permissions:
        group_ids: ["9876543210"]   # 频道 ID
  ```

- **字幕**：`guild_ids = 服务器 ID · group_ids = 频道 ID`
- **口播**：配置里 Discord 段 enable 改 true，token 填上。ID 用开发者模式
  右键复制：guild_ids 填服务器 ID，group_ids 填要互通的文字频道 ID。

- **画面 3**（3:15–3:20）：DC 频道发 `#帮助`，bot 回复
- **字幕**：`DC 频道发消息试试`

### 镜头 6｜收尾：验证 + 常见翻车点（3:20–4:00）

- **画面 1**（3:20–3:30）：游戏内输入 `/kele test`，聊天栏刷出自检报告，
  高亮三平台行：`[OK] QQ: 已连接` / `[WARN] Telegram: 已启用但未连接` /
  `[SKIP] Discord: 未启用`
- **字幕**：`/kele test 一眼看出哪没通` + 三态图例：
  `✅ 已连接` `⚠ 启用了但没连上` `⏭ 没启用（正常的）`
- **口播**：不确定配没配对？游戏里一条 `/kele test`，三个平台什么状态
  一目了然：已连接、启用了没连上、还是压根没启用。

- **画面 2**（3:30–3:55）：翻车点速览（3 张快切卡）：
  1. `#帮助` 没反应 → 群号没填对 / token 两边不一致 → 看
     `config/keleserverlink/keleserverlink.log`
  2. TG/DC 连不上 → proxy 没填 / Discord 的 Intent 没开
  3. 官方模式群里没反应 → 群号没用 400 开头的虚拟号
- **字幕**：`翻车先看日志：config/keleserverlink/keleserverlink.log`
- **口播**：翻车三连：群号填错、token 不一致、官方模式没用虚拟号。
  排障就盯一个文件——mod 自己的日志，比服务器主日志干净得多。

- **画面 3**（3:55–4:00）：标题卡 + 仓库/Modrinth 链接 + 反馈群号
  （同宣传片镜头 7 素材）
- **字幕**：`Modrinth 搜 keleserverlink · 反馈群 1129543042`

---

## Part C：拆条建议（短视频版）

每个方法独立成片时，按「**适用人群 → 改哪几行 → 验证**」三段式，
时长 25–40 秒：

| 短视频 | 开头钩子（前 3 秒） |
|---|---|
| 方法 A | 「有 QQ 小号？这是最推荐的做法——真实 QQ 号、绑定功能全开」 |
| 方法 B | 「什么都不想装？把这两行填上，QQ 官方机器人直接用」 |
| 方法 C | 「官方机器人直连，就改一个词：type: ws」 |
| 方法 D | 「TG 玩家看这里——90% 的人翻在没改 enable」 |
| 方法 E | 「DC 服主注意：Intent 没开，bot 就是个哑巴」 |

每条结尾统一挂 `/kele test` 验证 + 日志路径提示（复用镜头 6 素材）。

---

## 制作备注（同宣传片，另有补充）

- **yaml 高亮**：改动的行用绿色高亮 / 未动的行降透明度，观众才知道「只改这些」
- config.yml 里的注释本身就够讲清楚，拍代码时**保留注释入镜**，可信度高
- 打码要求：AppID/Secret/token/群号全部打码或用假数据，假数据风格统一用
  `123456789` / `你的AppID` 这类占位
- 方法 B/C 别在同一个视频里都拍成「推荐」，明确说二选一，避免观众两个都配
- 每个方法结尾必须出现「验证动作」（发消息有回复 / /kele test），教程片没有
  验证等于没教
- 口播语速正常偏慢，yaml 停留时间 ≥ 屏幕上行数 × 0.8 秒
