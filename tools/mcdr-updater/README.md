# kele's Mod Updater

开服前自动把最新的 **kele's ServerLink（NeoForge 1.21.1）** 换进服务端 `mods/`。

## 为什么不用"运行中替换"

服务器运行时 mods/ 里的 jar 是已加载状态，替换会导致类加载问题。本插件只在
**`on_server_start_pre`**（服务端启动前、mods 还没被加载时）替换，安全。

## 安装

把 `kele_mod_updater.mcdr` 放进 MCDR 的 `plugins/` 目录，重载插件或重启 MCDR。

首次加载会在 `config/kele_mod_updater/config.json` 生成配置。

## 配置

```json
{
  "repo": "szkele1145/kele-serverlink",
  "asset_pattern": "keleserverlink-.*-neoforge-.*\\.jar",
  "mods_dir": "mods",
  "auto_update_on_start": true,
  "include_prerelease": false,
  "keep_backup": true,
  "github_token": "",
  "timeout_seconds": 30
}
```

| 字段 | 说明 |
|---|---|
| `repo` | GitHub 仓库 `owner/name` |
| `asset_pattern` | 要拉哪个资产的**正则**；默认只匹配 NeoForge 版，Fabric 版不会被误拉 |
| `mods_dir` | 相对服务端工作目录的 mods 路径 |
| `auto_update_on_start` | 开服前自动检查并更新 |
| `include_prerelease` | true = 也考虑预发布（取最新 release 而非 latest） |
| `keep_backup` | 旧版移到 `mods/.backup/`，可手动回退 |
| `github_token` | 可选。匿名调用 GitHub API 限 60 次/小时，多台服务器建议填 |

## 命令

| 命令 | 作用 |
|---|---|
| `!!klsl status` | 当前安装的 jar、mods 目录、自动更新开关 |
| `!!klsl check` | 只检查有没有新版本（不下载） |
| `!!klsl update` | 立即下载安装（**重启服务器后生效**） |

## 行为说明

1. 开服前查 GitHub 最新 Release
2. 在 assets 里匹配 `asset_pattern`（跳过 sources/javadoc）
3. 若 `mods/` 里已有同名 jar → 视为已是最新，跳过
4. 否则下载 → 原子替换 → 旧版移到 `mods/.backup/`
5. 任何网络/API 异常都**只记日志，不阻塞开服**

## 排错

- 日志前缀 `[Updater]`
- 被限流（HTTP 403/429）→ 填 `github_token`
- 想回退：`mods/.backup/` 里拿出旧 jar 覆盖回去


## 关于 #mcdr 命令转发

**mod 1.0.0+ 已内置该能力，本插件不再是必需品。**

mod 侧的实现：#mcdr !!MCDR reload → mod 往服务器 stdout 输出一行标准玩家
聊天格式 [HH:mm:ss] [Server thread/INFO]: <KeleBot> !!MCDR reload；MCDR 的
GeneralReactor 会把任何「来源是服务器输出且能解析出玩家名」的行交给
command_manager 执行，于是这条命令被当作 KeleBot 发出的 MCDR 命令执行。

**只需在 MCDR 的 config/permission.yml 里授权一次：**

`yaml
KeleBot: admin
`

（名字对应 mod 配置里的 mcdr.executor_name。）

本插件里的 on_info 监听 [KELE_MCDR] 标记的旧通道保留下来做向后兼容
（老版本 mod 走这条），新版本 mod 不会触发它，两者不冲突。
