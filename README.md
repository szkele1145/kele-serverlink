# kele's ServerLink

**QQ / Telegram / Discord ⇄ Minecraft 双向聊天互通，一个 mod 搞定。**

不用装 MCDR，不用开 RCON，不用占端口。放到 `mods/` 里、改一行配置就能用。

- **1.1.0-beta4** 支持 Fabric 1.20.1、26.1、26.2、26.3、26.4 和 NeoForge 1.21.1。Forge 1.20.1 停留在 beta1。
- 支持 **QQ / Telegram / Discord 三平台**，可同时接入、互不干扰
- 只装**服务端**，客户端什么都不用装
- Windows / Linux 都行，单端口面板服也能用
- [正式版 v1.0.5](https://github.com/szkele1145/kele-serverlink/releases/latest) · [测试版 v1.1.0-beta4](https://github.com/szkele1145/kele-serverlink/releases/tag/v1.1.0-beta4) · [更新说明](docs/ServerLink-1.1.0-beta3.md)


## 🧩 支持版本矩阵

| Minecraft | 加载器 | 模组版本 | 状态 |
|---|---|---|---|
| 26.1 / 26.2 / 26.3 / 26.4 | Fabric（需 Fabric API） | 1.1.0-beta4 | 测试版 |
| 1.21.1 | NeoForge | 1.1.0-beta4 | 测试版 |
| 1.20.1 | Fabric（需 Fabric API） | 1.1.0-beta4 | 测试版 |
| 1.20.1 | Forge | 1.1.0-beta1 | 已停更，不再更新 |

正式版为 v1.0.5。1.1.0 仍在 beta，新增箱子菜单（`/kelemenu`）等功能，
升级前请备份 `config/keleserverlink/`。

---

## 🚀 懒人版三步安装

### 第 1 步：把 jar 放进服务端

```
服务器目录/mods/keleserverlink-1.21.1-neoforge-1.1.0-beta4.jar
```

Fabric 服务端还需安装对应游戏版本的 Fabric API。升级前先停服，备份配置和旧 jar，确保 mods 目录中只保留一个 ServerLink 版本。

### 第 2 步：启动一次服务器

会自动生成这个目录：

```
服务器目录/config/keleserverlink/
├─ config.yml            ← 配置文件（每一项都有中文注释）
├─ keleserverlink.log    ← 本 mod 的日志（排障就看这个）
├─ players.json          ← 绑定数据
└─ active_whitelist.json ← 活跃白名单
```

### 第 3 步：改配置里那一行

打开 `config/keleserverlink/config.yml`，按你的情况**只改一处**：

#### 情况 A：用 OneBot（推荐，能得到真实 QQ 号）

先在 NapCat / Lagrange / 任意 OneBot v11 实现里开启「正向 WebSocket 服务端」，
然后改这三行：

```yaml
connector:
  QQ:
    connection:
      type: onebot
      host: 127.0.0.1      # OneBot 服务端地址
      port: 15630          # OneBot 的 WS 端口
      token: ""            # OneBot 设了 token 就填一致，没设留空
```

#### 情况 B：内置官方转接器（不装 gensokyo 也能用 onebot 模式）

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
> 群里发 `#我是谁` 能看到自己的虚拟号 —— 官方模式下 `admin_ids` 就要填这个号。

### 然后重启服务器（或群里发 `#重载配置`）

群里发 `#帮助` 有反应就说明通了。

---

## 📋 常用命令

| 命令 | 作用 |
|---|---|
| `#绑定 <游戏ID>` | 绑定游戏账号（绑定后才能用投票/白名单） |
| `#解绑` | 解绑 |
| `#绑定列表` / `#我是谁` | 查看自己的绑定 |
| `#玩家列表` | 在线玩家 |
| `#TPS` | 服务器性能 |
| `#排行 在线\|发言\|死亡` | 玩家排行榜 |
| `#执行 <MC命令>` | 远程执行服务器命令（管理员） |
| `#状态` | 查看模组连接、机器人标识和出站统计 |
| `#服务器状态` 或 `#状态图` | 查看服务器在线人数和性能图表 |
| `#帮助` | 全部命令 |
| `#klsl` | 项目信息 / 免责声明 |
| `#配置检验` | 检查配置有没有写错（管理员） |
| `#重载配置` | 热重载，不用重启（管理员） |
| `#测试` / `#自检` | 一键自检：版本/配置/语言/三平台连接/绑定/数据目录，全只读（v1.0.4） |
| `#改配置 <路径> <值>` | 群里改配置并热重载；只发 `#改配置 <前缀>` 可列出可改项（v1.0.4） |

**投票**：群里发「关服」发起，别人发「同意」/「反对」表决（需在 `config.yml` 里 `vote.enable: true`）

**运行时开关**：`#关键词 开启` / `#违禁词 关闭` / `#待办 开启` …（管理员）

### 🎮 游戏内命令（v1.0.4）

群里能做的，游戏里也能做：

| 命令 | 作用 |
|---|---|
| `/kelemenu` | 打开箱子菜单：OP 是配置、反馈工单和白名单管理菜单；普通玩家只有新建工单/反馈和查看自己的记录 |
| `/kelefeedback <内容>`、`/kelereport <内容>` | 游戏内提交反馈/举报（无需 OP） |
| `/keleticket <编号>` | 查询自己提交的工单/反馈（无需 OP） |
| `/kele test` | 一键自检，等同群里 `#测试`（不限管理员） |
| `/kele setconfig <路径> <值>` | 游戏内改配置并热重载，等同 `#改配置` |
| `/kele language <zh_cn\|en_us>` | 切换语言，**写回 config.yml**，重启后保持 |
| `/kele status` | 服务器状态面板 |
| `/kele reload` | 热重载配置 |

在原版客户端执行 `/kelemenu` 即可操作（`/kele menu` 是别名）。OP 打开的是管理菜单；普通玩家打开的是反馈与工单菜单，只能新建工单/反馈、查看自己的记录，进不了配置和白名单页（点击、铁砧提交、异步处理都会复查权限）。玩家提交有 20 秒冷却、300 字上限和 5 条待处理上限防刷。打开菜单期间背包也会锁定。`/kele` 其余子命令（help/reload/status/language/test/setconfig）仍需 OP。

- 配置按 `config.yml` 层级展开。进入 `system → bound → whitelist_add_with_bound`，左键点击混凝土可切换绑定时自动加白名单。亮绿色为 true，红色为 false。黄色和蓝色表示不同选项，悬浮可看下一项。切换后立即保存并重载。
- 文字和数字用铁砧输入，左键点右侧绿宝石提交，Esc 取消。单次最多 50 个字符，简单列表逐条编辑，清空已有条目并确认可删除。凭据、敏感权限和复杂结构需在文件中修改。
- 反馈、举报与工单按状态分页，可查看内容、回复及结单；玩家在菜单里提交的工单/反馈也会出现在这里。白名单页可添加 Java 玩家，点击已有玩家后需再次确认移除。

> Telegram / Discord 的配置结构与 QQ 完全同名
>（`connector.Telegram.*` / `connector.Discord.*`），把 `enable` 改 `true`、
> 填上 bot token（`proxy` 国内访问 TG/DC 可能需要）即可启用：

```yaml
connector:
  Telegram:
    enable: true
    token: "123456:ABC-DEF..."     # @BotFather 给的 token
    proxy: ""                       # 可选，http 代理
    permissions:
      group_ids: ["-1001234567890"] # 要互通的 chat id
  Discord:
    enable: true
    token: "MTA..."                 # Discord Developer Portal 的 bot token
    guild_ids: ["1234567890"]       # 要互通的服务器/频道 id
```

---

## ❓ 常见问题

**Q：QQ 消息不进游戏 / 游戏消息不进 QQ？**
1. 看 `config/keleserverlink/keleserverlink.log`（本 mod 自己的日志，比 `logs/latest.log` 干净得多）
2. 最常见：`group_ids` 填了群号但填错；或者 OneBot 那边的 token 不一致（日志会明确写「access token 无效」）
3. 群里发 `#配置检验`，会把常见配置错误一次列出来

**Q：需要开 RCON 吗？**
不需要。玩家列表、TPS、命令执行都是直接从服务端内存读/调用，不占任何管理端口。
服务器本身有端口是正常的（那是 MC 的），本 mod **自己不监听任何端口**。

**Q：客户端要装什么吗？**
不用。QQ 消息是以系统聊天包注入的，任何原版客户端都能看到。
想**在游戏里看到 QQ 图片**的话，客户端装 ChatImage 之类的 mod，然后把 `chat_image` 改成 `true`。

**Q：离线服务器会报「聊天验证错误」吗？**
不会。本 mod 不走玩家聊天包，直接走系统消息包。

**Q：`#执行` 会不会失控？**
内置高危命令黑名单（`stop` / `ban` / `ban-ip` / `whitelist off` 拒绝从 QQ 执行）。

**Q：日志在哪里？**
`config/keleserverlink/keleserverlink.log`，超过 5MB 自动轮转一份 `.1`。

---

## 🔗 链接

- 仓库：<https://github.com/szkele1145/kele-serverlink>
- 问题反馈：<https://github.com/szkele1145/kele-serverlink/issues>
- Modrinth：<https://modrinth.com/mod/keleserverlink>
- 反馈 QQ 群：1129543042

### ⬇️ 下载

| 游戏版本 | 加载器 | 文件 |
|---|---|---|
| 26.1 / 26.2 / 26.3 / 26.4 | Fabric | `keleserverlink-<版本>-fabric-1.1.0-beta4.jar` |
| 1.20.1 | Fabric | `keleserverlink-1.20.1-fabric-1.1.0-beta4.jar` |
| 1.20.1 | Forge（已停更） | `keleserverlink-1.20.1-forge-1.1.0-beta1.jar` |
| 1.21.1 | NeoForge | `keleserverlink-1.21.1-neoforge-1.1.0-beta4.jar` |

[下载 v1.1.0-beta4](https://github.com/szkele1145/kele-serverlink/releases/tag/v1.1.0-beta4) 提供 6 个模组 jar、可选的 MCDR 更新器 `kele_mod_updater-v1.2.1.mcdr` 和 SHA256SUMS。Forge 用户可下载 [beta1](https://github.com/szkele1145/kele-serverlink/releases/tag/v1.1.0-beta1)。

### v1.1.0 测试版功能

群管理员可用 `#工单 列表` 查看待处理记录。请先配置私密的管理会话，详见[工单管理说明](docs/ServerLink-1.1.0-beta2.md)。

| 功能 | 群里怎么用 | 说明 |
|---|---|---|
| 在线统计图 | `#在线统计`、`#在线统计 6h`、`#在线统计 今天`、`#在线统计 昨天`、`#在线统计 7d`、`#在线统计 12-20 12-25` | 每分钟采样，保留 90 天。曲线平滑，橙色为关服时段，空白表示无记录 |
| 服务器状态图 | `#状态图` 或 `#服务器状态` | 在线人数、TPS、内存、玩家头像 |
| 性能统计图 | `#性能统计 24h` | TPS、MSPT、堆内存历史曲线 |
| 玩家档案 | `#查玩家 Steve` | 在线时长、死亡、消息数、首次与最近上线 |
| 上周报告 | `#周报` | 活跃玩家、环比、人时、最高在线 |
| 白名单申请 | `#申请 Steve 建筑生存` | 管理员 `#通过 编号` 或 `#拒绝 编号` |
| 反馈与举报 | `#反馈 内容`、`#举报 内容`，游戏内 `/kelefeedback 内容` | 管理员 `#回复 编号 内容`、`#结单 编号` |
| 多服互联 | 配 `shared_dir` 后自动互通，`#全服状态` 查看各服 | 需管理员配置共享目录 |
| Discord 身份组 | 绑定后自动同步，`#同步身份组` 手动触发 | 需配置服务器 ID 与身份组 ID |

**统计图说明**：默认查最近 24 小时，最多 90 天。曲线按时段取平均，峰值取实际采样值。日期区间包含首尾两天，按服务器时区计算。Telegram、Discord、外部 OneBot、QQ 官方直连和内置转接器均支持群聊发图，发图失败时返回文字报告。

**默认关闭**：白名单申请、多服互联、Discord 身份组、每日与每周报告都需要在配置里显式开启，避免升级后意外触发。

### 配置说明

配置文件在 `config/keleserverlink/config.yml`。升级模组后会自动迁移到新格式并保留你的设置，同时生成 `.bak` 备份。保存配置时会尽量保留原有注释。

```yaml
system:
  online_report:
    enable: true          # 开关统计
    name: 我的服务器      # 图片左上角显示的名字
    theme: light          # light 浅色 / dark 深色
    filter_bots: true     # 排除假人
    daily_time: '21:00'   # 留空关闭日报
    daily_groups: []      # 日报目标，需同时属于通知群
  community:
    staff_session: ''     # 管理群，如 'QQ:123456'
    approval: false       # 白名单申请审核
    shared_dir: ''        # 多服共用目录（绝对路径）
    server_id: ''         # 本服唯一代号
```

### 新手上手

1. 配置机器人和群号后执行 `/kele reload`、`/kele test`，群内发 `#帮助`。
2. 玩家：`#绑定 Steve`（换成自己的游戏名）→ `#我是谁` → `#在线`。
3. 更多功能发 `#帮助 全部`，管理员发 `#帮助 管理`，统计功能发 `#帮助 统计`。
4. 自然语言别名：`#怎么玩`、`#谁在线`、`#卡不卡`、`#我的绑定`、`#在线走势`、`#今日在线`。

### MCDR 服务器多开用户

装 `kele_mod_updater-v1.1.mcdr`（先将旧包移出 plugins，勿同时加载）后可在群里发一条命令给所有服自动更新 mod —— 插件自动识别游戏版本和加载器、下载对应 jar、备份旧版。


## 🛠️ 从源码构建（开发者）

仓库按「共享业务源码 + 各加载器薄壳」组织，完整说明见[交接文档](docs/HANDOFF.md)：

| 目录 | 内容 |
|---|---|
| `common/` | 1.20.1 系共享源码（Fabric/Forge 1.20.1 用） |
| `common26/` | 26.x / NeoForge 1.21.1 系共享源码（与 common 仅少数文件不同） |
| `menu/` | 箱子菜单（MenuSystem/MenuConfig + 各映射变体） |
| `mod/` | NeoForge 1.21.1 工程 |
| `fabric-1.20.1/`、`fabric-26.1/` ~ `fabric-26.4/` | 各 Fabric 工程 |
| `forge-1.20.1/` | Forge 工程（停更） |
| `tests/`、`tools/`、`docs/` | 自测脚本、构建辅助、文档 |

每个加载器目录是独立 Gradle 工程，进去执行 `gradle build` 即可
（26.x 需 JDK 25，1.21.1 需 JDK 21，1.20.1 需 JDK 17）。
改共享逻辑时注意 `common` 与 `common26` 两份源码要同步。

## 🙏 致谢

投票逻辑和 QQ 表情映射改编自 MCDReforged 插件 [GUGUBot v2.2.4](https://github.com/PFingan-Code/PF-GUGUBot/tree/v2.2.4) —— 一个在 MC 服务器上长期运行的 QQ 与 Minecraft 聊天互通方案。

特别感谢 GUGUBot 项目及其作者提出的原始思路，以及围绕它形成的社区。

## 📄 免责声明

本模组按[组件分别授权](LICENSE)，按「现状」提供，不附带任何担保。使用即表示你理解：

- QQ 与游戏聊天互通意味着群里内容会出现在服务器内，请自行管理群成员与权限；
- 本模组可远程执行游戏命令（有黑名单但无法穷举），误用/滥用后果由使用者承担；
- 绑定关系、白名单变更会写入服务器配置目录，请自行备份；
- 第三方接入端（OneBot 服务端 / QQ 官方平台）的可用性与数据政策不受本模组控制。

与 Minecraft、Mojang、腾讯 QQ 均无隶属关系。

## 📜 许可证

- 投票模块、QQ 表情映射及相关资源与生成脚本采用 [GNU GPLv3](LICENSES/GPL-3.0-only.txt)。
- 其余未单独标注的 kele 原创内容沿用 [CC BY-NC-ND 4.0](https://creativecommons.org/licenses/by-nc-nd/4.0/)。第三方内容保留原许可。

具体文件和上游来源见[分项许可说明](LICENSE)。当前构建会把两部分编译到同一 JAR。解决整包授权兼容性之前，请勿分发该组合构建。
