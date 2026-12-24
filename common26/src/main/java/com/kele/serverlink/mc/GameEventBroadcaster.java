package com.kele.serverlink.mc;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.util.Lang;

/**
 * MC 游戏事件播报（成就 / 死亡 → QQ）。平台无关：只吃从事件里抽好的字符串。
 *
 * <p>对应旧插件的 mg_event 系统（配 {@code mc_achievement} / {@code mc_death} 开关）。
 * 各平台入口负责从自己的事件对象里取玩家名、成就标题/命名空间、死亡文本，
 * 并调用这里的方法 —— 保证三平台的播报文案完全一致。
 */
public final class GameEventBroadcaster {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/GameEvent");

    private final YamlConfig config;
    /** 播报回调（主类提供：走 notice_forward_groups）。 */
    private final Consumer<String> broadcaster;

    /** 播报回调接口（避免与 JDK Consumer 混淆，显式命名）。 */
    public interface Consumer<T> {
        void accept(T value);
    }

    public GameEventBroadcaster(YamlConfig config, Consumer<String> broadcaster) {
        this.config = config;
        this.broadcaster = broadcaster;
    }

    /**
     * 玩家获得成就。
     *
     * @param playerName 玩家名
     * @param title      成就标题（已本地化好的纯文本）
     * @param namespace  成就命名空间（minecraft 或 mod id）
     */
    public void onAdvancementData(String playerName, String title, String namespace) {
        if (!config.getBoolean("connector.minecraft.mc_achievement", true)) {
            return;
        }
        if (title == null || title.isEmpty()) {
            return; // 无展示信息的进度（配方解锁等）不播报
        }
        // 非原版成就带上 mod 标识：很多 mod 的成就名是「增强」「开始」这种
        // 短词，脱离 mod 上下文完全看不懂（用户实测：[增强] 不知道是什么）。
        String ns = namespace == null || namespace.isEmpty() ? "minecraft" : namespace;
        String suffix = "minecraft".equals(ns) ? "" : "（" + ns + "）";
        broadcast(playerName + Lang.t("k.145f4d8b80") + title + "]" + suffix);
    }

    /** 玩家死亡。 */
    public void onDeathData(String playerName, String deathMessage) {
        if (!config.getBoolean("connector.minecraft.mc_death", true)) {
            return;
        }
        String text = deathMessage == null ? "" : deathMessage;
        // 死亡消息通常已含玩家名（"Steve 被..."），整条转发
        broadcast(text.isEmpty()
                ? "[broadcast] " + playerName + Lang.t("k.020e8cdcb4")
                : text);
    }

    /** 播报到通知群（过滤假人，与进出通知同规则）。 */
    private void broadcast(String message) {
        if (broadcaster != null) {
            broadcaster.accept(message);
        }
    }
}
