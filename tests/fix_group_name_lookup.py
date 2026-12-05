# -*- coding: utf-8 -*-
"""群名查找支持虚拟号反查（custom_group_name 用真实群号配也能生效）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
old = '''        // 群名（自定义群名优先）
        String groupName = groupId;
        java.util.Map<String, Object> custom = config.getMap("connector.QQ.permissions.custom_group_name");
        if (!custom.isEmpty()) {
            Object v = custom.get(groupId);
            if (v != null) {
                groupName = String.valueOf(v);
            }
        }'''
new = '''        // 群名（自定义群名优先）
        //
        // 查找要**同时支持两种配法**：
        //   1) 配真实群号（1135458138）—— 用户直觉，官方模式下收到的却是虚拟号
        //   2) 配虚拟号（400xxxxxx）—— 能精确命中，但用户通常不知道号是多少
        // 所以先用 groupId 直接查；查不到就把 groupId 当虚拟号反查 openid，
        // 再由 openid 找到配置的槽位号（真实群号）再查一次。
        String groupName = groupId;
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
        }'''
assert old in t, "anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("group name reverse lookup added")
