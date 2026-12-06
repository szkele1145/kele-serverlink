# -*- coding: utf-8 -*-
"""定时广播：加「列表」与「立即发送」。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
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


# ---------- 1) Announcer：describe / triggerNow ----------
edit(r"system\Announcer.java", [
    ('''    void tick() {
        tickAnnounce();
        tickLagAlert();
    }''',
     '''    void tick() {
        tickAnnounce();
        tickLagAlert();
    }

    /**
     * 列出当前配置的定时消息（给 {@code #广播 列表} 用）。
     *
     * @return 可读描述；没有配置时给出配置指引
     */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        boolean enabled = config.getBoolean("system.announce.enable", false);
        sb.append("定时广播：").append(enabled ? "已开启" : "已关闭").append('\\n');
        java.util.List<String> groups = targetGroups("system.announce.groups");
        sb.append("目标群：").append(groups.isEmpty() ? "（未指定，回退通知/转发群）"
                : String.join(", ", groups)).append('\\n');
        java.util.List<Item> snapshot;
        synchronized (items) {
            snapshot = new ArrayList<>(items);
        }
        if (snapshot.isEmpty()) {
            sb.append("\\n还没有配置任何定时消息。\\n")
                    .append("在 config.yml 的 system.announce.items 里加，例如：\\n")
                    .append("  system:\\n")
                    .append("    announce:\\n")
                    .append("      enable: true\\n")
                    .append("      items:\\n")
                    .append("        - interval: 1800\\n")
                    .append("          message: \\"服务器在线 {online}/{max} 人，欢迎加入！\\"");
            return sb.toString();
        }
        sb.append("共 ").append(snapshot.size()).append(" 条：\\n");
        long now = System.currentTimeMillis();
        for (int i = 0; i < snapshot.size(); i++) {
            Item it = snapshot.get(i);
            long remain = Math.max(0, it.nextDueAt - now) / 1000L;
            String text = it.message.length() > 60
                    ? it.message.substring(0, 60) + "…" : it.message;
            sb.append(i + 1).append(". 每 ").append(it.intervalSeconds).append(" 秒")
                    .append("（约 ").append(remain).append(" 秒后） ")
                    .append(text).append('\\n');
        }
        return sb.toString().trim();
    }

    /**
     * 立即发送第 {@code index} 条定时消息（下标从 1 开始）。
     *
     * @return 结果描述；没有配置返回提示
     */
    public String triggerNow(int index) {
        java.util.List<Item> snapshot;
        synchronized (items) {
            snapshot = new ArrayList<>(items);
        }
        if (snapshot.isEmpty()) {
            return "还没有配置任何定时消息（见 system.announce.items）。";
        }
        int idx = index - 1;
        if (idx < 0 || idx >= snapshot.size()) {
            return "序号超范围：共 " + snapshot.size() + " 条。";
        }
        Item it = snapshot.get(idx);
        int online = 0;
        int max = 0;
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            online = ServerQuery.onlineCount(server);
            max = ServerQuery.maxPlayers(server);
        }
        String text = it.message
                .replace("{online}", String.valueOf(online))
                .replace("{max}", String.valueOf(max));
        int sent = 0;
        for (String groupId : targetGroups("system.announce.groups")) {
            try {
                sender.accept(groupId, text);
                sent++;
            } catch (Exception e) {
                LOGGER.warn("[广播] 立即发送到群 {} 失败: {}", groupId, e.toString());
            }
        }
        // 重置这条的计时，避免刚手动发完又立刻自动发一次
        synchronized (items) {
            it.nextDueAt = System.currentTimeMillis() + it.intervalSeconds * 1000L;
        }
        return "已发送第 " + index + " 条到 " + sent + " 个群：" + text;
    }''', "describe + triggerNow"),
])

print("---- announcer done ----")
