# -*- coding: utf-8 -*-
"""把「发文件」加到 OneBotTransport 转接层（一个实现覆盖 external + embedded）。"""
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


# ---------- 1) 转接层接口 ----------
edit(r"qq\OneBotTransport.java", [
    ('''    /** 发送临时会话消息。 */
    JsonObject sendTempMessage(String groupId, String userId, List<Segment> segments);''',
     '''    /** 发送临时会话消息。 */
    JsonObject sendTempMessage(String groupId, String userId, List<Segment> segments);

    /**
     * 上传文件到群。
     *
     * <p>两个实现通道不同但语义一致：
     * <ul>
     *   <li>{@code OneBotClient}：发 onebot v11 的 {@code upload_group_file}</li>
     *   <li>{@code EmbeddedGensokyo}：走官方富媒体（upload → msg_type=7）</li>
     * </ul>
     *
     * <p>默认抛 {@link UnsupportedOperationException}，上层捕获后回退成发链接。
     *
     * @param groupId  群标识
     * @param fileUrl  文件直链
     * @param fileName 展示文件名
     */
    default JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        throw new UnsupportedOperationException("当前转接实现不支持上传群文件");
    }''', "transport method"),
])

# ---------- 2) EmbeddedGensokyo：撤掉 QQGateway 的 @Override，改实现 transport ----------
p = R + r"\qq\EmbeddedGensokyo.java"
t = io.open(p, encoding="utf-8").read()
old = '''    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        String openid = resolveOpenid(groupId);
        if (openid == null || openid.isEmpty()) {
            throw new QQGatewayException("群 " + groupId + " 未映射到官方 openid");
        }
        try {
            // fileType=4 文件；srv=1 表示由官方服务器去拉 fileUrl
            api.sendGroupMediaMessage(openid, 4, fileUrl, null, null, 1, true);
        } catch (Exception e) {
            throw new QQGatewayException("发送群文件失败: " + e.getMessage(), e);
        }
    }
'''
new = '''    /**
     * 上传文件到群（官方富媒体通道）。
     *
     * <p>EmbeddedGensokyo 实现的是 {@link OneBotTransport}（由 OneBotGateway
     * 包装），不是 QQGateway —— 所以这里返回 OneBot 风格的 JSON，而不是抛
     * 网关异常。
     */
    @Override
    public JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        String openid = resolveOpenid(groupId);
        if (openid == null || openid.isEmpty()) {
            return failed("群 " + groupId + " 未映射到官方 openid");
        }
        try {
            // fileType=4 表示「文件」；srv=1 让官方服务器去拉 fileUrl
            JsonObject resp = api.sendGroupMediaMessage(openid, 4, fileUrl,
                    null, null, 1, true);
            logResult("群文件", groupId, resp);
            return resp;
        } catch (Exception e) {
            return failed("发送群文件失败: " + e.getMessage());
        }
    }
'''
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: embedded uploadGroupFile")
else:
    print("  !! MISS: embedded block")

# ---------- 3) OneBotClient：实现 upload_group_file ----------
p2 = R + r"\onebot\OneBotClient.java"
t2 = io.open(p2, encoding="utf-8").read()
anchor = '''    public JsonObject sendPrivateMessage(String userId, List<Segment> segments) {'''
if anchor in t2 and "uploadGroupFile" not in t2:
    impl = '''    @Override
    public JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("file", fileUrl);
        params.addProperty("name", fileName == null || fileName.isEmpty()
                ? "keleserverlink.jar" : fileName);
        // 上传可能慢，给 60s（默认 15s 会误判超时）
        return callAction("upload_group_file", params, 60);
    }

'''
    t2 = t2.replace(anchor, impl + anchor, 1)
    io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)
    print("  ok: OneBotClient uploadGroupFile")
else:
    print("  !! MISS: OneBotClient anchor or already exists")

# ---------- 4) OneBotGateway：改为调 transport ----------
p3 = R + r"\qq\OneBotGateway.java"
t3 = io.open(p3, encoding="utf-8").read()
old3 = '''    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        // OneBot v11 的 upload_group_file：file 可以是 URL 或本地路径
        // （NapCat / Lagrange 都支持 URL），name 是群里显示的文件名
        try {
            com.google.gson.JsonObject params = new com.google.gson.JsonObject();
            params.addProperty("group_id", groupId);
            params.addProperty("file", fileUrl);
            params.addProperty("name", fileName == null || fileName.isEmpty()
                    ? "keleserverlink.jar" : fileName);
            com.google.gson.JsonObject resp = client.callAction("upload_group_file", params, 60);   // 上传可能慢，给 60s
            checkResponse(resp, "upload_group_file");
        } catch (Exception e) {
            throw new QQGatewayException("发送群文件失败: " + e.getMessage(), e);
        }
    }
'''
new3 = '''    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        // 走转接层：external 模式发 upload_group_file，embedded 模式走官方富媒体
        try {
            com.google.gson.JsonObject resp = client.uploadGroupFile(groupId, fileUrl, fileName);
            checkResponse(resp, "upload_group_file");
        } catch (UnsupportedOperationException e) {
            throw e;
        } catch (Exception e) {
            throw new QQGatewayException("发送群文件失败: " + e.getMessage(), e);
        }
    }
'''
if old3 in t3:
    t3 = t3.replace(old3, new3, 1)
    io.open(p3, "w", encoding="utf-8", newline="\n").write(t3)
    print("  ok: OneBotGateway delegates")
else:
    print("  !! MISS: OneBotGateway block")

print("---- transport-layer file support done ----")
