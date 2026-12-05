package com.kele.serverlink.ws;

/** QQ 官方 API 调用错误。 */
public class QQOfficialAPIError extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** HTTP 状态码（网络异常时为 0）。 */
    public final int status;
    /** 官方业务错误码（{@code err_code}）。 */
    public final int code;
    /** 官方错误文案。 */
    public final String apiMessage;
    /** 官方 trace id（排障时提供给官方）。 */
    public final String traceId;

    public QQOfficialAPIError(int status, int code, String message, String traceId) {
        super("[" + status + "/" + code + "] " + message
                + (traceId == null || traceId.isEmpty() ? "" : " (trace:" + traceId + ")"));
        this.status = status;
        this.code = code;
        this.apiMessage = message == null ? "" : message;
        this.traceId = traceId == null ? "" : traceId;
    }
}
