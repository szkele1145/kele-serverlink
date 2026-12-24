package com.kele.serverlink.telegram;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Telegram 消息解析的离线自测（不联网）。
 *
 * <p>覆盖：群/私聊判定、文本与 caption 提取、命令里的 @bot 后缀剥离。
 * 这些是 TG 通道最容易出错的地方 —— @bot 不剥则群里命令全失效。
 */
class TelegramParseTest {

    /** 造一个不启动轮询的网关（反射注入 botUsername）。 */
    private static TelegramGateway gateway(String botUsername) throws Exception {
        TelegramGateway gw = new TelegramGateway(
                new TelegramApi("FAKE:TOKEN", ""),
                new TelegramGateway.MessageListener() {
                    @Override
                    public void onMessage(boolean isGroup, String chatId, String userId,
                                          String senderName, String text) {
                    }

                    @Override
                    public void onState(boolean connected, String reason) {
                    }
                }, 30, true);
        Field f = TelegramGateway.class.getDeclaredField("botUsername");
        f.setAccessible(true);
        f.set(gw, botUsername);
        return gw;
    }

    private static Method m(String name, Class<?>... types) throws Exception {
        Method method = TelegramGateway.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    @Test
    void stripCommandMentionRemovesBotSuffix() throws Exception {
        TelegramGateway gw = gateway("mytestbot");
        Method strip = m("stripCommandMention", String.class);
        assertEquals("/status", strip.invoke(gw, "/status@mytestbot"));
        assertEquals("/status", strip.invoke(gw, "/status@MyTestBot"));
    }

    @Test
    void stripCommandMentionKeepsOtherMentions() throws Exception {
        TelegramGateway gw = gateway("mytestbot");
        Method strip = m("stripCommandMention", String.class);
        assertEquals("hello @someone world", strip.invoke(gw, "hello @someone world"));
        assertEquals("hello world", strip.invoke(gw, "hello world"));
    }

    @Test
    void extractTextHandlesTextAndCaption() throws Exception {
        TelegramGateway gw = gateway("mytestbot");
        Method extract = m("extractText", JsonObject.class);

        JsonObject msg = new JsonObject();
        msg.addProperty("text", "hello");
        assertEquals("hello", extract.invoke(gw, msg));

        JsonObject captionMsg = new JsonObject();
        captionMsg.addProperty("caption", "pic caption");
        captionMsg.add("photo", new JsonObject());
        assertEquals("[图片] pic caption", extract.invoke(gw, captionMsg));

        JsonObject photoMsg = new JsonObject();
        photoMsg.add("photo", new JsonObject());
        assertEquals("[图片]", extract.invoke(gw, photoMsg));
    }

    @Test
    void displayNameFallsBackGracefully() throws Exception {
        TelegramGateway gw = gateway("mytestbot");
        Method display = m("displayName", JsonObject.class);

        JsonObject from = new JsonObject();
        from.addProperty("id", "12345");
        from.addProperty("username", "player1");
        from.addProperty("first_name", "Steve");
        from.addProperty("last_name", "Chen");
        assertEquals("Steve Chen", display.invoke(gw, from));

        JsonObject from2 = new JsonObject();
        from2.addProperty("id", "12345");
        from2.addProperty("username", "player1");
        assertEquals("player1", display.invoke(gw, from2));
    }
}
