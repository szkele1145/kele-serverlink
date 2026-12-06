package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 更新检查（原版 {@code update_checker} 的等价实现）。
 *
 * <p>查 GitHub Release 的最新 tag 与本 mod 版本比较，给管理员一个
 * 「有没有新版本」的明确答案。**只查不下载**：mod 自动替换自身风险太高，
 * 让用户自己决定何时更新。
 *
 * <p>网络失败一律返回可读原因（而不是抛异常）—— 被墙/无网的环境下
 * 这条命令应该给出「无法检查」而不是刷堆栈。
 */
public final class UpdateChecker {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Update");

    /** 当前版本（与 build.gradle / mods.toml 保持一致，发版时一起改）。 */
    public static final String CURRENT_VERSION = "1.0.18";

    private static final String API = "https://api.github.com/repos/szkele1145/kele-serverlink/releases/latest";
    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");

    /** 结果。 */
    public record Result(boolean ok, String message) {
    }

    /**
     * 同步检查（调用方在 QQ 事件线程，超时 6 秒）。
     *
     * <p>为什么同步：这是一条**用户主动触发**的命令，异步返回需要另建
     * 消息路由；6 秒内阻塞事件线程可接受（同一时间不会有别的消息洪峰）。
     */
    public Result check() {
        try {
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(4))
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(API))
                    .timeout(Duration.ofSeconds(6))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 404) {
                return new Result(false, "仓库还没有发布 Release。\n当前版本：v" + CURRENT_VERSION);
            }
            if (resp.statusCode() != 200) {
                return new Result(false, "检查失败：GitHub 返回 HTTP " + resp.statusCode());
            }
            Matcher m = TAG.matcher(resp.body());
            if (!m.find()) {
                return new Result(false, "检查失败：返回内容里没有 tag_name");
            }
            String latest = m.group(1).trim();
            String latestNum = latest.startsWith("v") ? latest.substring(1) : latest;
            if (latestNum.equals(CURRENT_VERSION)) {
                return new Result(true, "已是最新版本：v" + CURRENT_VERSION);
            }
            if (compare(latestNum, CURRENT_VERSION) > 0) {
                return new Result(true, "发现新版本：" + latest + "（当前 v" + CURRENT_VERSION + "）\n"
                        + "https://github.com/szkele1145/kele-serverlink/releases/latest");
            }
            return new Result(true, "当前版本 v" + CURRENT_VERSION + " 比远端 " + latest + " 更新");
        } catch (Exception e) {
            LOGGER.debug("[更新检查] 失败: {}", e.toString());
            return new Result(false, "无法检查更新（网络不可用或超时）：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 比较两个点分版本号。
     *
     * @return 负数 = a 旧，0 = 相同，正数 = a 新
     */
    static int compare(String a, String b) {
        String[] pa = a.split("[.\\-+]");
        String[] pb = b.split("[.\\-+]");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length ? parseInt(pa[i]) : 0;
            int vb = i < pb.length ? parseInt(pb[i]) : 0;
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            // 预发布后缀（如 rc1）按 0 处理，不比正式版新
            return 0;
        }
    }
}
