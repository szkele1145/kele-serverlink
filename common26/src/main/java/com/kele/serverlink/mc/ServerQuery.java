package com.kele.serverlink.mc;

import com.kele.serverlink.util.Lang;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * MC 服务器查询（**不需要 RCON**）。
 *
 * <p>这是单 mod 架构的核心收益：旧 MCDR 插件查在线玩家要
 * {@code rcon_query("list")}、查 TPS 要 {@code rcon_query("tick query")}，
 * 都得开启 RCON；在**单端口的面板服**上根本没法开。
 *
 * <p>在 mod 里，这些数据都是**服务端内存里的现成对象**：
 * <ul>
 *   <li>在线玩家：{@code server.getPlayerList().getPlayers()}</li>
 *   <li>TPS：{@code server.getTickTimesNanos()}（最近 100 tick 的耗时）</li>
 * </ul>
 * 直接读，零额外依赖、零端口、零延迟。
 */
public final class ServerQuery {

    private ServerQuery() {
    }

    /** 在线玩家名列表。 */
    public static List<String> onlinePlayers(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        if (server == null) {
            return out;
        }
        try {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
        out.add(com.kele.serverlink.core.McBridge.get().profileName(p.getGameProfile()));
            }
        } catch (Exception e) {
            // 服务器正在关闭时可能抛异常
            return out;
        }
        return out;
    }

    /** 在线玩家数。 */
    public static int onlineCount(MinecraftServer server) {
        if (server == null) {
            return 0;
        }
        try {
            return server.getPlayerList().getPlayerCount();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 最大玩家数。 */
    public static int maxPlayers(MinecraftServer server) {
        if (server == null) {
            return 0;
        }
        try {
            return server.getMaxPlayers();
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * TPS 统计。
     *
     * @param server 服务器实例
     * @return 统计结果；数据不足时 {@code averageMs} 为 0
     */
    public static TickStats tickStats(MinecraftServer server) {
        if (server == null) {
            return new TickStats();
        }
        try {
            long[] times = com.kele.serverlink.core.McBridge.get().tickTimes(server);
            if (times == null || times.length == 0) {
                return new TickStats();
            }
            long sum = 0;
            int count = 0;
            for (long t : times) {
                if (t > 0) {
                    sum += t;
                    count++;
                }
            }
            if (count == 0) {
                return new TickStats();
            }
            double averageMs = (double) sum / count / 1_000_000.0;
            // 目标 20 TPS → 单 tick 预算 50ms
            double targetMs = 50.0;
            // TPS 上限是 **20**（不是 targetMs 的 50 —— 那是毫秒预算）。
            // 真机验证抓到：空转服务器 averageMs=0.36ms → 1000/0.36=2777，
            // 旧代码 min(50, 2777) 钳到 50 → 显示"TPS：50.00"（不可能的值）。
            double tpsCap = 20.0;
            double tps = averageMs <= 0 ? tpsCap : Math.min(tpsCap, 1000.0 / averageMs);
            return new TickStats(tps, averageMs, targetMs, count);
        } catch (Exception e) {
            return new TickStats();
        }
    }

    /** TPS 统计结果。 */
    public static final class TickStats {
        /** 当前 TPS（上限 20）。 */
        public final double tps;
        /** 平均每 tick 耗时（毫秒）。 */
        public final double averageMs;
        /** 目标每 tick 耗时（毫秒，20 TPS → 50ms）。 */
        public final double targetMs;
        /** 有效样本数。 */
        public final int samples;

        public TickStats() {
            this(0, 0, 50.0, 0);
        }

        public TickStats(double tps, double averageMs, double targetMs, int samples) {
            this.tps = tps;
            this.averageMs = averageMs;
            this.targetMs = targetMs;
            this.samples = samples;
        }

        /** 是否处于卡顿状态（平均耗时超过目标预算）。 */
        public boolean isLagging() {
            return samples > 0 && averageMs > targetMs;
        }

        /** 状态文字。 */
        public String status() {
            if (samples == 0) {
                return Lang.t("k.177b261f10");
            }
            return isLagging() ? Lang.t("k.f47ddfd6e8") : Lang.t("k.05ff85828f");
        }
    }
}
