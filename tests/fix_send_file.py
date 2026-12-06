# -*- coding: utf-8 -*-
"""新增「发文件到群」：接口 + 三个实现（onebot / ws / embedded）。"""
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


# ---------- 1) 接口：加 sendGroupFile（默认不支持） ----------
edit(r"qq\QQGateway.java", [
    ('''    void sendPrivateMessage(String userId, List<Segment> segments);''',
     '''    void sendPrivateMessage(String userId, List<Segment> segments);

    /**
     * 发文件到群。
     *
     * <p>两种模式的通道不同，但语义一致：
     * <ul>
     *   <li>OneBot：{@code upload_group_file}（NapCat / Lagrange 支持 URL）</li>
     *   <li>官方：富媒体接口（先 upload 拿 file_info，再发 msg_type=7）</li>
     * </ul>
     *
     * <p>默认实现直接抛 {@link UnsupportedOperationException} —— 上层捕获后
     * 回退成「把下载链接发出来」，保证任何模式下用户都能拿到文件地址。
     *
     * @param groupId  群标识
     * @param fileUrl  文件直链（官方是让服务器去拉，所以必须是可公开访问的 URL）
     * @param fileName 展示用文件名
     * @throws QQGatewayException 发送失败
     */
    default void sendGroupFile(String groupId, String fileUrl, String fileName) {
        throw new UnsupportedOperationException("当前连接模式不支持发送文件");
    }''', "gateway method"),
])

# ---------- 2) OneBotGateway ----------
edit(r"qq\OneBotGateway.java", [
    ('''    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {''',
     '''    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        // OneBot v11 的 upload_group_file：file 可以是 URL 或本地路径
        // （NapCat / Lagrange 都支持 URL），name 是群里显示的文件名
        try {
            com.google.gson.JsonObject params = new com.google.gson.JsonObject();
            params.addProperty("group_id", groupId);
            params.addProperty("file", fileUrl);
            params.addProperty("name", fileName == null || fileName.isEmpty()
                    ? "keleserverlink.jar" : fileName);
            com.google.gson.JsonObject resp = client.callAction("upload_group_file", params);
            checkResponse(resp, "upload_group_file");
        } catch (Exception e) {
            throw new QQGatewayException("发送群文件失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {''', "onebot sendGroupFile"),
])

# ---------- 3) WsGateway ----------
edit(r"qq\WsGateway.java", [
    ('''    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {''',
     '''    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        String openid = resolveOpenid(groupId);
        try {
            // fileType=4 表示「文件」；官方服务器会去 fileUrl 拉取
            api.sendGroupMediaMessage(openid, 4, fileUrl, null, null, 1, true);
        } catch (Exception e) {
            throw new QQGatewayException("发送群文件失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {''', "ws sendGroupFile"),
])

# ---------- 4) EmbeddedGensokyo ----------
edit(r"qq\EmbeddedGensokyo.java", [
    ('''    public JsonObject sendPrivateMessage(String userId, List<Segment> segments) {''',
     '''    @Override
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

    public JsonObject sendPrivateMessage(String userId, List<Segment> segments) {''',
     "embedded sendGroupFile"),
])

print("---- gateway file support done ----")
