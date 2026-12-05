# -*- coding: utf-8 -*-
"""修 /kele 子命令 + 版本号同步。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

# ---------- 1) 主类：补 help / reload / status 子命令 ----------
p = BASE + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
start = t.find("    private void onRegisterCommands(RegisterCommandsEvent event) {")
if start < 0:
    print("register method not found")
    raise SystemExit(1)
# 找到方法结束（配对大括号）
depth = 0
i = t.find("{", start)
k = i
while k < len(t):
    if t[k] == "{":
        depth += 1
    elif t[k] == "}":
        depth -= 1
        if depth == 0:
            break
    k += 1
end = k + 1

new_method = '''    /**
     * 注册游戏内 {@code /kele} 命令（需要 OP 权限等级 2）。
     *
     * <p>子命令：{@code help} / {@code reload} / {@code status}。
     * 早期版本只注册了根命令却提示「使用 /kele help」，用户照着敲会得到
     * 「Incorrect argument for command」（真机报错抓到）。
     */
    private void onRegisterCommands(RegisterCommandsEvent event) {
        var root = com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("kele")
                .requires(src -> src.hasPermission(2))
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "kele's ServerLink v" + com.kele.serverlink.command.CommandSystem.VERSION
                                    + " —— /kele help 查看命令"), false);
                    return 1;
                });

        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("help").executes(ctx -> {
                    String v = com.kele.serverlink.command.CommandSystem.VERSION;
                    ctx.getSource().sendSuccess(() -> Component.literal(String.join("\\n",
                            "kele's ServerLink v" + v,
                            "",
                            "/kele         显示版本",
                            "/kele help    本帮助",
                            "/kele reload  重载配置（热重载，等价于群里 #重载配置）",
                            "/kele status  连接与运行状态",
                            "",
                            "QQ 群内命令：发送 #帮助 查看")), false);
                    return 1;
                }));

        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("reload").executes(ctx -> {
                    try {
                        reloadAll();
                        ctx.getSource().sendSuccess(
                                () -> Component.literal("配置已重载"), false);
                    } catch (Exception e) {
                        ctx.getSource().sendFailure(
                                Component.literal("重载失败：" + e.getMessage()));
                    }
                    return 1;
                }));

        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("status").executes(ctx -> {
                    String msg = "连接方式：" + mode
                            + (embeddedOneBot ? "（内置官方转接器）" : "")
                            + "\\n连接状态：" + (gateway != null && gateway.isConnected()
                            ? "已连接" : "未连接")
                            + "\\n绑定玩家：" + (boundSystem == null ? 0 : boundSystem.size());
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }));

        event.getDispatcher().register(root);
    }'''

t = t[:start] + new_method + t[end:]
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("command registration rewritten")

# ---------- 2) CommandSystem：MOD_VERSION -> public VERSION，值 1.0.1 ----------
p2 = BASE + r"\command\CommandSystem.java"
t2 = io.open(p2, encoding="utf-8").read()
t2 = t2.replace(
    'private static final String MOD_VERSION = "1.0.1";',
    '/** 当前版本（与 mods.toml / build.gradle 保持一致，发版时一起改）。 */\n'
    '    public static final String VERSION = "1.0.1";')
t2 = t2.replace('MOD_VERSION', 'VERSION')
io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)
print("CommandSystem.VERSION = 1.0.1")

# ---------- 3) UpdateChecker 版本同步 ----------
p3 = BASE + r"\system\UpdateChecker.java"
t3 = io.open(p3, encoding="utf-8").read()
t3 = t3.replace(
    '/** 当前版本（与 build.gradle / mods.toml 保持一致）。 */\n    public static final String CURRENT_VERSION = "1.0.0";',
    '/** 当前版本（与 build.gradle / mods.toml 保持一致，发版时一起改）。 */\n'
    '    public static final String CURRENT_VERSION = "1.0.1";')
io.open(p3, "w", encoding="utf-8", newline="\n").write(t3)
print("UpdateChecker.CURRENT_VERSION = 1.0.1")
