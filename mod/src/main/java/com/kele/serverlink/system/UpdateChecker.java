package com.kele.serverlink.system;

import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.util.KeleFileLog;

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
 * <h2>为什么不直接用 GitHub API</h2>
 * 匿名调用 {@code api.github.com} 只有 60 次/小时，很容易 403（用户实测
 * 「检查更新一直 403」）；而且部分网络环境下 API 域名会被阻断。
 *
 * <p>更稳的做法是读**网页重定向**：{@code github.com/{repo}/releases/latest}
 * 会 302 到 {@code .../releases/tag/vX.Y.Z}，跟随重定向后从最终 URL 就能
 * 取到最新 tag —— 不消耗 API 额度、不需要 token。
 *
 * <p>顺序：先网页（无限制），失败再退 API（可选 token / 镜像提额度）。
 * 两者都失败时给出可读原因，而不是抛栈。
 */
public final class UpdateChecker {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Update");

    /** 当前版本（与 build.gradle / mods.toml 保持一致，发版时一起改）。 */
    public static final String CURRENT_VERSION = "1.0.0";

    private static final String REPO = "szkele1145/kele-serverlink";
    private static final String WEB_LATEST = "https://github.com/" + REPO + "/releases/latest";
    private static final String API_LATEST =
            "https://api.github.com/repos/" + REPO + "/releases/latest";

    /** 从重定向后的 URL 里取 tag：{@code /releases/tag/v1.0.0}。 */
    private static final Pattern TAG_IN_URL = Pattern.compile("/tag/([^/?#]+)");
    /** 从 API JSON 里取 tag_name。 */
    private static final Pattern TAG_IN_JSON =
            Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");

    /** 结果。 */
    public record Result(boolean ok, String message) {
    }

    /**
     * 最新版本的资产信息（按**当前 MC 版本 + 加载器**拼出文件名）。
     *
     * @param tag     release tag（如 v1.0.0）
     * @param version 去掉 v 的版本号
     * @param name    资产文件名
     * @param url     下载直链
     */
    public record Asset(String tag, String version, String name, String url) {
    }

    /** 本 mod 的加载器标识（只有 NeoForge 版；将来加 Fabric 时按平台判断）。 */
    private static final String LOADER = "neoforge";

    /**
     * 取最新版本的资产信息，文件名按「keleserverlink-&lt;mc版本&gt;-&lt;加载器&gt;-&lt;版本&gt;.jar」
     * 拼出（与发布脚本的命名规则一致），所以能自动抓对加载器和游戏版本。
     *
     * @return 取不到（网络问题）时返回 {@code null}
     */
    public Asset latestAsset(YamlConfig config) {
        String tag = resolveLatestTag(config);
        if (tag == null || tag.isEmpty()) {
            return null;
        }
        String version = (tag.startsWith("v") || tag.startsWith("V"))
                ? tag.substring(1) : tag;
        String mc = currentMcVersion();
        String name = "keleserverlink-" + mc + "-" + LOADER + "-" + version + ".jar";
        String url = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + name;
        return new Asset(tag, version, name, url);
    }

