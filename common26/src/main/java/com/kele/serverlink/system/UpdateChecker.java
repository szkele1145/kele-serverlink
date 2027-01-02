package com.kele.serverlink.system;

import com.kele.serverlink.util.Lang;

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

    /**
     * 当前版本。
     *
     * <p>直接引用 {@link com.kele.serverlink.command.CommandSystem#VERSION}，
     * 不再单独写死 —— 之前这里写死 "1.0.5"，导致发布 1.1.0-beta2 后
     * 模组自报「当前版本：1.0.5」，还会拿 1.0.5 去和远端比较，
     * 误判成「有新版可更新」（真机反馈）。
     */
    public static final String CURRENT_VERSION =
            com.kele.serverlink.command.CommandSystem.VERSION;

    private static final String REPO = "szkele1145/kele-serverlink";
    private static final String WEB_LATEST = "https://github.com/" + REPO + "/releases/latest";
    private static final String API_LATEST =
            "https://api.github.com/repos/" + REPO + "/releases/latest";

    /**
     * 网页下载镜像（与 MCDR 插件里的同一份列表）。
     *
     * <p>机房网络直连 GitHub 经常 SSL EOF / 超时，镜像能显著提高成功率。
     * 实测 gh-proxy.com 与 ghproxy.net 均可用。
     */
    private static final String[] WEB_MIRRORS = {
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
            "https://mirror.ghproxy.com/",
    };

    /** 重试次数（网络抖动很常见，单次失败就放弃会让检查几乎必然失败）。 */
    private static final int RETRY_TIMES = 3;

    /** 从重定向后的 URL 里取 tag：{@code /releases/tag/v1.0.0}。 */
    private static final Pattern TAG_IN_URL =
            Pattern.compile("/releases/tag/([A-Za-z0-9][A-Za-z0-9._+-]*)");
    /** 合法 tag（拼进下载 URL 前必须校验，防路径注入）。 */
    private static final Pattern SAFE_TAG =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]*");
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

    /** 本 mod 的加载器标识（平台入口通过 McBridge 注入：neoforge / forge / fabric）。 */
    private static String loader() {
        try {
            return com.kele.serverlink.core.McBridge.get().loader();
        } catch (Exception e) {
            return "neoforge";
        }
    }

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
        String name = "keleserverlink-" + mc + "-" + loader() + "-" + version + ".jar";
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
                    Lang.t("k.b21dac83e9") + CURRENT_VERSION);
        }
        // /latest 只返回正式版。跨版本先比较版本号，避免把旧正式版当成更新。
        // 仅同版本重发才需要比较下载文件。
        if (compare(asset.version(), CURRENT_VERSION) != 0) {
            return buildResult(asset.tag());
        }
        RemoteInfo remote = remoteInfo(asset.url());
        String localMd5 = localJarMd5();
        long localSize = localJarSize();
        long localTime = localBuildTime();

        String localDesc = (localSize > 0 ? localSize + Lang.t("k.48190c9365") : Lang.t("k.8d847d1965"))
                + (localTime > 0 ? "，" + formatTime(localTime) + Lang.t("k.7c2b8e2b46") : "");
        String remoteDesc = asset.tag()
                + (remote.size > 0 ? "，" + remote.size + Lang.t("k.48190c9365") : "")
                + (remote.time > 0 ? "，" + formatTime(remote.time) + Lang.t("k.94b8ea6809") : "");

        // **MD5 优先**：内容是否相同一目了然。
        // 大小/时间都不够看 —— 回滚会让「变得更新」误判成更新，
        // 时间又受 CDN 缓存与上传延迟影响。MD5 只认内容。
        if (localMd5 != null && remote.md5 != null) {
            if (localMd5.equals(remote.md5)) {
                return new Result(true, Lang.t("k.ed01ab702d")
                        + Lang.t("k.d8cb3597c1") + localDesc + "\n"
                        + Lang.t("k.fc30a10abc") + remoteDesc);
            }
            return new Result(true, Lang.t("k.1aa32c71ab")
                    + Lang.t("k.d8cb3597c1") + localDesc + "\n"
                    + Lang.t("k.fc30a10abc") + remoteDesc + "\n"
                    + Lang.t("k.9c88868614"));
        }

        // 拿不到 MD5（CDN 未返回 / dev 环境）→ 退回大小
        if (localSize > 0 && remote.size > 0) {
            if (localSize == remote.size) {
                return new Result(true, Lang.t("k.d5880941dc")
                        + Lang.t("k.d8cb3597c1") + localDesc + "\n"
                        + Lang.t("k.fc30a10abc") + remoteDesc + "\n"
                        + Lang.t("k.f2ea7ed5cc"));
            }
            return new Result(true, Lang.t("k.f7d67a5a69")
                    + Lang.t("k.d8cb3597c1") + localDesc + "\n"
                    + Lang.t("k.fc30a10abc") + remoteDesc + "\n"
                    + Lang.t("k.9c88868614"));
        }

        // 再退回时间（容差 5 分钟）
        if (remote.time > 0 && localTime > 0) {
            if (remote.time > localTime + 5 * 60_000L) {
                return new Result(true, Lang.t("k.9905a6b7e3")
                        + Lang.t("k.d8cb3597c1") + localDesc + "\n"
                        + Lang.t("k.fc30a10abc") + remoteDesc + "\n"
                        + Lang.t("k.9c88868614"));
            }
            return new Result(true, Lang.t("k.715933b905")
                    + Lang.t("k.d8cb3597c1") + localDesc + "\n"
                    + Lang.t("k.fc30a10abc") + remoteDesc + "\n"
                    + Lang.t("k.f19a56852b"));
        }

        if (remote.time <= 0 && remote.size <= 0) {
            return buildResult(asset.tag());
        }
        return new Result(true, Lang.t("k.856e945501") + remoteDesc + "\n"
                + Lang.t("k.96b578bb4a"));
    }

    /** 本地构建时间（毫秒，来自 jar 内 META-INF/keleserverlink-build.txt）；取不到返回 0。 */
    private static long localBuildTime() {
        try (java.io.InputStream in = UpdateChecker.class
                .getResourceAsStream("/META-INF/keleserverlink-build.txt")) {
            if (in == null) {
                return 0;
            }
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            for (String line : text.split("\\n")) {
                if (line.startsWith("buildTime=")) {
                    return Long.parseLong(line.substring("buildTime=".length()).trim());
                }
            }
        } catch (Exception ignored) {
            // 读不到就当未知
        }
        return 0;
    }

    /** 远端资产信息（上传时间 / 大小 / 内容 MD5）。 */
    private record RemoteInfo(long time, long size, String md5) {
    }

    /**
     * HEAD 请求取远端资产信息。
     *
     * <p><b>必须加 cache-busting 参数</b>：GitHub 的下载 URL 走 CDN，
     * 同名资产覆盖重传后 CDN 仍可能返回旧的 Content-Length / MD5
     * （实测：API 显示 247667，HEAD 返回缓存里的 245643，Age=434）。
     * 加一个时间戳 query 促使回源，Age 变 0、数据才准确。
     */
    private RemoteInfo remoteInfo(String url) {
        try {
            String bust = url + (url.contains("?") ? "&" : "?")
                    + "t=" + System.currentTimeMillis();
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(bust))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() != 200) {
                // 404/403 的响应头是错误页的，不能当资产信息用。
                LOGGER.debug("[更新] 远端资产 HEAD 返回 {}", resp.statusCode());
                return new RemoteInfo(0, 0, null);
            }
            long time = parseHttpDate(resp.headers().firstValue("last-modified").orElse(""));
            long size = resp.headers().firstValueAsLong("content-length").orElse(0L);
            // Azure Blob（GitHub Release 后端）会带文件内容的 MD5（Base64）
            String md5 = resp.headers().firstValue("x-ms-blob-content-md5").orElse(null);
            return new RemoteInfo(time, size, md5);
        } catch (Exception e) {
            LOGGER.debug(Lang.t("k.de3a88ff55"), e.toString());
            return new RemoteInfo(0, 0, null);
        }
    }

    /** 当前 jar 的 MD5（Base64）；dev 环境或取不到返回 null。 */
    private static String localJarMd5() {
        try {
            java.nio.file.Path p = localJarPath();
            if (p == null) {
                return null;
            }
            byte[] data = java.nio.file.Files.readAllBytes(p);
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            return java.util.Base64.getEncoder().encodeToString(md.digest(data));
        } catch (Exception e) {
            return null;
        }
    }

    /** 当前 jar 文件大小；dev 环境（类目录）或取不到返回 0。 */
    private static long localJarSize() {
        try {
            java.nio.file.Path p = localJarPath();
            return p == null ? 0 : java.nio.file.Files.size(p);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 当前运行的 jar 路径；dev 环境（类目录）返回 null。 */
    private static java.nio.file.Path localJarPath() {
        try {
            java.security.CodeSource cs = UpdateChecker.class.getProtectionDomain().getCodeSource();
            if (cs != null && cs.getLocation() != null) {
                java.net.URL loc = cs.getLocation();
                String ext = loc.toExternalForm();
                java.nio.file.Path p = null;
                if (ext.startsWith("jar:file:")) {
                    // 面板服 NeoForge classloader 常返回 jar:file:/path/to.jar!/
                    String inner = ext.substring("jar:file:".length());
                    int bang = inner.indexOf('!');
                    if (bang > 0) {
                        inner = inner.substring(0, bang);
                    }
                    p = java.nio.file.Paths.get(java.net.URI.create(inner));
                } else if ("file".equalsIgnoreCase(loc.getProtocol())) {
                    p = java.nio.file.Paths.get(loc.toURI());
                }
                if (p != null && java.nio.file.Files.isRegularFile(p)) {
                    return p;
                }
            }
        } catch (Exception ignored) {
            // 继续兜底
        }
        // **兜底 2：java.class.path**（某些面板启动器把 mod jar 放进 classpath）
        try {
            String cp = System.getProperty("java.class.path", "");
            for (String entry : cp.split(java.io.File.pathSeparator)) {
                String low = entry.toLowerCase();
                if (low.contains("keleserverlink") && low.endsWith(".jar")) {
                    java.nio.file.Path cpj = java.nio.file.Paths.get(entry);
                    if (java.nio.file.Files.isRegularFile(cpj)) {
                        return cpj;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        // **兜底：扫描 mods/ 目录**（路径优先当前工作目录，再往上找）
        try {
            java.util.List<java.nio.file.Path> roots = new java.util.ArrayList<>();
            java.nio.file.Path cwd = java.nio.file.Paths.get("").toAbsolutePath();
            roots.add(cwd);
            if (cwd.getParent() != null) {
                roots.add(cwd.getParent());
            }
            for (java.nio.file.Path root : roots) {
                java.nio.file.Path mods = root.resolve("mods");
                if (!java.nio.file.Files.isDirectory(mods)) {
                    continue;
                }
                try (java.util.stream.Stream<java.nio.file.Path> s =
                             java.nio.file.Files.list(mods)) {
                    java.util.Optional<java.nio.file.Path> hit = s
                            .filter(p -> p.getFileName().toString().toLowerCase()
                                    .startsWith("keleserverlink-")
                                    && p.getFileName().toString().toLowerCase().endsWith(".jar"))
                            .filter(java.nio.file.Files::isRegularFile)
                            .findFirst();
                    if (hit.isPresent()) {
                        return hit.get();
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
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
        // 发布包按适配模块命名。例如 26.4.1 服仍需下载 26.4 的包。
        return com.kele.serverlink.core.McBridge.get().mcVersion();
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
                    // 取 tag 只读 302 的 Location 头，**不跟随重定向**：
                    // 跟随就要下载整个 HTML 页面，机房网络下容易被 SSL 掐断。
                    .followRedirects(HttpClient.Redirect.NEVER)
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
     * @param config 用于读取 {@code system.update.github_token} /
     *               {@code system.update.api_mirror}（可为 {@code null}）
     */
    public Result check(YamlConfig config) {
        HttpClient http;
        try {
            http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    // 取 tag 只读 302 的 Location 头，**不跟随重定向**：
                    // 跟随就要下载整个 HTML 页面，机房网络下容易被 SSL 掐断
                    // （真机：302 成功、跟随重定向时 UNEXPECTED_EOF）。
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
        } catch (Exception e) {
            return new Result(false, Lang.t("k.276bb3dca7") + e.getClass().getSimpleName());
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
                Lang.t("k.15b66ddcc2")
                        + Lang.t("k.fe0a5df480")
                        + Lang.t("k.e793d3e344")
                        + Lang.t("k.1d1942813e") + CURRENT_VERSION);
    }

    /**
     * 通过网页重定向取最新 tag。
     *
     * <p>{@code /releases/latest} 在仓库有 Release 时 302 到
     * {@code /releases/tag/<tag>}。
     *
     * <p><b>只读 302 的 Location 头，不跟随重定向下载整个页面</b> ——
     * 跟随重定向意味着要下载上百 KB 的 HTML，机房网络下极易在传输中途被
     * SSL 掐断（真机：302 成功、跟随重定向时 UNEXPECTED_EOF）。只取响应头
     * 传输量从上百 KB 降到几 KB。
     *
     * <p>依次尝试官方源和镜像源，每个源内部再重试几次；全都失败才返回 null。
     */
    private String tagViaWeb(HttpClient http) {
        for (String candidate : webCandidates()) {
            for (int attempt = 1; attempt <= RETRY_TIMES; attempt++) {
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(candidate))
                            .timeout(Duration.ofSeconds(8))
                            .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                            .header("Accept", "text/html")
                            // **不跟随重定向**：只要 Location 头里的 tag。
                            .GET()
                            .build();
                    HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
                    int code = resp.statusCode();
                    // 只认重定向：404/403/200 页面里就算有 /releases/tag/
                    // 字样也不能当最新版本（旧实现不验状态码）。
                    if (code == 301 || code == 302 || code == 303
                            || code == 307 || code == 308) {
                        String location = resp.headers().firstValue("location").orElse("");
                        Matcher m = TAG_IN_URL.matcher(location);
                        if (m.find()) {
                            String tag = m.group(1).trim();
                            if (SAFE_TAG.matcher(tag).matches()) {
                                LOGGER.debug(Lang.t("k.de1a5364ae"), tag);
                                return tag;
                            }
                        }
                    }
                    LOGGER.debug(Lang.t("k.cd0c536ed2"), code, candidate);
                    break; // 源本身能连上，只是没拿到 tag —— 换下一个源
                } catch (Exception e) {
                    LOGGER.debug(Lang.t("k.7f3658635e"), candidate + ": " + e.toString());
                    if (attempt < RETRY_TIMES) {
                        try {
                            Thread.sleep(400L * attempt);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            return null;
                        }
                    }
                }
            }
        }
        return null;
    }

    /** 网页源的候选地址：官方源在前，镜像在后。 */
    private static java.util.List<String> webCandidates() {
        java.util.List<String> list = new java.util.ArrayList<>();
        list.add(WEB_LATEST);
        for (String m : WEB_MIRRORS) {
            list.add(m.endsWith("/") ? m + WEB_LATEST : m + "/" + WEB_LATEST);
        }
        return list;
    }

    /** 回退：GitHub API（支持 token 与镜像）。 */
    private String tagViaApi(HttpClient http, YamlConfig config) {
        // 模板里是 system.update.*；旧的 update.* 作为兼容回退。
        String token = config == null ? "" : config.getString("system.update.github_token", "");
        if (token == null || token.isBlank()) {
            token = config == null ? "" : config.getString("update.github_token", "");
        }
        String mirror = config == null ? "" : config.getString("system.update.api_mirror", "");
        if (mirror == null || mirror.isBlank()) {
            mirror = config == null ? "" : config.getString("update.api_mirror", "");
        }
        String base = API_LATEST;
        if (mirror != null && !mirror.isBlank()) {
            String candidate = mirror.trim();
            if (isHttpsUri(candidate)) {
                base = candidate;
            } else {
                // 非 HTTPS 镜像可被中间人伪造 tag，一律不用，退回官方源。
                LOGGER.warn("[更新] api_mirror 不是 HTTPS 地址，已忽略");
            }
        }
        String cleanToken = token == null ? "" : token.trim();
        if (!cleanToken.isEmpty()
                && cleanToken.chars().anyMatch(c -> Character.isWhitespace(c)
                        || Character.isISOControl(c))) {
            LOGGER.warn("[更新] github_token 含空白/控制字符，已忽略");
            cleanToken = "";
        }
        // token 只发给可信 HTTPS 官方 API 域名；自定义镜像即使是 HTTPS
        // 也不发，避免把 GitHub token 交给第三方镜像运营者。
        boolean sendToken = !cleanToken.isEmpty() && isTrustedApiUri(base);
        if (!cleanToken.isEmpty() && !sendToken) {
            LOGGER.debug("[更新] 当前 API 地址非官方域名，不发送 github_token");
        }
        for (int attempt = 1; attempt <= RETRY_TIMES; attempt++) {
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base))
                        .timeout(Duration.ofSeconds(8))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "keleserverlink/" + CURRENT_VERSION)
                        .GET();
                if (sendToken) {
                    b.header("Authorization", "Bearer " + cleanToken);
                }
                HttpResponse<String> resp = http.send(b.build(),
                        HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) {
                    LOGGER.debug(Lang.t("k.f690c31929"), resp.statusCode());
                    return null;
                }
                String body = resp.body() == null ? "" : resp.body();
                Matcher m = TAG_IN_JSON.matcher(body);
                if (!m.find()) {
                    return null;
                }
                String tag = m.group(1).trim();
                if (!SAFE_TAG.matcher(tag).matches()) {
                    LOGGER.debug("[更新] API 返回的 tag 不合法，已忽略");
                    return null;
                }
                LOGGER.debug(Lang.t("k.76f8fb2193"), tag);
                return tag;
            } catch (Exception e) {
                LOGGER.debug(Lang.t("k.85bc9ec01b"), e.toString());
                if (attempt < RETRY_TIMES) {
                    try {
                        Thread.sleep(400L * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isHttpsUri(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isEmpty()
                    && uri.getUserInfo() == null
                    && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (Exception e) {
            return false;
        }
    }

    /** token 只发往 GitHub 官方 API 域名。 */
    private static boolean isTrustedApiUri(String url) {
        if (!isHttpsUri(url)) {
            return false;
        }
        String host = URI.create(url).getHost();
        return "api.github.com".equalsIgnoreCase(host);
    }

    /** 版本比较与文案。 */
    private Result buildResult(String latest) {
        String latestNum = latest.startsWith("v") || latest.startsWith("V")
                ? latest.substring(1) : latest;
        if (compare(latestNum, CURRENT_VERSION) == 0) {
            return new Result(true, Lang.t("k.634537f25c") + CURRENT_VERSION);
        }
        if (compare(latestNum, CURRENT_VERSION) > 0) {
            return new Result(true, Lang.t("k.e09ecd74f9") + latest + Lang.t("k.17f9019ed1") + CURRENT_VERSION + "）\n"
                    + "https://github.com/" + REPO + "/releases/latest");
        }
        return new Result(true, Lang.t("k.2a7b86ee7c") + CURRENT_VERSION + Lang.t("k.183682e68d") + latest + Lang.t("k.ccaab83348"));
    }

    /**
     * 比较两个点分版本号。
     *
     * @return 负数 = a 旧，0 = 相同，正数 = a 新
     */
    static int compare(String a, String b) {
        Matcher left = RELEASE.matcher(a);
        Matcher right = RELEASE.matcher(b);
        if (left.matches() && right.matches()) {
            for (int i = 1; i <= 3; i++) {
                int result = Integer.compare(parseInt(left.group(i)), parseInt(right.group(i)));
                if (result != 0) return result;
            }
            int stage = Integer.compare(stage(left.group(4)), stage(right.group(4)));
            return stage != 0 ? stage : Integer.compare(parseInt(left.group(5)), parseInt(right.group(5)));
        }
        // 兼容旧的非标准标签。
        String[] pa = a.split("[.\\-+]");
        String[] pb = b.split("[.\\-+]");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int va = i < pa.length ? parseInt(pa[i]) : 0;
            int vb = i < pb.length ? parseInt(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static final Pattern RELEASE = Pattern.compile(
            "(?i)v?(\\d+)\\.(\\d+)\\.(\\d+)(?:[-.]?(alpha|beta|rc)[.-]?(\\d*))?(?:\\+.+)?");

    private static int stage(String name) {
        if (name == null) return 3;
        return switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "alpha" -> 0;
            case "beta" -> 1;
            default -> 2; // rc
        };
    }

    private static int parseInt(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
