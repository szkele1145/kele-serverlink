# -*- coding: utf-8 -*-
"""桥接 + ConsoleTee 双通道回显。

QB 的 !!qb list 用 server.say() 输出到游戏（MC stdout），不走 src.reply()
→ 插件文件里只有第一句。ConsoleTee hook JVM 内部 System.out，
能抓到 say 的完整输出（面板的 [Server] 前缀是外层加的，不影响内部 hook）。

方案：
- 文件桥接：负责执行命令（console 身份，无人在线也能跑）
- ConsoleTee：捕获游戏内 say 输出 → 发群
- 文件 replies：也发群（两种来源去重：内容相同就跳过）
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) 字段
old = '''    /** 等待二次确认的安装请求（群号）；防止别的群抢先确认。 */'''
add = '''    /**
     * ConsoleTee 捕获状态（与文件桥接并存）。
     *
     * <p>文件桥接负责执行命令；QB 等插件的输出走 server.say() →
     * MC stdout → ConsoleTee（JVM 内部 hook，不受面板前缀影响）。
     */
    private volatile String consoleCaptureGroup;
    private volatile long consoleCaptureUntil;
    private final StringBuilder consoleCaptureBuf = new StringBuilder();

''' + old
if "consoleCaptureGroup" not in t:
    t = t.replace(add.split("\n")[0], add, 1) if old in t else t
    # 用正确方式：先定位 old 再插入
    if "consoleCaptureGroup" not in t:
        idx = t.find(old)
        t = t[:idx] + add + t[idx:]
    print("  ok: capture fields")

# 2) #mcdr 命令里：写 request 后开捕获窗
old2 = '''        writeMcdrBridgeRequest(cmd, ctx.groupId);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;'''
new2 = '''        writeMcdrBridgeRequest(cmd, ctx.groupId);
        // 同时开控制台捕获窗（QB 等插件用 say 输出，文件里拿不到）
        consoleCaptureGroup = ctx.groupId;
        consoleCaptureBuf.setLength(0);
        consoleCaptureUntil = System.currentTimeMillis() + 8000L;
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;'''
assert old2 in t, "mcdr anchor"
t = t.replace(old2, new2, 1)
print("  ok: start capture")

# 3) onConsoleLine + flushConsoleCapture 方法（放 pollMcdrReplies 前）
anchor = '''    public void pollMcdrReplies() {'''
methods = '''    /** ConsoleTee 回调：捕获一行控制台输出。 */
    public void onConsoleLine(String line) {
        String g = consoleCaptureGroup;
        if (g == null) {
            return;
        }
        if (System.currentTimeMillis() > consoleCaptureUntil) {
            consoleCaptureGroup = null;
            flushConsoleCapture(g);
            return;
        }
        // 过滤：自己的伪造行、心跳、纯日志噪音
        if (line.contains("KeleServerLink") || line.contains("心跳")
                || line.contains("收到帧") || line.trim().isEmpty()) {
            return;
        }
        synchronized (consoleCaptureBuf) {
            if (consoleCaptureBuf.length() < 4000) {
                consoleCaptureBuf.append(line).append('\\n');
            }
        }
    }

    /** 把捕获到的控制台输出发群。 */
    private void flushConsoleCapture(String groupId) {
        String text;
        synchronized (consoleCaptureBuf) {
            if (consoleCaptureBuf.length() == 0) {
                return;
            }
            text = consoleCaptureBuf.toString();
            consoleCaptureBuf.setLength(0);
        }
        // 去时间戳/颜色码/空行
        text = text.replaceAll("§.", "")
                .replaceAll("\\\\[\\\\d{2}:\\\\d{2}:\\\\d{2}\\\\] ", "")
                .replaceAll("\\\\[(?:Server thread|User Anticheat Thread)/[^\\\\]]+\\\\] ", "")
                .replaceAll("\\\\n{2,}", "\\n").trim();
        if (text.isEmpty()) {
            return;
        }
        final String out = "[MCDR]\\n" + text;
        final String gid = groupId;
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            if (gateway != null && gateway.isConnected()) {
                try {
                    gateway.sendGroupMessage(gid,
                            java.util.List.of(com.kele.serverlink.onebot.Segment.text(out)));
                } catch (Exception e) {
                    LOGGER.warn("[MCDR] 捕获回传失败：{}", e.toString());
                }
            }
        });
    }

''' + anchor
if anchor in t and "public void onConsoleLine" not in t:
    t = t.replace(anchor, methods, 1)
    print("  ok: capture methods")

# 4) pollMcdrReplies 开头加过期 flush
old4 = '''    public void pollMcdrReplies() {
        java.nio.file.Path f = mcdrBridgeFile;'''
new4 = '''    public void pollMcdrReplies() {
        String g = consoleCaptureGroup;
        if (g != null && System.currentTimeMillis() > consoleCaptureUntil) {
            consoleCaptureGroup = null;
            flushConsoleCapture(g);
        }
        java.nio.file.Path f = mcdrBridgeFile;'''
assert old4 in t, "poll anchor"
t = t.replace(old4, new4, 1)
print("  ok: poll flush")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
