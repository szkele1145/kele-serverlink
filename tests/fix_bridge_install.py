# -*- coding: utf-8 -*-
"""#mcdr 未连通时：提示自动安装内嵌插件（二次确认）。

- 第一次 #mcdr xxx 未连通 → 回复提示 + 问是否安装
- 用户回复 #mcdr y / #mcdr install → 二次确认，解压插件到上级 plugins 目录
- 安装后提示重启 MCDR
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t

old = '''        if (!bridgeReady()) {
            reply.accept("[MCDR] 未检测到桥接插件（或插件未就绪）。\\n"
                    + "请下载 kele_bridge.mcdr 放进 MCDR 的 plugins/ 目录并重启 MCDR：\\n"
                    + "https://github.com/szkele1145/kele-serverlink/releases/latest\\n"
                    + "（不占用端口，装好后 #mcdr 会自动生效）");
            return true;
        }
        writeMcdrBridgeRequest(cmd, ctx.groupId);'''

new = '''        if (!bridgeReady()) {
            // **自动安装确认**：mod 内置了插件，可解压到 MCDR 的 plugins/
            // （服务器目录的上一级）。需要用户二次确认才执行，避免误写文件。
            if (cmd.equalsIgnoreCase("install") || cmd.equalsIgnoreCase("y")
                    || cmd.equals("安装") || cmd.equals("确认")) {
                reply.accept(installBridgePlugin());
                return true;
            }
            reply.accept("[MCDR] 桥接插件未连通，当前命令无法执行。\\n"
                    + "我可以自动把内置插件装进 MCDR 的 plugins/ 目录（服务器目录的上一级），\\n"
                    + "不占用端口。确认安装请回复：#mcdr install\\n"
                    + "（装好后需重启 MCDR 才会生效）");
            return true;
        }
        writeMcdrBridgeRequest(cmd, ctx.groupId);'''

assert old in t, "bridge not ready anchor"
t = t.replace(old, new, 1)
print("  ok: install prompt")

# 加 installBridgePlugin 方法（放在 bridgeReady 后）
anchor = '''    /** 把命令 + 群号写进桥接文件。 */'''
method = '''    /**
     * 把 jar 内置的桥接插件解压到 MCDR 的 plugins 目录（服务器目录上一级）。
     *
     * <p>路径：{@code server.getServerDirectory().getParent()/plugins/kele_mod_updater.mcdr}
     * —— MCDR 的 working_directory 是 server/，所以上一级就是 MCDR 根目录。
     *
     * <p><b>二次确认</b>由命令层保证（用户回复 #mcdr install 才调到这里）。
     * 不覆盖已存在的文件（避免升级时丢用户配置），除非文件明显是旧版。
     */
    private String installBridgePlugin() {
        java.nio.file.Path serverDir = server == null ? null : server.getServerDirectory();
        if (serverDir == null || serverDir.getParent() == null) {
            return "[MCDR] 无法确定服务器目录，自动安装失败。请手动把插件放进 MCDR 的 plugins/。";
        }
        java.nio.file.Path plugins = serverDir.getParent().resolve("plugins");
        java.nio.file.Path target = plugins.resolve("kele_mod_updater.mcdr");
        if (java.nio.file.Files.exists(target)) {
            return "[MCDR] 插件已存在：" + target.toAbsolutePath()
                    + "\\n如果是旧版，请手动删除后重启 MCDR 再执行 #mcdr install。";
        }
        String res = "/keleserverlink/internal/kele_mod_updater.mcdr";
        try (java.io.InputStream in = com.kele.serverlink.command.CommandSystem.class
                .getResourceAsStream(res)) {
            if (in == null) {
                return "[MCDR] 内置插件资源缺失，自动安装失败。";
            }
            java.nio.file.Files.createDirectories(plugins);
            java.nio.file.Files.copy(in, target,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("[MCDR] 桥接插件已安装到 {}", target.toAbsolutePath());
            return "[MCDR] 插件已安装到：\\n" + target.toAbsolutePath()
                    + "\\n请在面板重启 MCDR，然后重新发 #mcdr 命令。";
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 自动安装插件失败：{}", e.toString());
            return "[MCDR] 自动安装失败（" + e.toString()
                    + "）。\\n请手动下载 kele_mod_updater.mcdr 放进 MCDR 的 plugins/ 目录。";
        }
    }

''' + anchor
if anchor in t:
    t = t.replace(anchor, method, 1)
    print("  ok: installBridgePlugin method")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
