package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.mc.ServerQuery;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * 定时广播 + 卡顿告警。
 *
 * <p>两项都由同一个秒级调度推进，避免开多余的线程：
 * <ul>
 *   <li><b>定时广播</b>：{@code system.announce.items} 里每项
 *       {@code {interval: 秒, message: "..."}}，按固定间隔播报到指定群；</li>
 *   <li><b>卡顿告警</b>：TPS 连续低于阈值达到判定时长后，推一条告警到
 *       管理群，并进入冷却（默认 5 分钟），避免刷屏。</li>
 * </ul>
 *
 * <p>播报目标：配置里 {@code groups} 为空时走
 * {@code notice_forward_groups → forward_group_ids → group_ids} 回退链，
 * 与其它播报一致。
 */
public final class Announcer {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Announce");

    private final YamlConfig config;
    private final Supplier<MinecraftServer> serverSupplier;
    /** 播报发送回调：(groupId, text)。 */
    private final BiConsumer<String, String> sender;

    // ---- 定时广播状态 ----
    private static final class Item {
        final String message;
        final long intervalSeconds;
        long nextDueAt;

        Item(String message, long intervalSeconds, long nextDueAt) {
            this.message = message;
            this.intervalSeconds = intervalSeconds;
            this.nextDueAt = nextDueAt;
        }
    }

    private final List<Item> items = new ArrayList<>();

    // ---- 卡顿告警状态 ----
    /** 连续低于阈值的累计秒数。 */
    private double lagAccumulated;
    /** 上次告警时间（毫秒），用于冷却。 */
    private long lastAlertAt;
    /** 最近一次告警时的 TPS（进入告警后不重复推）。 */
    private boolean alerting;
    /** 本次卡顿开始时间（毫秒）；0 表示当前没在卡。 */
    private long lagStartedAt;
    /** 本次卡顿期间的最低 TPS。 */
    private double lagMinTps = 20.0;

    public Announcer(YamlConfig config, Supplier<MinecraftServer> serverSupplier,
                     BiConsumer<String, String> sender) {
        this.config = config;
        this.serverSupplier = serverSupplier;
        this.sender = sender;
        reload();
    }

