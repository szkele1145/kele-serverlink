package com.kele.serverlink.qq;

import com.kele.serverlink.util.Lang;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kele.serverlink.onebot.OneBotClient;
import com.kele.serverlink.onebot.Segment;

import java.util.ArrayList;
import java.util.List;

/**
 * OneBot v11 网关实现。
 *
 * <p>把 {@link OneBotClient} 的动作 API 适配到 {@link QQGateway} 门面。
 */
public final class OneBotGateway implements QQGateway {

    private final OneBotTransport client;

    public OneBotGateway(OneBotTransport client) {
        this.client = client;
    }

    public OneBotTransport getClient() {
        return client;
    }

    @Override
    public String type() {
        return "onebot";
    }

    @Override
    public boolean isConnected() {
        return client.isConnected();
    }

    @Override
    public boolean supportsMemberList() {
        // OneBot v11 有 get_group_member_list
        return true;
    }

    @Override
    public void sendGroupMessage(String groupId, List<Segment> segments) {
        try {
            JsonObject resp = client.sendGroupMessage(groupId, segments);
            checkResponse(resp, "send_group_msg");
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.2eeea9eb1d") + e.getMessage(), e);
        }
    }

    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        // 走转接层：external 模式发 upload_group_file，embedded 模式走官方富媒体
        try {
            com.google.gson.JsonObject resp = client.uploadGroupFile(groupId, fileUrl, fileName);
            checkResponse(resp, "upload_group_file");
        } catch (UnsupportedOperationException e) {
            throw e;
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.6f7c9a8b91") + e.getMessage(), e);
        }
    }

    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {
        try {
            JsonObject resp = client.sendPrivateMessage(userId, segments);
            checkResponse(resp, "send_private_msg");
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.044cc22c59") + e.getMessage(), e);
        }
    }

    @Override
    public List<String> getGroupMemberList(String groupId) {
        List<String> out = new ArrayList<>();
        try {
            JsonObject resp = client.getGroupMemberList(groupId);
            checkResponse(resp, "get_group_member_list");
            JsonElement data = resp.get("data");
            if (data != null && data.isJsonArray()) {
                for (JsonElement item : data.getAsJsonArray()) {
                    if (!item.isJsonObject()) {
                        continue;
                    }
                    JsonObject obj = item.getAsJsonObject();
                    if (obj.has("user_id") && !obj.get("user_id").isJsonNull()) {
                        out.add(obj.get("user_id").getAsString());
                    }
                }
            }
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.958c3c12ad") + e.getMessage(), e);
        }
        return out;
    }

    @Override
    public boolean setGroupCard(String groupId, String userId, String card) {
        try {
            JsonObject resp = client.setGroupCard(groupId, userId, card);
            checkResponse(resp, "set_group_card");
            return true;
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.34b2b912ee") + e.getMessage(), e);
        }
    }

    @Override
    public String getSelfId() {
        try {
            JsonObject resp = client.getLoginInfo();
            checkResponse(resp, "get_login_info");
            JsonElement data = resp.get("data");
            if (data != null && data.isJsonObject()) {
                JsonElement userId = data.getAsJsonObject().get("user_id");
                if (userId != null && !userId.isJsonNull()) {
                    return userId.getAsString();
                }
            }
        } catch (Exception e) {
            // 取不到不影响主流程
        }
        return "";
    }

    /**
     * 检查 OneBot 响应是否成功。
     *
     * <p>OneBot v11 的失败响应形如
     * {@code {"status":"failed","retcode":100,"message":"..."}} —— HTTP 层
     * 没有错误码，必须看 body。不检查的话，发送失败会被当成成功静默吞掉
     * （用户看到「消息没发出去」但日志说一切正常）。
     *
     * <p><b>成功判定必须包含 async</b>：OneBot v11 规范定义
     * {@code status="async"}（retcode=1）表示「已提交处理，不回传响应」——
     * 这是成功，不是失败。只认 "ok" 会把异步提交的发送误判为失败。
     */
    private static void checkResponse(JsonObject resp, String action) {
        if (resp == null) {
            throw new QQGatewayException(action + Lang.t("k.f6cc738c4d"));
        }
        String status = resp.has("status") && !resp.get("status").isJsonNull()
                ? resp.get("status").getAsString() : "";
        int retcode = resp.has("retcode") && !resp.get("retcode").isJsonNull()
                ? resp.get("retcode").getAsInt() : -1;
        // ok / retcode=0 → 成功；async / retcode=1 → 已异步提交，也算成功
        if ("ok".equals(status) || retcode == 0
                || "async".equals(status) || retcode == 1) {
            return;
        }
        // 错误原因可能在 message，也可能在 wording（内置转接器的 failed()
        // 只写 wording）—— 之前只读 message，导致真实原因被吞成空字符串，
        // 用户只看到「retcode=100」根本没法排查
        String message = "";
        for (String key : new String[]{"message", "wording", "msg"}) {
            if (resp.has(key) && !resp.get(key).isJsonNull()) {
                String v = resp.get(key).getAsString();
                if (v != null && !v.isEmpty()) {
                    message = v;
                    break;
                }
            }
        }
        if (message.isEmpty()) {
            message = resp.toString();
        }
        throw new QQGatewayException(action + Lang.t("k.fca796df33") + retcode + "): " + message);
    }
}