    /**
     * **按日期**判断是否有更新（推荐，不受版本号是否重复使用影响）。
     *
     * <p>逻辑：远端资产的 {@code Last-Modified}（GitHub 上传时间）与本地
     * 构建时间（jar 内 {@code META-INF/keleserverlink-build.txt}）比较。
     * 版本号可能被重复使用（比如都叫 v1.0.0），日期不会。
     *
     * <p>拿不到发布时间时自动回退到版本号比较。
     */
    public Result checkByDate(YamlConfig config) {
        Asset asset = latestAsset(config);
        if (asset == null) {
            return new Result(false,
                    "取不到最新版本（网络无法访问 GitHub？）\n当前版本：v" + CURRENT_VERSION);
        }
        RemoteInfo remote = remoteInfo(asset.url());
        long localTime = localBuildTime();
        long localSize = localJarSize();

        String localDesc = (localTime > 0 ? formatTime(localTime) : "未知")
                + (localSize > 0 ? "，" + localSize + " 字节" : "");
        String remoteDesc = asset.tag()
                + (remote.time > 0 ? "（" + formatTime(remote.time) + " 上传）" : "")
                + (remote.size > 0 ? "，" + remote.size + " 字节" : "");

        // **大小优先**：同一次构建产出的 jar，上传时间必然晚于构建时间，
        // 用时间差判断会把「同一个文件」误看成更新（用户实测 18:44 构建 /
        // 18:45 上传，差 1 分钟）。大小一致基本就是同一个文件。
        if (localSize > 0 && remote.size > 0) {
            if (localSize == remote.size) {
                return new Result(true, "已是最新\n"
                        + "· 本地：" + localDesc + "\n"
                        + "· 远端：" + remoteDesc + "\n"
                        + "（大小相同即同一文件；远端时间晚于本地是正常的，"
                        + "上传发生在构建之后）");
            }
            return new Result(true, "发现更新（文件大小不同）\n"
                    + "· 本地：" + localDesc + "\n"
                    + "· 远端：" + remoteDesc + "\n"
                    + "发 #拉取更新 可把新文件直接发到本群");
        }

        // 拿不到大小（dev 环境 / 无 CS）→ 退回时间比较。
        // 容差 5 分钟：构建→打包→上传→GitHub 处理通常要几十秒到几分钟。
        if (remote.time > 0 && localTime > 0) {
            if (remote.time > localTime + 5 * 60_000L) {
                return new Result(true, "发现更新（远端上传时间明显更晚）\n"
                        + "· 本地：" + localDesc + "\n"
                        + "· 远端：" + remoteDesc + "\n"
                        + "发 #拉取更新 可把新文件直接发到本群");
            }
            return new Result(true, "已是最新\n"
                    + "· 本地：" + localDesc + "\n"
                    + "· 远端：" + remoteDesc + "\n"
                    + "（容差 5 分钟内视为同一文件）");
        }

        if (remote.time <= 0) {
            // 连时间都拿不到 → 回退版本号比较
            return buildResult(asset.tag());
        }
        return new Result(true, "远端最新：" + remoteDesc + "\n"
                + "本地 jar 缺少构建时间戳，无法比较");
    }

    /** 远端资产信息（上传时间 + 大小）。 */
    private record RemoteInfo(long time, long size) {
    }

    /** HEAD 请求取远端资产的 Last-Modified 与 Content-Length。 */
    private RemoteInfo remoteInfo(String url) {
        try {
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            long time = parseHttpDate(resp.headers().firstValue("last-modified").orElse(""));
            long size = resp.headers().firstValueAsLong("content-length").orElse(0L);
            return new RemoteInfo(time, size);
        } catch (Exception e) {
            LOGGER.debug("[更新检查] HEAD 失败: {}", e.toString());
            return new RemoteInfo(0, 0);
        }
    }

