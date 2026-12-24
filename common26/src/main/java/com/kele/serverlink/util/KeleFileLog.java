package com.kele.serverlink.util;

import com.kele.serverlink.util.Lang;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 带**独立日志文件**的日志器。
 *
 * <p>为什么不用 MC 的 {@code logs/latest.log}：那个文件混着上千行原版/其他
 * mod 的输出，服主排查「QQ 为什么没连上」时要在里面翻找。这里把
 * {@code [KeleServerLink...]} 相关日志**同时**写进
 * {@code config/keleserverlink/keleserverlink.log}，和配置文件放一起，
 * 出了问题直接把这个文件发出来即可。
 *
 * <p>行为：
 * <ul>
 *   <li>同时输出到服务器控制台（委托 slf4j，保持原有日志级别与格式）</li>
 *   <li>追加写文件；超过 {@link #MAX_BYTES} 轮转为 {@code .1}（只留一份历史，
 *       避免长期运行把磁盘写满）</li>
 *   <li>文件写失败**绝不影响**主流程（吞异常：日志系统自身不该拖垮服务器）</li>
 *   <li>{@code debug} 只进控制台不进文件（默认级别下本来也不可见，
 *       写文件会让文件迅速膨胀）</li>
 * </ul>
 *
 * <p>用法与 slf4j 一致：{@code LOGGER.info("x={}", v)}。
 * 日志文件目录由 {@link #init(Path)} 在服务器启动时指定。
 */
public final class KeleFileLog {

    /** 单个日志文件上限（5MB）。 */
    private static final long MAX_BYTES = 5 * 1024 * 1024L;

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    /** 日志文件（null = 未初始化，仅输出控制台）。 */
    private static volatile Path logFile;
    private static final Object WRITE_LOCK = new Object();

    private final Logger delegate;
    private final String shortName;

    private KeleFileLog(String name) {
        this.delegate = LoggerFactory.getLogger(name);
        int slash = name.lastIndexOf('/');
        this.shortName = slash < 0 ? name : name.substring(slash + 1);
    }

    /**
     * 初始化日志目录。
     *
     * @param configDir 配置目录（日志写在其下的 {@code keleserverlink.log}）
     */
    public static void init(Path configDir) {
        try {
            if (configDir != null) {
                Files.createDirectories(configDir);
                Path file = configDir.resolve("keleserverlink.log");
                // 已初始化过（热重载/重复调用）→ 不清空，避免把本次运行的日志删掉
                if (logFile != null) {
                    return;
                }
                // **每次启动清空旧日志**：日志只反映「本次运行」，不会越积越大、
                // 也不用手动删。排查当前问题时也不会被历史内容干扰。
                // 同时清掉轮转出来的 .1（旧实现留下的）。
                try {
                    Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".1"));
                    Files.deleteIfExists(file);
                } catch (Exception ignored) {
                    // 删不掉（被占用）就追加，不影响功能
                }
                String header = Lang.t("k.aefcbd9e37") + System.lineSeparator()
                        + Lang.t("k.684e29ba3d") + LocalDateTime.now().format(TS) + System.lineSeparator()
                        + Lang.t("k.e8ef15facd") + com.kele.serverlink.system.UpdateChecker.CURRENT_VERSION
                        + System.lineSeparator()
                        + Lang.t("k.c633cf57af")
                        + System.lineSeparator()
                        + "============================" + System.lineSeparator();
                Files.write(file, header.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                logFile = file;
            }
        } catch (Exception e) {
            logFile = null;
            LoggerFactory.getLogger("KeleServerLink/Log")
                    .warn("[Kele] 无法创建日志文件目录，日志只输出到控制台: {}", e.toString());
        }
    }

    /** 取日志器（与 slf4j 的 getLogger 等价）。 */
    public static KeleFileLog get(String name) {
        return new KeleFileLog(name);
    }

    /** 当前日志文件路径（未初始化返回 null，供诊断命令展示）。 */
    public static Path file() {
        return logFile;
    }

    // ------------------------------------------------------------------ //
    // 与 slf4j 兼容的方法
    // ------------------------------------------------------------------ //

    public void debug(String format, Object... args) {
        delegate.debug(format, args);
    }

    public boolean isDebugEnabled() {
        return delegate.isDebugEnabled();
    }

    public void info(String format, Object... args) {
        delegate.info(format, args);
        write("INFO", format, args);
    }

    public void warn(String format, Object... args) {
        delegate.warn(format, args);
        write("WARN", format, args);
    }

    public void error(String format, Object... args) {
        delegate.error(format, args);
        write("ERROR", format, args);
    }

    // ------------------------------------------------------------------ //
    // 文件写入
    // ------------------------------------------------------------------ //

    private void write(String level, String format, Object[] args) {
        Path target = logFile;
        if (target == null) {
            return;
        }
        String line = "[" + LocalDateTime.now().format(TS) + "] [" + level + "] ["
                + shortName + "] " + format(format, args) + System.lineSeparator();
        synchronized (WRITE_LOCK) {
            try {
                rotateIfNeeded(target);
                Files.write(target, line.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (Exception ignored) {
                // 日志写盘失败绝不能影响主流程
            }
        }
    }

    /** 超过上限时把当前文件改名为 {@code .1}（覆盖旧的 .1），再写新文件。 */
    private static void rotateIfNeeded(Path target) throws IOException {
        if (!Files.exists(target)) {
            return;
        }
        if (Files.size(target) < MAX_BYTES) {
            return;
        }
        Path backup = target.resolveSibling(target.getFileName() + ".1");
        Files.deleteIfExists(backup);
        Files.move(target, backup);
    }

    /**
     * 极简 {@code {}} 占位符格式化（与 slf4j 语义一致）。
     *
     * <p>最后一个参数是异常时，把堆栈写成缩进行 —— 排查连接失败必须看得到
     * 真实异常类型。
     */
    private static String format(String format, Object[] args) {
        if (format == null) {
            return "";
        }
        if (args == null || args.length == 0) {
            return format;
        }
        StringBuilder sb = new StringBuilder(format.length() + 64);
        int argIndex = 0;
        int i = 0;
        while (i < format.length()) {
            if (argIndex < args.length && i + 1 < format.length()
                    && format.charAt(i) == '{' && format.charAt(i + 1) == '}') {
                sb.append(safe(args[argIndex++]));
                i += 2;
            } else {
                sb.append(format.charAt(i));
                i++;
            }
        }
        // 剩余参数（通常是 Throwable）追加到行尾
        Throwable thrown = null;
        for (; argIndex < args.length; argIndex++) {
            if (args[argIndex] instanceof Throwable) {
                thrown = (Throwable) args[argIndex];
            } else {
                sb.append(' ').append(safe(args[argIndex]));
            }
        }
        if (thrown != null) {
            sb.append(System.lineSeparator()).append(Lang.t("k.aa2fea888b"))
                    .append(thrown.getClass().getName()).append(": ").append(thrown.getMessage());
            StackTraceElement[] st = thrown.getStackTrace();
            for (int k = 0; k < Math.min(st.length, 8); k++) {
                sb.append(System.lineSeparator()).append("      at ").append(st[k]);
            }
        }
        return sb.toString();
    }

    private static String safe(Object o) {
        try {
            return String.valueOf(o);
        } catch (Exception e) {
            return Lang.t("k.119a304aa8");
        }
    }
}
