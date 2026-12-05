# kele's ServerLink 交接文档

> **项目**：单个 NeoForge mod「kele's ServerLink」—— QQ ⇄ Minecraft 双向聊天互通。
> 本文档面向零上下文接手者；仓库门面说明见 [README.md](../README.md)。

---

## 一、当前状态（2026-12-05）

- 仓库名：`szkele1145/kele-serverlink`（原 `gugubot-qq-ws`，已改名）
- 工程目录：`mod/`（原 `guguchat-mod/`），Java 包 `com.kele.serverlink`
- modId：`keleserverlink`；配置/数据目录 `config/keleserverlink/`
- 命令前缀：`#`（配置段 `Kele: command_prefix`）
- 交付物：`keleserverlink-1.21.1-neoforge-1.0.0.jar`
- **旧的 MCDR 插件版本已从仓库移除**（`plugin/` 与其 90+ 测试已删，git 历史可追溯）；
  插件时代文档归档在 [`docs/legacy/`](legacy/)
- 已通过真机端到端验证：真实 NeoForge 服务器 + OneBot v11 模拟器，覆盖连接、
  双向转发、全部命令、热重载、模式切换、投票、广播、排行榜

### 原版功能移植进度（16 项）

已完成 11 项：绑定、白名单、违禁词、关键词、待办、玩家列表、TPS、执行、帮助、
状态、重载配置；另加投票、系统开关命令、绑定提醒、活跃白名单、启动指令、
配置检验、未绑定检查、echo（控制台回显）、延迟离开通知、QQ 表情映射、更新检查。

**已决定暂不实现（用户确认「当前版本已够用」）**：
1. 风格系统 —— 把全部回复文案抽成可覆盖的 style 文件（约 1300 行 Python，
   涉及所有系统文案重构）
2. 多语言（中/英）—— 同风格系统，文案重构
3. 不活跃检查 —— 依赖统计 + 活跃白名单，自动清理长期不登录玩家
4. 跨服广播 bridge —— 多服互联，需自定义网络协议
5. 插件命令 —— MCDR 插件管理命令，mod 无此概念（不适用）

### 新功能（原版没有，用户已选定并完成）
A 定时广播 / B 卡顿告警 / C 玩家排行榜 / G 消息撤回联动

---

## 二、构建（本机环境）

`GRADLE_USER_HOME=C:\gradle-home`（**不是** `%USERPROFILE%\.gradle`），
Gradle 8.11 + NeoForge 21.1.248 + JDK 21 均在本地缓存，可离线构建：

```
$env:GRADLE_USER_HOME='C:\gradle-home'
C:\gradle-home\wrapper\dists\gradle-8.11-bin\c4te04g51qsyw1bxcb929u7br\gradle-8.11\bin\gradle.bat --offline --no-daemon -p mod build
```

三个环境陷阱（详见 commit `b79cb97`）：① plugin marker 解析失败 → buildscript 用 files()
直接引缓存里的 moddev-gradle jar；② foojay resolver 联网失败 → `gradle.properties` 显式指定
`org.gradle.java.installations.paths=C:/gradle-home/jdk21`；③ 上面这个 GRADLE_USER_HOME。

**真机验证**（测试服目录 `mod/run/` 需含 eula.txt + server.properties）：

```
$env:GRADLE_USER_HOME='C:\gradle-home'
$env:GRADLE_OPTS='-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=65532 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=65532 "-Dhttp.nonProxyHosts=localhost|127.0.0.1"'
...\gradle.bat --no-daemon -p mod runServer
```

> JVM 直连 `maven.neoforged.net` 会被 TLS 中间盒拦（PowerShell 正常），
> 走本地代理 `127.0.0.1:65532` 才能让 `prepareServerRun` 成功。

OneBot 端自测：`python tests/mock_onebot.py`（正向 WS + token 校验 + 动作应答；
`tests/mock_cmds.txt` 逐行写命令驱动）。

---

## 三、架构要点

- **双连接方式**（`connector.QQ.connection.type`）：
  - `onebot`（默认）：mod 作为 OneBot v11 **客户端主动连出去**（NapCat / Lagrange 等），
    **不监听端口** → 单端口面板服可用；OneBot 侧提供真实 QQ 号时绑定/加白直接可用。
  - `ws`：直连 QQ 官方开放平台 WS。官方只给 openid，用 `ws/IdMapper` 虚拟号映射
    （用户 `100000xxx` / 群 `200000xxx`）+ 配置群号槽位自动绑定。
  - 取值归一化在 `normalizeMode()`：接受 `official` / `ob11` / `onebot11` 别名。
- **统一网关门面 `qq/QQGateway`**：上层逻辑只依赖接口，两个实现
  （`OneBotGateway` / `WsGateway`）保证两种模式对外行为一致；能力差异
  （成员列表、改名片）由门面方法明确表达，不抛异常、不静默失败。
- **免 RCON**：`mc/ServerQuery` 直读内存（在线玩家、`getTickTimesNanos()` 算 TPS）；
  `mc/CommandExecutor` 借 `RconConsoleSource` 的 StringBuffer 捕获命令输出（自建实例，不涉网络）。
- **QQ→MC 注入**：`mc/ChatInjector` 直接构造 `ClientboundSystemChatPacket`
  （不走 tellraw 命令，无 brigadier 转义、无命令长度上限）；系统消息**无法撤回**
  （撤回协议只支持带签名的玩家聊天）→ 违禁词是「注入前拦截」；头部着色走 `Style`。
