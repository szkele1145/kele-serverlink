# kele's Mod Updater 1.2.1

自动识别 Minecraft 版本和加载器，为服务端安装匹配的 ServerLink。模组可独立运行，自动更新功能需要 MCDR。

## 安装和配置

将 `kele_mod_updater-v1.2.1.mcdr` 放进 MCDR 的 `plugins/`，移出旧版插件，然后重载插件或重启 MCDR。首次加载会生成 `config/kele_mod_updater/config.json`。

| 配置 | 默认值 | 用途 |
|---|---|---|
| `minecraft_version` | `auto` | 无法识别时填写游戏版本，例如 `1.21.1` |
| `loader` | `auto` | 可手动指定 `fabric` 或 `neoforge` |
| `mods_dir` | `mods` | 相对服务端工作目录的模组路径 |
| `auto_update_on_start` | `true` | 开服前检查更新 |
| `include_prerelease` | `false` | 开启后自动检查也会提示测试版，安装仍需确认 |
| `keep_backup` | `true` | 在 `mods/.backup/` 保留原文件 |

## 管理命令

| 命令 | 用途 |
|---|---|
| `!!klsl status` | 查看安装情况和待确认的更新 |
| `!!klsl check` | 仅检查更新 |
| `!!klsl update` | 请求安装，更新模组后重启服务器生效 |
| `!!klsl confirm <编号>` | 在 5 分钟内确认测试版更新 |
| `!!klsl cancel` | 取消自己的待确认更新 |

下载后会检查 jar 完整性、加载器和模组核心类。替换失败时插件会尝试恢复原文件，如需手动回退，请先停服，再从 `mods/.backup/` 取出旧 jar 替换当前版本。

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
