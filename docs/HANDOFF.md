# kele's ServerLink 交接文档

> **项目**：Minecraft 服务端模组「kele's ServerLink」—— QQ / Telegram / Discord ⇄ Minecraft
> 双向聊天互通与群服管理。只装服务端，不用 MCDR、不用 RCON、模组自身不监听端口。
> 本文档面向零上下文接手者（人或 AI）；用户向说明见 [README.md](../README.md)。
> 最后更新：2027-01-02（1.1.0-beta3 + 箱子菜单半成品提交后）。

---

## 一、当前状态

- 仓库：`szkele1145/kele-serverlink`；Java 包 `com.kele.serverlink`；modId `keleserverlink`
- 正式版 **v1.0.5**；测试版 **1.1.0-beta3**（Fabric 1.20.1 / 26.1–26.4、NeoForge 1.21.1）；
  Forge 1.20.1 停留在 beta1 且已停更
- 配置/数据目录：`config/keleserverlink/`（config.yml、players.json、日志等）
- 群命令前缀默认 `#`，游戏内命令 `/kele ...`（含 OP 箱子菜单 `/kele menu`）
- **审核状态（2027-01-02）**：Modrinth 项目 `keleserverlink` 已两次被退回
  （理由含「纯 AI 模组不能上架」、图标为 AI 生成、许可证问题），已重新提交待审；
  MC 百科条目提交约 8 天仍在审核中。页面信息栏已标注「包含 AI 生成的代码、资产和文本」
- **箱子菜单**：已提交为半成品（MenuSystem/MenuConfig/MenuItems/MenuInput），
  测试 jar 中 7 个版本均含菜单类；防护总体到位（见第五节），未做真人进服点击验证

## 二、仓库结构与模块地图

「共享业务源码 + 各加载器薄壳」：每个加载器目录是独立 Gradle 工程，
通过 `sourceSets.main.java.srcDirs += [...]` 把共享源码编进自己的 jar。

| 目录 | 作用 | 共享源码 |
|---|---|---|
| `common/` | 1.20.1 系业务源码（约 60 个 Java 文件） | — |
| `common26/` | 26.x / NeoForge 系业务源码 | 与 common 仅 5 个 Java 文件不同（McBridge、ChatInjector、LocalizedNames、ServerQuery、VoteSystem）+ 语言文件 |
| `menu/` | 箱子菜单：`src/` 为 MenuSystem/MenuConfig，`classic/components/current/legacy` 为不同映射/组件 API 变体 | 各工程按需拼 |
| `mod/` | NeoForge 1.21.1 工程（JDK 21，NeoForge 21.1.248） | common26 + menu/legacy + menu/components |
| `fabric-1.20.1/` | Fabric 1.20.1（JDK 17，Mojang 映射） | common + menu/legacy + menu/classic |
| `fabric-26.1/` ~ `fabric-26.4/` | Fabric 26.x（JDK 25，去混淆官方名） | common26 + menu/current + menu/components |
| `forge-1.20.1/` | Forge 1.20.1（停更） | common + menu/legacy + menu/classic |
| `tests/` | 大量自测/迁移/i18n 辅助脚本（Python + 独立 Java 自测），非正式测试套件 | |
| `tools/` | 构建脚本、MCDR 桥接/更新器 | |
| `docs/` | 版本说明、宣传物料；`docs/legacy/` 为 MCDR 插件时代归档 | |
| `localrepo/` | 本地 Maven 仓库，`mod/build.gradle` 依赖它离线解析 moddev-gradle，**勿删** | |
| 根目录 jar、`release/` | 已发布交付物，故意保留追踪 | |

⚠️ **改共享逻辑必须同步 `common` 与 `common26` 两份**，这是最容易漏的坑。
两份的差异只应出现在上表 5 个文件与语言资源里；若 diff 扩大，先怀疑漏同步。

### 关键类（common / common26 同构）

