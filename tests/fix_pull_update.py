# -*- coding: utf-8 -*-
"""新增 #拉取更新：下载新版模组文件发到群。"""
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


# ---------- 1) UpdateChecker：暴露 resolveLatestTag + latestAsset ----------
edit(r"system\UpdateChecker.java", [
    ('''    /** 结果。 */
    public record Result(boolean ok, String message) {
    }''',
     '''    /** 结果。 */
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
    }''', "asset api"),
])

print("---- UpdateChecker done ----")
