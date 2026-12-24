# -*- coding: utf-8 -*-
"""生成 MC百科 / 发布页用的文案（中文），供人工复制。

不放进 jar —— 只是把定稿文案落到一个文件里，方便提交时直接粘贴。
"""
import io
import os

OUT = r'F:\vibe coding工程\gugubot-qq-ws\docs'

SUMMARY = ("kele's ServerLink（可乐的群服互通）是一款将 QQ 群、Telegram、Discord "
           "与 Minecraft 服务器互联的服务端模组。支持群聊与游戏的聊天互通、玩家进出、"
           "死亡及成就播报、账号绑定与白名单、群内命令管理、关键词自动回复、投票表决、"
           "定时广播等功能。")

BODY = """kele's ServerLink（可乐的群服互通）是一款将 QQ 群、Telegram、Discord 与 Minecraft 服务器互联的服务端模组。

## 主要功能

- **双向聊天互通**：群聊消息注入游戏聊天框，游戏内聊天按可配置模板转发回群
- **进出与播报**：玩家进服/退服、死亡、成就、开关服通知，可单独开关
- **账号绑定与白名单**：`#绑定` / `#解绑` / `#绑定列表` / `#我是谁`，绑定自动加白、解绑自动移白
- **群内命令管理**：状态、在线玩家、TPS、远程执行、重载配置、配置检验等
- **关键词与违禁词**：关键词自动回复、违禁词拦截
- **投票表决**：群里发起关服投票，其他人回复赞成/反对，通过后自动执行
- **定时广播与卡顿告警**：定时公告、TPS 掉帧告警
- **多平台并行**：QQ、Telegram、Discord 可同时开启，互不影响

## 特点

服务端模组形态，**不需要 RCON**，在线玩家、TPS、远程命令等能力直接读取服务端内存并调用命令系统，mod 侧不监听任何端口，单端口面板服也能用。

## 支持平台

| 加载器 | Minecraft 版本 |
|---|---|
| Fabric | 1.20.1、26.1、26.2、26.3、26.4 |
| Forge | 1.20.1 |
| NeoForge | 1.21.1 |

Fabric 版需要安装 Fabric API。仅服务端安装，客户端无需安装。

## 安装

1. 把 jar 放进服务端的 `mods/` 目录
2. 启动一次服务器，生成 `config/keleserverlink/` 目录（`config.yml` 与日志）
3. 编辑 `config.yml` 中要使用的平台段落，填入对应的连接配置
4. 在群里发送 `#帮助` 验证

## 致谢

本模组的产品思路与功能设计参考了 MCDReforged 插件 **GUGUBot** —— 一个在 MC 服务器上长期运行的 QQ 与 Minecraft 聊天互通方案。特别感谢 GUGUBot 项目及其作者提出的原始思路，以及围绕它形成的社区。

## 反馈

- 问题反馈：<https://github.com/szkele1145/kele-serverlink/issues>
- Modrinth：<https://modrinth.com/mod/keleserverlink>
"""


def main():
    os.makedirs(OUT, exist_ok=True)
    path = os.path.join(OUT, 'mcmod_description.md')
    with io.open(path, 'w', encoding='utf-8', newline='\n') as f:
        f.write('# 简介（填 MC百科「简介」栏）\n\n')
        f.write(SUMMARY)
        f.write('\n\n---\n\n')
        f.write('# 正文（填 MC百科「详细描述」栏）\n\n')
        f.write(BODY)
    print('written:', path)
    print('summary length:', len(SUMMARY))


if __name__ == '__main__':
    main()
