# -*- coding: utf-8 -*-
"""checkByDate：改用「大小为主 + 时间为辅」，并把依据说清楚。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"
P = R + r"\system\UpdateChecker.java"

t = io.open(P, encoding="utf-8").read()
o = t

old = '''    public Result checkByDate(YamlConfig config) {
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
    }'''

new = '''    public Result checkByDate(YamlConfig config) {
        Asset asset = latestAsset(config);
        if (asset == null) {
            return new Result(false,
                    "取不到最新版本（网络无法访问 GitHub？）\\n当前版本：v" + CURRENT_VERSION);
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
                return new Result(true, "已是最新\\n"
                        + "· 本地：" + localDesc + "\\n"
                        + "· 远端：" + remoteDesc + "\\n"
                        + "（大小相同即同一文件；远端时间晚于本地是正常的，"
                        + "上传发生在构建之后）");
            }
            return new Result(true, "发现更新（文件大小不同）\\n"
                    + "· 本地：" + localDesc + "\\n"
                    + "· 远端：" + remoteDesc + "\\n"
                    + "发 #拉取更新 可把新文件直接发到本群");
        }

        // 拿不到大小（dev 环境 / 无 CS）→ 退回时间比较。
        // 容差 5 分钟：构建→打包→上传→GitHub 处理通常要几十秒到几分钟。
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

        if (remote.time <= 0) {
            // 连时间都拿不到 → 回退版本号比较
            return buildResult(asset.tag());
        }
        return new Result(true, "远端最新：" + remoteDesc + "\\n"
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
    }'''

assert old in t, "checkByDate anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("checkByDate rewritten (size-first)")