| 区域 | 关键类 | 职责 |
|---|---|---|
| 核心 | `core/ServerLinkCore` | 生命周期、连接器装配、热重载、事件路由 |
| 核心 | `core/McBridge` | 加载器抽象接口，各工程有自己的实现（NeoForgeMcBridge / FabricMcBridge / ForgeMcBridge） |
| 命令 | `command/CommandSystem` | 群命令分发（#绑定/#执行/#帮助…），文件很大，权限校验在此 |
| 配置 | `config/YamlConfig`、`config/MiniYaml`、`config/ConfigDiff` | 自实现 YAML（MC 运行时无 YAML 库）、点路径取值、迁移、原子写盘 |
| 网关 | `gateway/ChatGateway`、`gateway/ChatGatewayManager` | 三平台统一门面 |
| QQ | `qq/QQGateway`、`qq/OneBotGateway`、`qq/WsGateway`、`qq/EmbeddedGensokyo` | OneBot v11 / 官方 WS / 内置转接器三种接入 |
| QQ 官方 | `ws/QQOfficialWSClient`、`ws/IdMapper`、`ws/QQTokenManager` | 官方协议、openid→9 位虚拟号映射 |
| TG/DC | `telegram/TelegramGateway`、`discord/DiscordGateway` | 长轮询 / Gateway WS |
| 系统 | `system/BoundSystem`、`system/Community`、`system/OnlineReport`、`system/PlayerStats`、`system/BanWordSystem`、`system/KeyWordSystem`、`system/TodoSystem`、`system/Announcer`、`system/UpdateChecker` | 绑定、工单/白名单申请/多服互联、统计图、违禁词、关键词、待办、公告、更新检查 |
| 投票 | `vote/*` | 关服投票等（GPLv3 部分，见第六节） |
| MC 侧 | `mc/ChatInjector`、`mc/CommandExecutor`、`mc/ServerQuery` | 系统聊天包注入（免签名验证）、借 RconConsoleSource 捕获命令输出（不涉网络）、直读内存查 TPS/玩家 |
| 菜单 | `menu/.../MenuSystem`、`MenuConfig`、`MenuInput`、`MenuItems` | OP 箱子菜单：改配置、工单、白名单 |

### 线程模型（改动请保持）

- OneBot 事件、官方 WS dispatch 各自独立单线程保序；MC 注入走主线程 `execute`；
  命令执行/白名单走主线程阻塞执行。网关回调里不要直接碰世界状态。

## 三、构建与多版本测试

每个加载器目录独立构建（无根工程聚合）：

```bash
# 例：Fabric 26.3（JDK 25）
cd fabric-26.3 && gradle build
# NeoForge 1.21.1（JDK 21）；Fabric/Forge 1.20.1（JDK 17）
cd mod && gradle build
```

- 版本号写在各工程 `build.gradle` 的 `version`，发版需逐个改齐（当前均为 1.1.0-beta3）
- 作者本机环境：`GRADLE_USER_HOME=C:\gradle-home`，Gradle 8.11 与 JDK 21 在本地缓存，
  `mod` 工程靠 `localrepo/` + files() 绕开 maven.neoforged.net 直连失败；
  JVM 直连该域名会被 TLS 中间盒拦，需本地代理（细节见 git 历史 commit `b79cb97`）
- 冒烟测试方法：起无头服务端装 jar 看加载与 `Done`、正常关服。
  2027-01-02 已验证 Fabric 1.20.1 与 26.3 可加载 beta3+菜单测试包；
  Forge/NeoForge/26.1/26.2/26.4 仅做过静态检查。菜单点击交互需真人进服验证
- OneBot 自测：`python tests/mock_onebot.py`（正向 WS + token 校验 + 动作应答）

## 四、配置要点

- 主配置 `config/keleserverlink/config.yml`，每项有中文注释；升级自动迁移并生成 `.bak`
- QQ 三种接入：OneBot 外部（真实 QQ 号，需 NapCat/Lagrange 等）、
  内置官方转接器（embedded，无外部程序、虚拟号）、官方 WS 直连（虚拟号）。
  虚拟号用户 `300xxxxxx`、群 `400xxxxxx`，持久化在 `qq_official_ids.json`
