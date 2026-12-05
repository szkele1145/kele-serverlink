# kele's ServerLink

QQ ⇄ Minecraft **双向**聊天互通 —— 单个 NeoForge mod。

## 特性

| | |
|---|---|
| **形态** | 单个 NeoForge mod（服务端安装即可，客户端无需安装） |
| **QQ 接入** | `onebot`（连任意 OneBot v11 服务端）/ `ws`（QQ 官方开放平台直连） |
| **端口** | mod 侧**零监听端口**，单端口面板服可用 |
| **RCON** | **完全不需要** —— 玩家列表 / TPS / 命令执行都走服务端内部调用 |
| **平台** | Windows / Linux |

## 为什么不是服务端插件

| | 传统插件方案 | kele's ServerLink |
|---|---|---|
| 依赖 | 插件框架 + 若干前置插件 | 只装这一个 mod |
| 查在线玩家 / TPS | 需要开 RCON 读命令输出 | **直接读服务端内存** |
| 远程执行命令 | 需要开 RCON | **直接调命令系统**（输出可回传） |
| 端口占用 | 常需额外端口 | **mod 侧不监听端口** |

RCON 是一个对外暴露的管理端口，很多面板服不允许开启。本项目把这些能力改成
服务端内部调用，**核心功能不需要 RCON**。

## 功能

- **双向聊天**：QQ→MC 走系统聊天包（不做签名验证，离线服不再报「聊天验证错误」）；MC→QQ 走可配置模板
- **绑定**：`#绑定` / `#解绑` / `#绑定列表` / `#我是谁`；同一游戏 ID 不会被两个账号占用
- **白名单**：调用**原版** `/whitelist`（不依赖额外插件），绑定自动加白、解绑自动移白
- **查询**（免 RCON）：`#玩家列表`、`#TPS`、`#状态`
- **远程执行**：`#执行 <命令>`，输出回传 QQ；内置高危命令黑名单
- **群管理**：`#违禁词`、`#关键词`、`#待办`、`#活跃白名单`
- **投票**：群里发「关服」发起，`同意`/`反对`/`弃票` 表决，`#投票` 查看；通过后自动执行（关服投票 = 广播 + 5 秒后停服）
- **排行榜**：`#排行 [在线|发言|死亡]`（在线时长 / 发言数 / 死亡数，持久化）
- **播报**：玩家进出（可配冷却防重连刷屏）、成就、死亡、服务器开关机
- **定时广播**：`system.announce` 按间隔自动发公告（`{online}`/`{max}` 占位符）
- **卡顿告警**：TPS 持续低于阈值主动推管理群（带冷却）
- **撤回提示**：群消息撤回 → 游戏内提示（仅 onebot 模式）
- **未绑定检查**：`#未绑定` 列在线未绑定玩家
- **配置检验**：`#配置检验` 一次性指出配置错误（连接方式、凭证、权限、播报目标等）
- **启动指令**：`system.startup_command` 开服自动执行命令，`#启动指令 执行` 手动跑
- **运行时开关**：`#关键词 开启/关闭`（违禁词/待办/投票/绑定/广播/告警同）
- **官方模式群绑定**：`#绑群` / `#解绑群` 手动指定群 ↔ 配置槽位
- `#重载配置` 热重载 + 热校验、`#检查更新`
- `#klsl` 项目信息与免责声明，`#帮助` 查看全部命令

## 安装

1. 把 jar 放进服务端 `mods/`（**仅服务端需要**）
2. 启动一次服务器，生成 `config/keleserverlink/config.yml`
3. 选择一种连接方式填写：

```yaml
connector:
  QQ:
    connection:
      type: onebot          # onebot | ws
      host: 127.0.0.1       # onebot：OneBot 服务端地址
      port: 15630           # onebot：端口
      path: "/ws"           # onebot：路径
      token: ""             # onebot：token（无则留空）
```

`ws` 模式则填 `connection.official.appid` / `secret`。

4. 群内发 `#帮助` 验证

**要求**：NeoForge 1.21.1（21.1.x）、Java 21。

## 两种模式的区别

| | `onebot` | `ws` |
|---|---|---|
| 前置 | 需要一个 OneBot v11 服务端（NapCat / Lagrange 等） | 只需官方 AppID / Secret |
| QQ 号 | OneBot 侧可提供真实 QQ 号 | 官方只给 openid，用虚拟号映射 |
| 绑定体验 | 直接用真实号，最简单 | 虚拟号，支持 `#绑群` 手动对应配置群号 |
| 端口 | mod 不监听，连出去 | mod 不监听，连出去 |

## 目录结构

```
mod/                    mod 工程（Gradle + NeoForge）
  src/main/java/com/kele/serverlink/
    config/             配置读写（YAML 子集 + 原子写盘 + 热重载）
    onebot/             OneBot v11 客户端与消息段
    qq/                 统一网关门面（onebot / ws 两实现）
    ws/                 QQ 官方开放平台 WS + REST + 虚拟号映射
    mc/                 系统聊天注入、服务器查询、命令执行、事件播报
    command/            命令系统
    system/             绑定 / 违禁词 / 关键词 / 待办
    whitelist/          原版 /whitelist 封装
    util/               颜色码脱敏等
tests/                  开发期辅助脚本（OneBot 模拟器、图标生成、配置审计）
keleserverlink-1.21.1-neoforge-1.0.0.jar   构建产物
```

## 从源码构建

```bash
# 需要 JDK 21
./gradlew build          # 产物在 mod/build/libs/
```

## 免责声明

本模组为开源软件，按 MIT 许可证「按现状」提供，不附带任何担保。
使用即表示你理解并自行承担以下风险：

- QQ 与游戏聊天互通意味着 QQ 侧内容会出现在服务器内，请自行管理群成员与权限；
- 本模组可远程执行游戏命令（有高危命令黑名单，但无法穷举），误用/滥用后果由使用者承担；
- 绑定关系、白名单变更会写入服务器配置目录，请自行备份；
- 第三方接入端（OneBot 服务端 / QQ 官方平台）的可用性与数据政策不受本模组控制。

与 Minecraft、Mojang、腾讯 QQ 均无隶属关系。

## 链接

- 仓库：<https://github.com/szkele1145/kele-serverlink>
- 问题反馈：<https://github.com/szkele1145/kele-serverlink/issues>
- Modrinth：<https://modrinth.com/mod/keleserverlink>

## 许可证

MIT，见 [mod/LICENSE](mod/LICENSE)。