    /** 重读配置（热重载）。 */
    public void reload() {
        synchronized (items) {
            items.clear();
            Object raw = config.getRaw("system.announce.items", null);
            if (raw instanceof List) {
                long now = System.currentTimeMillis();
                for (Object o : (List<?>) raw) {
                    if (!(o instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> m = (Map<?, ?>) o;
                    Object msg = m.get("message");
                    Object iv = m.get("interval");
                    if (msg == null || String.valueOf(msg).isEmpty()) {
                        continue;
                    }
                    long interval = 600;
                    try {
                        interval = (long) Double.parseDouble(String.valueOf(iv));
                    } catch (Exception ignored) {
                        // 配置写坏用默认 10 分钟，不阻断
                    }
                    if (interval < 10) {
                        interval = 10;
                    }
                    // 首次在 interval 之后播（不要在开服瞬间刷一条）
                    items.add(new Item(String.valueOf(msg), interval, now + interval * 1000L));
                }
            }
        }
        if (config.getBoolean("system.announce.enable", false)) {
            LOGGER.info("[广播] 已加载 {} 条定时广播", items.size());
        }
    }

    /**
     * 每秒推进一次。
     *
     * <p>由主类的调度任务调用（服务器主线程之外的独立线程）——
     * TPS 只读内存、发送走网关，都不需要主线程。
     */
    public void tick() {
        tickAnnounce();
        tickLagAlert();
    }

    // ------------------------------------------------------------------ //
    // 定时广播
    // ------------------------------------------------------------------ //

    private void tickAnnounce() {
        if (!config.getBoolean("system.announce.enable", false)) {
            return;
        }
        int online = 0;
        int max = 0;
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            online = ServerQuery.onlineCount(server);
            max = ServerQuery.maxPlayers(server);
        }
        long now = System.currentTimeMillis();
        List<Item> due;
        synchronized (items) {
            due = new ArrayList<>();
            for (Item it : items) {
                if (now >= it.nextDueAt) {
                    due.add(it);
                    it.nextDueAt = now + it.intervalSeconds * 1000L;
                }
            }
        }
        for (Item it : due) {
            String text = it.message
                    .replace("{online}", String.valueOf(online))
                    .replace("{max}", String.valueOf(max));
            for (String groupId : targetGroups("system.announce.groups")) {
                try {
                    sender.accept(groupId, text);
                } catch (Exception e) {
                    LOGGER.warn("[广播] 发送到群 {} 失败: {}", groupId, e.toString());
                }
            }
        }
    }

    // ------------------------------------------------------------------ //
    // 卡顿告警
    // ------------------------------------------------------------------ //

    private void tickLagAlert() {
        if (!config.getBoolean("system.lag_alert.enable", false)) {
            return;
        }
        MinecraftServer server = serverSupplier.get();
        if (server == null) {
            return;
        }
        double threshold = config.getDouble("system.lag_alert.tps_threshold", 15.0);
        // 阈值钳制：>=20 永远不会触发，<=0 则永远触发 —— 都给安全边界
        if (threshold <= 0) {
            threshold = 1.0;
        }
        if (threshold > 20) {
            threshold = 20;
        }
        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 10);
        if (needSeconds < 1) {
            needSeconds = 1;
        }
        long cooldownMs = config.getInt("system.lag_alert.cooldown_seconds", 300) * 1000L;

        ServerQuery.TickStats stats = ServerQuery.tickStats(server);
        if (stats.samples == 0) {
            return;
        }
        boolean lagging = stats.isLagging() && stats.tps < threshold;

        if (!lagging) {
            // 恢复正常：清累计，允许下次再报
            if (alerting) {
                long lastedSec = lagStartedAt > 0
                        ? (System.currentTimeMillis() - lagStartedAt) / 1000 : 0;
                double minTps = lagMinTps;
                LOGGER.info("[告警] TPS 已恢复（{}），持续约 {}s，最低 {}",
                        String.format("%.2f", stats.tps), lastedSec,
                        String.format("%.2f", minTps));
                // **恢复后补发**：卡得最狠的时候，本模组的告警线程可能也跑不动
                // （GC/CPU 打满），那一刻发不出 QQ 消息是物理限制。恢复后补一条
                // 总结，至少让用户知道「刚才卡了多久、最低到多少」。
                if (lastedSec >= 5
                        && config.getBoolean("system.lag_alert.recover_notice", true)) {
                    String txt = String.format(
                            "服务器卡顿已恢复\n持续约 %d 秒\n最低 TPS：%.2f\n当前 TPS：%.2f",
                            lastedSec, minTps, stats.tps);
                    for (String groupId : targetGroups("system.lag_alert.groups")) {
                        try {
                            sender.accept(groupId, txt);
                        } catch (Exception e) {
                            LOGGER.warn("[告警] 恢复通知发送到群 {} 失败: {}",
                                    groupId, e.toString());
                        }
                    }
                }
            }
            lagAccumulated = 0;
            alerting = false;
            lagStartedAt = 0;
            lagMinTps = 20.0;
            return;
        }

        if (lagStartedAt == 0) {
            lagStartedAt = System.currentTimeMillis();
        }
        if (stats.tps < lagMinTps) {
            lagMinTps = stats.tps;
        }
        lagAccumulated += 1.0;
        if (lagAccumulated < needSeconds) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAlertAt < cooldownMs) {
            return;
        }
        lastAlertAt = now;
        alerting = true;
        String text = String.format(
                "【卡顿告警】TPS 低于阈值\n当前 TPS：%.2f（阈值 %.1f）\n平均每 tick：%.2f ms\n样本：%d",
                stats.tps, threshold, stats.averageMs, stats.samples);
        LOGGER.warn("[告警] TPS {} 低于阈值 {}，推送告警", String.format("%.2f", stats.tps), threshold);
        for (String groupId : targetGroups("system.lag_alert.groups")) {
            try {
                sender.accept(groupId, text);
            } catch (Exception e) {
                LOGGER.warn("[告警] 发送到群 {} 失败: {}", groupId, e.toString());
            }
        }
    }

    /** 播报目标群：配置优先，否则沿 notice 回退链。 */
    private List<String> targetGroups(String path) {
        List<String> ids = config.getIdList(path);
        if (!ids.isEmpty()) {
            return ids;
        }
        ids = config.getIdList("connector.QQ.permissions.notice_forward_groups");
        if (!ids.isEmpty()) {
            return ids;
        }
        ids = config.getIdList("connector.QQ.permissions.forward_group_ids");
        if (!ids.isEmpty()) {
            return ids;
        }
        return config.getIdList("connector.QQ.permissions.group_ids");
    }

    /** 当前已加载的广播条数（状态展示用）。 */
    public int announceCount() {
        synchronized (items) {
            return items.size();
        }
    }
}
