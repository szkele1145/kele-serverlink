# -*- coding: utf-8 -*-
"""UpdateChecker：按日期（Last-Modified vs 构建时间）判断更新。"""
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


edit(r"system\UpdateChecker.java", [
    ('''    /** 当前运行的 MC 版本（取不到时回退编译目标版本）。 */''',
     '''    /**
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
                    "取不到最新版本（网络无法访问 GitHub？）\\n当前版本：v" + CURRENT_VERSION);
        }
        long remote = remoteAssetTime(asset.url());
        if (remote <= 0) {
            // 取不到 Last-Modified → 回退版本号比较
            return buildResult(asset.tag());
        }
        long local = localBuildTime();
        String remoteStr = formatTime(remote);
        if (local <= 0) {
            return new Result(true, "远端最新：" + asset.tag() + "（发布于 " + remoteStr + "）\\n"
                    + "本地 jar 缺少构建时间戳，无法按日期比较");
        }
        // 留 60s 容差：打包/上传有先后顺序
        if (remote > local + 60_000L) {
            return new Result(true, "发现更新（按发布日期）：\\n"
                    + "远端：" + asset.tag() + "（" + remoteStr + "）\\n"
                    + "本地：" + formatTime(local) + "\\n"
                    + "发 #拉取更新 可把新文件直接发到本群");
        }
        return new Result(true, "已是最新\\n"
                + "本地：" + formatTime(local) + "\\n"
                + "远端：" + asset.tag() + "（" + remoteStr + "）");
    }

    /** 本地构建时间（毫秒）；取不到返回 0。 */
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

    /** 当前运行的 MC 版本（取不到时回退编译目标版本）。 */''', "checkByDate"),
])

# #检查更新 改用 checkByDate
edit(r"command\CommandSystem.java", [
    ('''reply.accept(new com.kele.serverlink.system.UpdateChecker().check(config).message());''',
     '''reply.accept(new com.kele.serverlink.system.UpdateChecker()
                    .checkByDate(config).message());''', "use checkByDate"),
])

print("---- checkByDate done ----")