    /** 当前 jar 文件大小；dev 环境（类目录）或取不到返回 0。 */
    private static long localJarSize() {
        try {
            java.security.CodeSource cs = UpdateChecker.class.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) {
                return 0;
            }
            java.nio.file.Path p = java.nio.file.Paths.get(cs.getLocation().toURI());
            if (!java.nio.file.Files.isRegularFile(p)) {
                return 0;
            }
            return java.nio.file.Files.size(p);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 本地构建时间（毫秒）；取不到返回 0。 */
    private static long localBuildTime() {
        try (java.io.InputStream in = UpdateChecker.class
                .getResourceAsStream("/META-INF/keleserverlink-build.txt")) {
            if (in == null) {
                return 0;
            }
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            for (String line : text.split("\n")) {
                if (line.startsWith("buildTime=")) {
                    return Long.parseLong(line.substring("buildTime=".length()).trim());
                }
            }
        } catch (Exception ignored) {
            // 读不到就当未知
        }
        return 0;
    }

    /** 远端资产的 Last-Modified（毫秒）；取不到返回 0。 */
    private long remoteAssetTime(String url) {
        try {
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            String lm = resp.headers().firstValue("last-modified").orElse("");
            return parseHttpDate(lm);
        } catch (Exception e) {
            LOGGER.debug("[更新检查] 取 Last-Modified 失败: {}", e.toString());
            return 0;
        }
    }

    /** 解析 HTTP 日期（RFC 1123）。 */
    private static long parseHttpDate(String s) {
        if (s == null || s.isEmpty()) {
            return 0;
        }
        try {
            return java.time.ZonedDateTime
                    .parse(s, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 毫秒 → 本地时区可读时间。 */
    private static String formatTime(long millis) {
        try {
            return java.time.Instant.ofEpochMilli(millis)
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (Exception e) {
            return String.valueOf(millis);
        }
    }

    /** 当前运行的 MC 版本（取不到时回退编译目标版本）。 */
    private static String currentMcVersion() {
        try {
            String v = net.minecraft.SharedConstants.getCurrentVersion().getName();
            if (v != null && !v.isEmpty()) {
                return v;
            }
        } catch (Throwable ignored) {
            // 非预期环境，用编译目标版本兜底
        }
        return "1.21.1";
    }

    /**
     * 解析最新 tag（先网页重定向，失败再 API）。
     *
     * @return 取不到时返回 {@code null}
     */
    public String resolveLatestTag(YamlConfig config) {
        HttpClient http;
        try {
            http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
        } catch (Exception e) {
            return null;
        }
        String web = tagViaWeb(http);
        if (web != null) {
            return web;
        }
        return tagViaApi(http, config);
    }

    /** 兼容旧调用（不带配置）。 */
    public Result check() {
        return check(null);
    }

    /**
     * 同步检查。
     *
     * @param config 用于读取 {@code update.github_token} /
     *               {@code update.api_mirror}（可为 {@code null}）
     */
    public Result check(YamlConfig config) {
        HttpClient http;
        try {
            http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    // **必须跟随重定向**：默认是 NEVER，不跟随就拿不到最终 tag
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
        } catch (Exception e) {
            return new Result(false, "无法创建 HTTP 客户端：" + e.getClass().getSimpleName());
        }

        // 1) 网页重定向（不消耗 API 额度，最稳）
        String webTag = tagViaWeb(http);
        if (webTag != null) {
            return buildResult(webTag);
        }

        // 2) 回退 GitHub API（可配 token 提额度、或换镜像）
        String apiTag = tagViaApi(http, config);
        if (apiTag != null) {
            return buildResult(apiTag);
        }

        return new Result(false,
                "无法检查更新（网页与 API 都没取到版本号）。\n"
                        + "常见原因：网络无法访问 GitHub、或 API 被限流。\n"
                        + "可在配置里填 update.github_token 或 update.api_mirror 后重试。\n"
                        + "当前版本：v" + CURRENT_VERSION);
    }

    /**
     * 通过网页重定向取最新 tag。
     *
     * <p>{@code /releases/latest} 在仓库有 Release 时 302 到
     * {@code /releases/tag/<tag>}，跟随之后 {@code resp.uri()} 就是最终地址。
     * 仓库没有 Release 时会跳到 {@code /releases}（不含 /tag/）→ 返回 null。
     */
    private String tagViaWeb(HttpClient http) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(WEB_LATEST))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                    .GET()
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            String finalUrl = resp.uri().toString();
            Matcher m = TAG_IN_URL.matcher(finalUrl);
            if (m.find()) {
                String tag = m.group(1).trim();
                if (!tag.isEmpty()) {
                    LOGGER.debug("[更新检查] 网页重定向取到 tag={}", tag);
                    return tag;
                }
            }
            LOGGER.debug("[更新检查] 网页重定向未取到 tag（status={}, url={}）",
                    resp.statusCode(), finalUrl);
            return null;
        } catch (Exception e) {
            LOGGER.debug("[更新检查] 网页方式失败: {}", e.toString());
            return null;
        }
    }

    /** 回退：GitHub API（支持 token 与镜像）。 */
    private String tagViaApi(HttpClient http, YamlConfig config) {
        String token = config == null ? "" : config.getString("update.github_token", "");
        String mirror = config == null ? "" : config.getString("update.api_mirror", "");
        String base = (mirror == null || mirror.isEmpty()) ? API_LATEST : mirror;
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base))
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                    .GET();
            if (token != null && !token.isEmpty()) {
                b.header("Authorization", "token " + token.trim());
            }
            HttpResponse<String> resp = http.send(b.build(),
                    HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 403 || resp.statusCode() == 429) {
                LOGGER.debug("[更新检查] API 限流（{}），可配 update.github_token", resp.statusCode());
                return null;
            }
            if (resp.statusCode() != 200) {
                LOGGER.debug("[更新检查] API 返回 {}", resp.statusCode());
                return null;
            }
            Matcher m = TAG_IN_JSON.matcher(resp.body());
            if (!m.find()) {
                return null;
            }
            String tag = m.group(1).trim();
            LOGGER.debug("[更新检查] API 取到 tag={}", tag);
            return tag;
        } catch (Exception e) {
            LOGGER.debug("[更新检查] API 方式失败: {}", e.toString());
            return null;
        }
    }

    /** 版本比较与文案。 */
    private Result buildResult(String latest) {
        String latestNum = latest.startsWith("v") || latest.startsWith("V")
                ? latest.substring(1) : latest;
        if (latestNum.equals(CURRENT_VERSION)) {
            return new Result(true, "已是最新版本：v" + CURRENT_VERSION);
        }
        if (compare(latestNum, CURRENT_VERSION) > 0) {
            return new Result(true, "发现新版本：" + latest + "（当前 v" + CURRENT_VERSION + "）\n"
                    + "https://github.com/" + REPO + "/releases/latest");
        }
        return new Result(true, "当前版本 v" + CURRENT_VERSION + " 比远端 " + latest + " 更新");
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
