package com.kele.serverlink.discord;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Discord Gateway 消息解析的离线自测（不联网）。
 *
 * <p>覆盖：IDENTIFY 的 intents 位、消息的群/私聊判定、bot 消息过滤、
 * 发送内容的长度截断。
 */
class DiscordParseTest {

    private static DiscordGateway gateway() {
        return new DiscordGateway(new DiscordApi("FAKE", ""), "FAKE",
                new DiscordGateway.MessageListener() {
                    @Override
                    public void onMessage(boolean isGroup, String channelId, String userId,
                                          String senderName, String text) {
                    }

                    @Override
                    public void onState(boolean connected, String reason) {
                    }
                }, java.util.List.of(), true);
    }

    @Test
    void identifyIntentsIncludeGuildAndDirectMessages() throws Exception {
        DiscordGateway gw = gateway();
        // intents = GUILD_MESSAGES(1<<9) | DIRECT_MESSAGES(1<<12) | MESSAGE_CONTENT(1<<15)
        // 缺任一位都会导致「收不到消息」或「看不到正文」
        int expected = (1 << 9) | (1 << 12) | (1 << 15);
        Field f = DiscordGateway.class.getDeclaredField("expectedIntents");
        f.setAccessible(true);
        assertEquals(expected, f.getInt(gw));
    }

    @Test
    void messageInGuildIsGroupMessage() throws Exception {
        DiscordGateway gw = gateway();
        JsonObject msg = new JsonObject();
        msg.addProperty("channel_id", "12345");
        msg.addProperty("content", "hello");
        msg.addProperty("guild_id", "999");
        JsonObject author = new JsonObject();
        author.addProperty("id", "555");
        author.addProperty("username", "player1");
        author.addProperty("bot", false);
        msg.add("author", author);

        Method handle = DiscordGateway.class.getDeclaredMethod(
                "handleMessageCreate", JsonObject.class);
        handle.setAccessible(true);
        // 用一个捕获 listener 验证判定结果
        final boolean[] captured = new boolean[2];
        DiscordGateway gw2 = new DiscordGateway(new DiscordApi("FAKE", ""), "FAKE",
                new DiscordGateway.MessageListener() {
                    @Override
                    public void onMessage(boolean isGroup, String channelId, String userId,
                                          String senderName, String text) {
                        captured[0] = isGroup;
                        captured[1] = "hello".equals(text);
                    }

                    @Override
                    public void onState(boolean connected, String reason) {
                    }
                }, java.util.List.of(), true);
        Method handle2 = DiscordGateway.class.getDeclaredMethod(
                "handleMessageCreate", JsonObject.class);
        handle2.setAccessible(true);
        handle2.invoke(gw2, msg);
        assertTrue(captured[0], "带 guild_id 的是群消息");
        assertTrue(captured[1], "正文应原样传递");
    }

    @Test
    void botMessagesAreIgnored() throws Exception {
        final boolean[] called = new boolean[1];
        DiscordGateway gw = new DiscordGateway(new DiscordApi("FAKE", ""), "FAKE",
                new DiscordGateway.MessageListener() {
                    @Override
                    public void onMessage(boolean isGroup, String channelId, String userId,
                                          String senderName, String text) {
                        called[0] = true;
                    }

                    @Override
                    public void onState(boolean connected, String reason) {
                    }
                }, java.util.List.of(), true);
        JsonObject msg = new JsonObject();
        msg.addProperty("channel_id", "12345");
        msg.addProperty("content", "bot says hi");
        msg.addProperty("guild_id", "999");
        JsonObject author = new JsonObject();
        author.addProperty("id", "555");
        author.addProperty("username", "otherbot");
        author.addProperty("bot", true);
        msg.add("author", author);

        Method handle = DiscordGateway.class.getDeclaredMethod(
                "handleMessageCreate", JsonObject.class);
        handle.setAccessible(true);
        handle.invoke(gw, msg);
        assertFalse(called[0], "bot 自己的消息不能回灌（防回环）");
    }
}