- **线程模型**（注释已固化，改动请保持）：
  | 入口 | 线程 | 语义 |
  |---|---|---|
  | OneBot 事件 | 独立 Events 单线程 | 保序、可阻塞（同步等响应会死锁，不能跑在 WS 接收线程） |
  | 官方 ws dispatch | 独立 Dispatch 单线程 | 保完成序（`ackedSeq` 位点前提） |
  | MC 注入 | 主线程 `execute`（非阻塞） | 遍历玩家列表安全 |
  | 命令执行 / 白名单 | 主线程 `executeBlocking` | brigadier 与世界状态 |
- **配置**：`config/YamlConfig`（点路径 + 类型安全取值 + 原子写盘 + 热重载）；
  YAML 由 `config/MiniYaml` 自实现（MC 运行时不带 YAML 库，也不为读配置打第三方 jar）。

---

## 四、历史背景（插件时代，已归档）

本项目前身是一个 MCDReforged 插件（依赖 MCDR + 多个前置插件）。重构为单 mod 的原因：

1. **RCON 依赖**：插件查玩家列表/TPS/执行命令都要 RCON —— 那是对外暴露的管理端口，
   单端口面板服无法开启。mod 内部直接读内存/调命令系统，彻底不需要 RCON。
2. **多组件部署**：插件 + 前置插件 + 中间件，运维成本高。单 mod 只需一个 jar。
3. **注入方式**：插件必须靠额外 mod 注入 PlayerChat 包（有聊天签名验证问题）；
   mod 直接用系统聊天包，离线服不再报「聊天验证错误」。

插件时代的详细缺陷记录与设计权衡保留在 [`docs/legacy/`](legacy/)，仅作追溯。


## 五、附录：功能清单与修复记录

> 以下是按时间累积的功能清单与缺陷修复记录（含插件时代条目）。
> 当前 mod 的实际能力以 README 为准，本附录用于追溯设计取舍。


- mod 已实现：双向转发（按 group_ids/admin_group_ids 过滤）、绑定系统（players.json 与旧插件格式兼容、
  原子写盘）、白名单（**原版 /whitelist 命令**，不再依赖 whitelist_api 插件）、违禁词/关键词/待办
  （JsonStore 基类：原子写盘+并发保护+加载容错）、#玩家列表/#TPS/#执行/#帮助/#重载配置（附热校验）、
  管理群管理员语义、假人进出过滤、MC→QQ 剥颜色码、**成就/死亡播报**（AdvancementEvent.Earn + 
  LivingDeathEvent，开关 mc_achievement/mc_death）、**服务器开关机通知**（先通知后断连）、
  **#执行 高危黑名单**（stop/ban/ban-ip/whitelist off 拒绝从 QQ 执行）。
- **ws 虚拟号映射已实现**（`ws/IdMapper`，commit `01b0e6c`）：openid → 12 位虚拟号
  （用户 100000xxx / 群 200000xxx）+ 配置号槽位自动绑定（旧配置无感迁移）+ 计数器兜底
  （缺 next_user/next_group 时按最大虚拟号+1 重建）+ 虚拟号永不复用；
  收方向把 ID 归一化为配置形态（槽位号→虚拟号），发方向 WsGateway.IdResolver 翻回 openid。
- **mod 自查修复的六个缺陷**（12-05）：① 群消息无过滤全进 MC（a757dec）② 私聊回复走 sendToGroup("")
  必失败（e679616）③ OneBot async 响应被误判失败（e679616）④ admin_group_ids 管理群语义缺失
  （e679616，管理员判定提前到命令入口一次性算好随 Context 传，防并发竞态）⑤ ws 模式监听过滤
  把号槽位用户全锁死（087bad0，映射落地前的兜底+一次性警告）⑥ MC→QQ 未剥颜色码 + 假人刷播报
  （eaddf95）。
- **mod 待办**：图片/附件收发、投票/风格/跨服 bridge。
  （真机验证已于 12-05 完成：Gradle 走本地代理 `GRADLE_OPTS` JVM 参数 →
  `prepareServerRun` + `runServer` 全通，服务器 `Done (5.787s)` 启动、mod 完整加载、
  OneBot 客户端指数退避重连正常。真机抓到 3 个编译期无法发现的缺陷并已修复
  （commit `1265575`）：① 抽象事件类 AdvancementEvent 不能注册监听器 → mod 加载即崩；
  ② MiniYaml stripComment 返回值被丢弃 → 行内注释残留进值；③ 配置空占位「- 」解析成
  空 Map → String.valueOf 变 "{}" 凭空造出目标群。验证方法与环境陷阱见 git log。）
- 用户约束：**mod 不占端口**（面板服）；Linux 必须支持；gensokyo exe 是 Windows 专用 → 不内嵌。
- gensokyo 坑（12-05 实测）：它自动补全 config.yml 后**回写会把 `visual_prefixs` 的列表项排到文件
  末尾**，YAML 结构断裂 → 下次启动报 `yaml: line 2: did not find expected key`。解法：用户用完整
  模板配置，不要让它触发回写。正向 WS 服务端需 QQ 凭证有效才注册路由。

**以下旧内容描述 MCDR 插件侧（仍有效，插件代码未删）；mod 侧以本节为准。**

---
