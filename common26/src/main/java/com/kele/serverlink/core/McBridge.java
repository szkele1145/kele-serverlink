package com.kele.serverlink.core;

import net.minecraft.server.MinecraftServer;

/**
 * 平台/版本差异隔离层（抽象基类：需要可变的全局 INSTANCE 字段）。
 *
 * <p>把 1.20.1 与 1.21.1 之间、以及各加载器之间不一致的 MC API 收拢到这里，
 * 上层 ServerLinkCore 只依赖这个接口 —— 三平台共享同一份业务代码。
 *
 * <p>每个平台模块提供自己的实现（通过 {@link #set(McBridge)} 在入口注入）。
 */
public abstract class McBridge {
    /** 服务端数据目录（1.20.1 返回 File，1.21.1 返回 Path，统一成 Path）。 */
    public abstract java.nio.file.Path dataDir(MinecraftServer server);

    /** 每 tick 耗时数组（纳秒）。1.20.1 是字段 tickTimes，1.21.1 是 getTickTimesNanos()。 */
    public abstract long[] tickTimes(MinecraftServer server);

    /** 当前加载器名（neoforge / forge / fabric），用于状态显示与更新检查文件名。 */
    public abstract String loader();

    /** 当前 MC 版本（如 1.20.1 / 1.21.1）。 */
    public abstract String mcVersion();

    /**
     * /kele language &lt;code&gt; 的字符串参数类型。
     *
     * <p>26.4 起命令树要序列化发给客户端，纯 Brigadier 参数类型会在
     * 服务器启动时崩溃（SerializableArgument 校验），必须用 vanilla 的
     * {@code net.minecraft.commands.arguments.StringArgument.word()}；
     * 26.1–26.3 没有这个类，用 {@code StringArgumentType.word()}。
     */
    public abstract com.mojang.brigadier.arguments.ArgumentType<String> wordArg();

    /**
     * /kele setconfig &lt;args&gt; 的贪婪字符串参数类型（含空格，路径+值）。
     *
     * <p>与 {@link #wordArg()} 同理：26.4 必须用 vanilla 的
     * {@code net.minecraft.commands.arguments.StringArgument.greedyString()}，
     * 其余平台用 {@code StringArgumentType.greedyString()}。
     */
    public com.mojang.brigadier.arguments.ArgumentType<String> greedyArg() {
        // 默认实现：Brigadier 原生（26.1–26.3 / 1.20.x 都安全）
        return com.mojang.brigadier.arguments.StringArgumentType.greedyString();
    }

    /** 从命令上下文取字符串参数值（与 {@link #wordArg()} 配对）。 */
    public abstract String getStringArg(com.mojang.brigadier.context.CommandContext<?> ctx, String name);

    /**
     * /kele 命令的权限谓词（ {@code .requires(...)} 直接引用返回值）。
     *
     * <p>26.4 起谓词会随命令树序列化，任意 lambda 启动即崩，
     * 必须用 fabric {@code PermissionPredicates.require(...)}；
     * 26.1–26.3 用普通 lambda 检查权限集即可。
     */
    public abstract java.util.function.Predicate<net.minecraft.commands.CommandSourceStack> commandPermission();

    // ---------------- 1.21.1（NeoForge）适配点 ----------------
    //
    // 以下方法在 26.x 是 GameProfile.name()（record 访问器）、
    // ClickEvent.OpenUrl(URI) 等 record 构造；1.21.1 则是
    // getName() / ClickEvent(Action, url) 老构造。差异点全收在桥里，
    // 共享业务代码零 if 分支。

    /** GameProfile 玩家名：26.x 是 record 访问器 name()，1.21.1 是 getName()。 */
    public abstract String profileName(Object profile);

    /**
     * 构造「打开链接」点击事件（图片占位 [图片] 的点击行为）。
     *
     * @param url 图片 URL
     * @return 26.x：{@code ClickEvent.OpenUrl}（record，带 URI）；
     *         1.21.1：{@code new ClickEvent(Action.OPEN_URL, url)}
     */
    public abstract net.minecraft.network.chat.ClickEvent openUrlEvent(String url);

    /**
     * 构造「悬浮显示文本」事件（图片占位的悬浮提示）。
     *
     * @param text 悬浮显示的文本
     */
    public abstract net.minecraft.network.chat.HoverEvent showTextEvent(
            net.minecraft.network.chat.Component text);

    /**
     * 服务端资源里的语言文件清单。
     *
     * <p>26.x：{@code ResourceLocation} 叫 {@code Identifier}；
     * 1.21.1 叫 {@code ResourceLocation}。返回 {@code 文件名 → 内容} 的
     * 简单映射，把资源 API 差异也一起隔掉（读取失败的单个文件跳过）。
     *
     * @param server  当前服务器
     * @param suffix  文件名后缀（如 {@code zh_cn.json}）
     * @return 命中文件的（路径字符串 → 内容）；无命中返回空表
     */
    public abstract java.util.Map<String, String> listLangResources(
            MinecraftServer server, String suffix);

    // ---- 全局实例（平台入口在初始化时注入） ----
    private static McBridge instance = null;

    public static void set(McBridge bridge) {
        instance = bridge;
    }

    public static McBridge get() {
        if (instance == null) {
            throw new IllegalStateException("McBridge 未初始化（平台入口必须先 McBridge.set）");
        }
        return instance;
    }
}
