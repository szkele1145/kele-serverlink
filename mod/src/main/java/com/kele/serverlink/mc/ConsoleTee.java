package com.kele.serverlink.mc;

import com.kele.serverlink.util.KeleFileLog;

import java.io.PrintStream;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * 控制台输出监听：重定向 {@link System#out}，把服务器（含 MCDR）打印的
 * 每一行喂给监听器。
 *
 * <p><b>为什么需要</b>：{@code #mcdr !!klsl update} 的执行结果只在 MCDR
 * 控制台 —— 任何插件用 {@code src.reply()} 回复给伪造的 {@code <KeleBot>}
 * 控制台玩家，文本都落在控制台。mod 自己重定向 System.out 就能抓到**所有**
 * 插件的输出，不需要每个插件单独适配（用户指出的正确方案）。
 *
 * <p><b>线程安全</b>：写日志的线程不固定（MCDR 工作线程 / 服务器主线程），
 * 这里用 synchronized 保护状态字段；监听器回调在调用线程执行（轻量）。
 */
public final class ConsoleTee {

    private static final KeleFileLog LOGGER = KeleFileLog.get("ConsoleTee");
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("HH:mm:ss");

    private static volatile boolean installed;
    private static PrintStream original;

    /** 当前监听器（null = 不转发）。 */
    private static volatile Consumer<String> listener;

    private ConsoleTee() {
    }

    /**
     * 安装（幂等）：把 System.out 换成 Tee 流。
     */
    public static synchronized void install() {
        if (installed) {
            return;
        }
        original = System.out;
        PrintStream tee = new PrintStream(new TeeStream(), true, java.nio.charset.StandardCharsets.UTF_8);
        System.setOut(tee);
        installed = true;
        LOGGER.info("[控制台] 已接管 System.out（MCDR/插件输出可监听）");
    }

    /** 设置监听器（null = 停止转发，但 Tee 仍保留）。 */
    public static void setListener(Consumer<String> l) {
        listener = l;
    }

    /** 原始 System.out（少数地方需要直写时用）。 */
    public static PrintStream original() {
        return original != null ? original : System.out;
    }

    /**
     * 直写**进程裸 stdout**（绕过 NeoForge 日志包装 + ConsoleTee 的 Tee）。
     *
     * <p><b>为什么需要</b>：MCDR 的 VanillaHandler 只认精确格式
     * {@code [HH:mm:ss] [Server thread/INFO]: <Name> cmd}（行首对齐）。
     * NeoForge 会把 {@code System.out} 包装进日志系统，输出变成
     * {@code [STDOUT/]: [类:方法:行号]: [HH:mm:ss] ...} —— MCDR 解析不出
     * player，命令根本不执行（真机：日志里出现 handleMcdr 行号前缀，
     * updater 完全没反应）。
     *
     * <p>用 {@link java.io.FileDescriptor#out} 直接构造 PrintStream，
     * 写到操作系统 stdout，不带任何包装。
     */
    public static PrintStream rawOut() {
        return new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out),
                true, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static final class TeeStream extends java.io.OutputStream {
        // **按字节收集，整行一次性 UTF-8 解码**：外层 PrintStream 已用 UTF-8
        // 把 String 编码成字节，若这里逐字节 (char)(b&0xFF) 会把中文的 3~4 个
        // 字节拆成多个 Latin-1 字符 → 控制台和回显全乱码（真机抓到）。
        private final java.io.ByteArrayOutputStream buf =
                new java.io.ByteArrayOutputStream(256);

        @Override
        public void write(int b) {
            if (b == '\n') {
                flushLine();
            } else if (b != '\r') {
                buf.write(b);
                if (buf.size() > 8000) {
                    // 超长行保护：直接截断输出
                    flushLine();
                }
            }
        }

        @Override
        public void write(byte[] b, int off, int len) {
            // 逐字节委托 write(int)，由它按字节收集并识别 '\n' 换行。
            for (int i = 0; i < len; i++) {
                write(b[off + i]);
            }
        }

        @Override
        public void flush() {
            flushLine();
        }

        private void flushLine() {
            if (buf.size() == 0) {
                return;
            }
            byte[] bytes = buf.toByteArray();
            buf.reset();
            String line = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            Consumer<String> l = listener;
            if (l != null) {
                try {
                    l.accept(line);
                } catch (Exception e) {
                    // 监听器异常不影响控制台本身
                }
            }
            // 原样回写字节（不再用 println(String) 二次编码，避免换行重复）
            if (original != null) {
                original.write(bytes, 0, bytes.length);
                original.write('\n');
                original.flush();
            }
        }
    }
}
