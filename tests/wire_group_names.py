# -*- coding: utf-8 -*-
"""接入 GroupNames：#设置群名 命令 + 显示回退。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = BASE + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------------- 主类 ----------------
edit(r"KeleServerLinkMod.java", [
    # 字段
    ('''    /** 最近一次收到群消息的群号（配置形态）。''',
     '''    /** 群显示名（group_names.json，由 #设置群名 维护）。 */
    private com.kele.serverlink.system.GroupNames groupNames;

    /** 最近一次收到群消息的群号（配置形态）。''', "field"),

    # 初始化（紧跟 activeWhiteList）
    ('''        activeWhiteList = new ActiveWhiteList(dataDir.resolve("active_whitelist.json"));''',
     '''        groupNames = new com.kele.serverlink.system.GroupNames(dataDir);
        activeWhiteList = new ActiveWhiteList(dataDir.resolve("active_whitelist.json"));''',
     "init"),

    # 群名解析：统一走 groupNameFor
    ('''        String groupName = groupId;
        java.util.Map<String, Object> custom = config.getMap("connector.QQ.permissions.custom_group_name");
        if (!custom.isEmpty()) {
            Object v = custom.get(groupId);
            if (v == null && idMapper != null) {
                String openid = idMapper.toOpenid(groupId);
                if (openid != null && !openid.isEmpty() && !openid.equals(groupId)) {
                    String slot = idMapper.slotOfOpenid(openid);
                    if (slot != null && !slot.isEmpty()) {
                        v = custom.get(slot);
                    }
                }
            }
            if (v != null) {
                String name = String.valueOf(v);
                if (!name.isEmpty()) {
                    groupName = name;
                }
            } else if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("[Kele] 群 {} 没有配置群名（custom_group_name 可加 \\"{}\\": 群名）",
                        groupId, groupId);
            }
        }''',
     '''        String groupName = groupNameFor(groupId);''', "display uses resolver"),
])

# 新增 groupNameFor 方法（放在 forwardGroupIds 之前）
p = BASE + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
anchor = '''    /**
     * 转发目标群列表。'''
method = '''    /**
     * 解析群在游戏内显示的名字。
     *
     * <p>优先级：{@code group_names.json}（{@code #设置群名} 设置）→
     * {@code custom_group_name} 配置（支持真实群号/虚拟号）→ 兜底 {@code QQ}。
     *
     * <p>兜底特意**不用群号**：官方模式下群号是虚拟的（400xxxxxx 之类），
     * 显示出来既不好看也让人误以为是真实群号（用户明确反馈「群号非常假」）。
     */
    private String groupNameFor(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return "QQ";
        }
        if (groupNames != null) {
            String n = groupNames.get(groupId);
            if (n != null && !n.isEmpty()) {
                return n;
            }
        }
        java.util.Map<String, Object> custom =
                config.getMap("connector.QQ.permissions.custom_group_name");
        if (!custom.isEmpty()) {
            Object v = custom.get(groupId);
            if (v == null && idMapper != null) {
                // 用户按真实群号配、但收到的是虚拟号时，反查一次
                String openid = idMapper.toOpenid(groupId);
                if (openid != null && !openid.isEmpty() && !openid.equals(groupId)) {
                    String slot = idMapper.slotOfOpenid(openid);
                    if (slot != null && !slot.isEmpty()) {
                        v = custom.get(slot);
                    }
                }
            }
            if (v != null && !String.valueOf(v).isEmpty()) {
                return String.valueOf(v);
            }
        }
        return "QQ";
    }

    /**
     * 转发目标群列表。'''
assert anchor in t, "groupNameFor anchor"
t = t.replace(anchor, method, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("  ok: groupNameFor method")
