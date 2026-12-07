# -*- coding: utf-8 -*-
"""配置自愈：lag_alert 段缺失时自动补齐并开启。"""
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


edit(r"system\Announcer.java", [
    ('''    public void reload() {
        synchronized (items) {''',
     '''    public void reload() {
        ensureLagAlertSection();
        synchronized (items) {''', "reload hook"),

    ('''    /**
     * 把条目的触发条件说成人话（给 #广播 列表 用）。 */''',
     '''    /**
     * 确保 {@code system.lag_alert} 段存在且开启。
     *
     * <p><b>为什么要自愈</b>：用户反馈「TPS 警告不生效」。根因是
     * {@code enable} 默认 false，且**用户已有的 config.yml 里就写着
     * {@code enable: false}** —— 改代码默认值对他完全无效（配置优先级更高）。
     *
     * <p>这里的策略：
     * <ul>
     *   <li>配置里<em>完全没有</em> lag_alert 段 → 补一段并开启</li>
     *   <li>配置里有该段但没有 enable 键 → 补上 enable: true</li>
     *   <li>配置里显式写了 enable: false → <b>尊重</b>（用户主动关的）</li>
     * </ul>
     * 写盘走 YamlConfig.save()（它会先备份 .bak），但**只在真的需要改时**才写。
     */
    private void ensureLagAlertSection() {
        try {
            Object whole = config.getRaw("system", null);
            Object lag = config.getRaw("system.lag_alert", null);
            boolean needWrite = false;
            if (!(whole instanceof Map)) {
                return;
            }
            if (!(lag instanceof Map)) {
                // 整段缺失 → 补默认
                config.set("system.lag_alert.enable", Boolean.TRUE);
                config.set("system.lag_alert.tps_threshold", 15.0);
                config.set("system.lag_alert.sustain_seconds", 10);
                config.set("system.lag_alert.cooldown_seconds", 300);
                needWrite = true;
            } else {
                Map<?, ?> m = (Map<?, ?>) lag;
                if (!m.containsKey("enable")) {
                    config.set("system.lag_alert.enable", Boolean.TRUE);
                    needWrite = true;
                }
            }
            if (needWrite) {
                config.save();
                LOGGER.info("[告警] 已自动补齐并开启 system.lag_alert（卡顿告警）");
            }
        } catch (Exception e) {
            LOGGER.warn("[告警] 补齐 lag_alert 配置失败: {}", e.toString());
        }
    }

    /**
     * 把条目的触发条件说成人话（给 #广播 列表 用）。 */''', "ensureLagAlertSection"),
])

print("---- done ----")
