# -*- coding: utf-8 -*-
"""UpdateChecker：MD5 内容比较 + cache-busting，彻底解决缓存/回滚/大小问题。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"

t = io.open(P, encoding="utf-8").read()

# 找到 checkByDate 到 mark 的整段（到「当前运行的 MC 版本」注释为止）
start = t.find("    public Result checkByDate(YamlConfig config) {")
end = t.find("    /** 当前运行的 MC 版本（取不到时回退编译目标版本）。 */")
assert start > 0 and end > start, "anchors"

new_block = '''    public Result checkByDate(YamlConfig config) {
        Asset asset = latestAsset(config);
        if (asset == null) {
            return new Result(false,
                    "取不到最新版本（网络无法访问 GitHub？）\\n当前版本：v" + CURRENT_VERSION);
        }
        RemoteInfo remote = remoteInfo(asset.url());
        String localMd5 = localJarMd5();
        long localSize = localJarSize();
        long localTime = localBuildTime();

        String localDesc = (localSize > 0 ? localSize + " 字节" : "大小未知")
                + (localTime > 0 ? "，" + formatTime(localTime) + " 构建" : "");
        String remoteDesc = asset.tag()
                + (remote.size > 0 ? "，" + remote.size + " 字节" : "")
                + (remote.time > 0 ? "，" + formatTime(remote.time) + " 上传" : "");

        // **MD5 优先**：内容是否相同一目了然。
        // 大小/时间都不够看 —— 回滚会让「变得更新」误判成更新，
        // 时间又受 CDN 缓存与上传延迟影响。MD5 只认内容。
        if (localMd5 != null && remote.md5 != null) {
            if (localMd5.equals(remote.md5)) {
                return new Result(true, "已是最新（内容完全一致）\\n"
                        + "· 本地：" + localDesc + "\\n"
                        + "· 远端：" + remoteDesc);
            }
            return new Result(true, "发现更新（文件内容不同）\\n"
                    + "· 本地：" + localDesc + "\\n"
                    + "· 远端：" + remoteDesc + "\\n"
                    + "发 #拉取更新 可把新文件直接发到本群");
        }

        // 拿不到 MD5（CDN 未返回 / dev 环境）→ 退回大小
        if (localSize > 0 && remote.size > 0) {
            if (localSize == remote.size) {
                return new Result(true, "已是最新（大小一致）\\n"
                        + "· 本地：" + localDesc + "\\n"
                        + "· 远端：" + remoteDesc + "\\n"
                        + "（远端时间晚于本地是正常的：上传发生在构建之后）");
            }
            return new Result(true, "发现更新（文件大小不同）\\n"
                    + "· 本地：" + localDesc + "\\n"
                    + "· 远端：" + remoteDesc + "\\n"
                    + "发 #拉取更新 可把新文件直接发到本群");
        }

        // 再退回时间（容差 5 分钟）
        if (remote.time > 0 && localTime > 0) {
            if (remote.time > localTime + 5 * 60_000L) {
                return new Result(true, "发现更新（远端上传时间明显更晚）\\n"
                        + "· 本地：" + localDesc + "\\n"
                        + "· 远端：" + remoteDesc + "\\n"
                        + "发 #拉取更新 可把新文件直接发到本群");
            }
            return new Result(true, "已是最新\\n"
                    + "· 本地：" + localDesc + "\\n"
                    + "· 远端：" + remoteDesc + "\\n"
                    + "（容差 5 分钟内视为同一文件）");
        }

        if (remote.time <= 0 && remote.size <= 0) {
            return buildResult(asset.tag());
        }
        return new Result(true, "远端最新：" + remoteDesc + "\\n"
                + "本地 jar 缺少构建信息，无法比较");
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
            long time = parseHttpDate(resp.headers().firstValue("last-modified").orElse(""));
            long size = resp.headers().firstValueAsLong("content-length").orElse(0L);
            // Azure Blob（GitHub Release 后端）会带文件内容的 MD5（Base64）
            String md5 = resp.headers().firstValue("x-ms-blob-content-md5").orElse(null);
            return new RemoteInfo(time, size, md5);
        } catch (Exception e) {
            LOGGER.debug("[更新检查] HEAD 失败: {}", e.toString());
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
            if (cs == null || cs.getLocation() == null) {
                return null;
            }
            java.nio.file.Path p = java.nio.file.Paths.get(cs.getLocation().toURI());
            return java.nio.file.Files.isRegularFile(p) ? p : null;
        } catch (Exception e) {
            return null;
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

'''
t = t[:start] + new_block + t[end:]
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("checkByDate rewritten: MD5 + cache-busting")