- Telegram/Discord 配置结构与 QQ 同名（`connector.Telegram.*` / `connector.Discord.*`）
- 默认关闭需显式开启：白名单申请、多服互联（`shared_dir`）、Discord 身份组、日报/周报
- 群里 `#配置检验` 查配置错误，`#重载配置` / `/kele reload` 热重载，`#测试` 一键自检

## 五、已知问题（2027-01-02 代码审查摘要，未修复）

完整清单见审查报告（不在仓库内）；按优先级摘录：

**权限放大（最优先）**
1. `#违禁词/#关键词/#待办` 增删无管理员校验，任意群成员可拦截全群、植入自动回复
2. 普通用户 `#解绑 <他人>` 可把他人移出白名单；绑定无所有权证明，可抢绑 OP 名
3. 自动绑槽包含管理员群，任意群首条消息可抢占管理槽、全群变管理员；
   admin 群全员管理员，`friend_is_admin` 时任意私聊者全权
4. `#执行` 黑名单可被 `execute run stop` 等绕过；监听群为空时接受所有群；
   TG/DC 私聊可注入全服

**网关必现 bug**
5. Discord 心跳首次睡眠公式错误，约 76% 概率连接后 41–82 秒误杀健康连接，线程累积
6. QQ 官方 WS `reconnectRequested` 残留，重连后约 15 秒误断新连接
7. OneBot/QQ WS 忽略分片标志，大消息丢事件；Discord token 失效每 5 秒无限重连；
   OneBot access_token 明文进日志

**配置/数据**
8. ConfigEditor 路径尾点可毁整段配置；MiniYaml 静默丢行；配置迁移被校验否决；
   UpdateChecker 读错配置路径（`update.github_token` vs `system.update.*`）永不生效
9. BoundSystem 双绑删一、解绑不校验归属；ColorCodes 漏 l/m/n 格式码

**菜单（测试 jar 审查）**
10. 工单回复/结单异步执行前不复查 OP 权限；菜单改任意配置全量 reload 重启 QQ 连接器；
    白名单添加假成功；基岩版名字（`.Steve`）无法在菜单移除

另有热重载丢状态、MCDR 桥接串话、无消息去重、无界队列、投票跨群等问题，详见审查报告。

## 六、许可证现状（如实记录，勿擅自更改）

- **投票模块 + QQ 表情映射**（`vote/*.java`、`util/QQEmoji.java` 及相关资源/脚本）：
  改编自 MCDR 插件 [PF-GUGUBot v2.2.4](https://github.com/PFingan-Code/PF-GUGUBot/tree/v2.2.4)
  的投票逻辑与表情映射，按上游要求以 **GPL-3.0-only** 授权，署名与分项说明见根目录 `LICENSE`
- **其余 kele 原创内容**：**CC BY-NC-ND 4.0**（作者意愿：禁止商用、二创、二次分发）
- **争议点**：两部分编译进同一 JAR，若组合构成 GPL 覆盖的单一作品，
  整包分发须能按 GPLv3 授权，CC BY-NC-ND 的限制与此不兼容；
  Modrinth 管理员亦以此为由不接受 All Rights Reserved。
  解决路径二选一（作者未定）：① 整包认 GPLv3 开源；② 彻底重写 gugubot 衍生逻辑后用 ARR。
  在解决前，`LICENSE` 已声明请勿分发组合构建

## 七、待办

- [ ] Modrinth / MC 百科审核结果跟进；被退则按管理员原话逐条改
- [ ] 许可证路线决策（GPLv3 整包 vs 重写衍生逻辑）
- [ ] 修复第五节权限链问题（优先级最高）
- [ ] 菜单真人进服验证（打开/点击/铁砧输入）与 10 号问题修复
- [ ] Forge/NeoForge/26.1/26.2/26.4 实际启动测试补齐
- [ ] 历史误提交的日志/数据库仍在 git 历史中（如需彻底清除要做 history rewrite 并强推，慎重）

## 八、历史背景

前身是 MCDReforged 插件（依赖 MCDR + 前置插件 + RCON），因 RCON 暴露管理端口、
多组件部署、聊天签名验证等问题重构为单 mod。插件时代文档归档在 `docs/legacy/`，
仅作追溯；旧插件代码已从仓库移除，git 历史可查。
