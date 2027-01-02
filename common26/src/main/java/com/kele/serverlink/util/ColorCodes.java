package com.kele.serverlink.util;

/**
 * Minecraft 颜色/格式码处理。
 *
 * <p>{@code §} 是**可打印字符**，靠 {@code isprintable()} 拦不住。MC 客户端
 * 渲染时 {@code §a} 之类的格式码照样生效 —— 用户把 QQ 昵称改成
 * {@code §c§l管理员}，就能在聊天行显示成红色粗体的「[QQ转发]管理员:」，
 * 伪造格式、冒充管理/系统发言。
 *
 * <p>所以所有**用户可控文本**（QQ 昵称、群名片、消息正文、群名……）在进入
 * MC 渲染前都必须过这里。
 */
public final class ColorCodes {

    private ColorCodes() {
    }

    /**
     * 剥掉 MC 颜色/格式码。
     *
     * <p>只剥「§ + 合法格式字符」的组合；{@code §x} 这类非格式码保留
     * （用户可能就是想在正文里写这个符号）。
     */
    public static String strip(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                if (isFormatChar(next)) {
                    i++; // 跳过格式字符
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** 是否是合法的 MC 格式字符（0-9a-fk-or，含大小写）。 */
    public static boolean isFormatChar(char c) {
        char lower = Character.toLowerCase(c);
        return (lower >= '0' && lower <= '9')
                || (lower >= 'a' && lower <= 'f')
                || (lower >= 'k' && lower <= 'o')
                || lower == 'r';
    }

    /**
     * 剥颜色码 + 剔除控制字符（不可打印）。
     *
     * <p>用于昵称这类既要进 tellraw 文本、又要保证安全的字段。
     */
    public static String sanitizeName(String text) {
        String stripped = strip(text);
        StringBuilder sb = new StringBuilder(stripped.length());
        for (int i = 0; i < stripped.length(); i++) {
            char c = stripped.charAt(i);
            if (Character.isISOControl(c)) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /**
     * 剥掉官方消息里的表情包 XML 标签。
     *
     * <p>官方 marketface 会在 content 里塞
     * {@code <faceType=6,faceId="0",ext="base64...">} 这种标签，
     * 原样转发到游戏里就是一大串乱码（用户实测）。替换成「[表情包]」占位，
     * 其它残缺标签直接去掉。
     */
    public static String stripOfficialTags(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String s = text.replaceAll("<faceType=[^<>]*>", Lang.t("k.e3deaa051b"));
        s = s.replaceAll("<[a-zA-Z][^<>]*>", "");
        return s;
    }
}
