# -*- coding: utf-8 -*-
"""发文件：URL 失败 → 下载到本地用 file:// 重试（external 模式）。"""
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


edit(r"onebot\OneBotClient.java", [
    ('''    @Override
    public JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("file", fileUrl);
        params.addProperty("name", fileName == null || fileName.isEmpty()
                ? "keleserverlink.jar" : fileName);
        // 上传可能慢，给 60s（默认 15s 会误判超时）
        return callAction("upload_group_file", params, 60);
    }''',
     '''    @Override
    public JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        String name = fileName == null || fileName.isEmpty()
                ? "keleserverlink.jar" : fileName;
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("file", fileUrl);
        params.addProperty("name", name);
        // 先让 OneBot 服务端去拉 URL（上传可能慢，给 60s）
        JsonObject resp = callAction("upload_group_file", params, 60);
        if (isOkResponse(resp)) {
            return resp;
        }

        // **失败 → 自己下载到本地，用 file:// 重试**。
        // 很多实现（NapCat/Lagrange）对带 302 跳转的 URL 会失败（GitHub
        // Release 正是 302 到 release-assets 域名），本地路径最可靠。
        try {
            java.nio.file.Path tmp = downloadToTemp(fileUrl, name);
            JsonObject retry = new JsonObject();
            retry.addProperty("group_id", groupId);
            retry.addProperty("file", "file://" + tmp.toAbsolutePath().toString().replace('\\\\', '/'));
            retry.addProperty("name", name);
            LOGGER.info("[OneBot] URL 上传失败，改用本地文件重试: {}", tmp);
            return callAction("upload_group_file", retry, 120);
        } catch (Exception e) {
            LOGGER.warn("[OneBot] 下载文件失败，无法用本地路径重试: {}", e.toString());
            return resp;
        }
    }

    /** OneBot 响应是否成功（ok/async 或 retcode 0/1）。 */
    private static boolean isOkResponse(JsonObject resp) {
        if (resp == null) {
            return false;
        }
        String status = resp.has("status") && !resp.get("status").isJsonNull()
                ? resp.get("status").getAsString() : "";
        int retcode = resp.has("retcode") && !resp.get("retcode").isJsonNull()
                ? resp.get("retcode").getAsInt() : -1;
        return "ok".equals(status) || retcode == 0
                || "async".equals(status) || retcode == 1;
    }

    /** 把远端文件下载到临时目录（供 file:// 上传用）。 */
    private static java.nio.file.Path downloadToTemp(String url, String name) throws Exception {
        java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
                .build();
        java.nio.file.Path dir = java.nio.file.Paths.get(
                System.getProperty("java.io.tmpdir"), "keleserverlink");
        java.nio.file.Files.createDirectories(dir);
        // 文件名去掉危险字符，防止路径穿越
        String safe = name.replaceAll("[\\\\\\\\/:*?\\"<>|]", "_");
        java.nio.file.Path out = dir.resolve(safe);
        java.net.http.HttpRequest req = java.net.http.HttpRequest
                .newBuilder(java.net.URI.create(url))
                .timeout(java.time.Duration.ofSeconds(120))
                .header("User-Agent", "keleserverlink")
                .GET()
                .build();
        java.net.http.HttpResponse<java.nio.file.Path> resp =
                http.send(req, java.net.http.HttpResponse.BodyHandlers.ofFile(out));
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("下载失败 HTTP " + resp.statusCode());
        }
        return out;
    }''', "download retry"),
])

edit(r"qq\EmbeddedGensokyo.java", [
    ('''        } catch (Exception e) {
            return failed("发送群文件失败: " + e.getMessage());
        }''',
     '''        } catch (Exception e) {
            // 官方富媒体只接受 URL（服务端去拉），不能传本地文件。
            // 失败原因要完整记录，否则用户只看到 retcode=100 无从排查。
            String why = "发送群文件失败: " + e.getMessage();
            LOGGER.warn("[内置转接器] {}（fileType=4, url={}）", why, fileUrl);
            return failed(why);
        }''', "embedded error log"),
])

print("---- download retry done ----")
