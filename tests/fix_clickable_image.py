# -*- coding: utf-8 -*-
"""图片做成可点击按钮（ClickEvent.OPEN_URL）。"""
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


# ---------- 1) ChatInjector：解析图片标记 → 可点击组件 ----------
edit(r"mc\ChatInjector.java", [
    ('''        result.append(plainText == null ? "" : plainText);
        return result;''',
     '''        result.append(renderPlain(plainText));
        return result;''', "append renderPlain"),

    ('''    /**
     * 解析颜色配置（颜色名如 {@code red}，或 {@code #RRGGBB}）。''',
     '''    /** 图片占位标记：{@code ⟦IMG⟧<url>⟦/IMG⟧}（由 KeleServerLinkMod 生成）。 */
    private static final java.util.regex.Pattern IMG_MARK =
            java.util.regex.Pattern.compile("\\u27E6IMG\\u27E7(.*?)\\u27E6/IMG\\u27E7",
                    java.util.regex.Pattern.DOTALL);

    /**
     * 把正文渲染成 Component：普通文字原样，图片标记变成**可点击**的
     * {@code [图片]}（{@link net.minecraft.network.chat.ClickEvent.Action#OPEN_URL}）。
     *
     * <p>用户要求：点一下直接打开浏览器看图。MC 客户端会先弹确认框，
     * 只对 http/https 生效。
     */
    private static net.minecraft.network.chat.MutableComponent renderPlain(String plainText) {
        net.minecraft.network.chat.MutableComponent out = Component.empty();
        if (plainText == null || plainText.isEmpty()) {
            return out;
        }
        java.util.regex.Matcher m = IMG_MARK.matcher(plainText);
        int last = 0;
        boolean found = false;
        while (m.find()) {
            found = true;
            if (m.start() > last) {
                out.append(Component.literal(plainText.substring(last, m.start())));
            }
            String url = m.group(1) == null ? "" : m.group(1).trim();
            if (url.isEmpty()) {
                out.append(Component.literal("[图片]"));
            } else {
                out.append(Component.literal("[图片]").withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.OPEN_URL, url))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent(
                                net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                                Component.literal("点击打开图片\\n" + url)))));
            }
            last = m.end();
        }
        if (!found) {
            return out.append(Component.literal(plainText));
        }
        if (last < plainText.length()) {
            out.append(Component.literal(plainText.substring(last)));
        }
        return out;
    }

    /**
     * 解析颜色配置（颜色名如 {@code red}，或 {@code #RRGGBB}）。''', "renderPlain"),
])

# ---------- 2) KeleServerLinkMod：图片输出改成标记 ----------
edit(r"KeleServerLinkMod.java", [
    # ws 路径的 appendAttachments
    ('''                if (chatImage && !url.isEmpty()) {
                    add.append("[[CICode,url=").append(url).append(",name=")
                            .append(filename.isEmpty() ? "图片" : filename).append("]]");
                } else {
                    add.append("[图片]");
                }''',
     '''                if (chatImage && !url.isEmpty()) {
                    add.append("[[CICode,url=").append(url).append(",name=")
                            .append(filename.isEmpty() ? "图片" : filename).append("]]");
                } else if (!url.isEmpty()) {
                    // 可点击标记：注入层会渲染成 [图片] 按钮，点击打开浏览器
                    add.append("\\u27E6IMG\\u27E7").append(url).append("\\u27E6/IMG\\u27E7");
                } else {
                    add.append("[图片]");
                }''', "ws attachments mark"),

    # onebot 路径 toPlainText 的 image 分支
    ('''                    } else {
                        String imgName = sanitizeImageName(s, "");
                        sb.append(imgName.isEmpty() ? "[图片]" : "[图片:" + imgName + "]");
                    }''',
     '''                    } else {
                        String imgUrl = imageSource(s);
                        if (imgUrl != null && !imgUrl.isEmpty()
                                && (imgUrl.startsWith("http://") || imgUrl.startsWith("https://"))) {
                            // 可点击标记（注入层渲染成按钮）
                            sb.append("\\u27E6IMG\\u27E7").append(imgUrl).append("\\u27E6/IMG\\u27E7");
                        } else {
                            String imgName = sanitizeImageName(s, "");
                            sb.append(imgName.isEmpty() ? "[图片]" : "[图片:" + imgName + "]");
                        }
                    }''', "onebot image mark"),
])

print("---- done ----")
