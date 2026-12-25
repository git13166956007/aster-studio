package io.github.git13166956007.aster.agent;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;

/** User-visible failure text, including exceptions that have no detail message. */
public final class FailureMessage {
    private FailureMessage() { }

    public static String describe(Exception exception) {
        if (exception instanceof ConnectException) {
            return "无法连接服务，请检查模型地址、网络或代理配置。";
        }
        if (exception instanceof HttpTimeoutException) {
            return "请求超时，请检查网络连接或增大超时时间。";
        }
        if (exception instanceof UnknownHostException) {
            return "无法解析模型服务域名，请检查 Base URL 或网络配置。";
        }
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return "请求失败：" + exception.getClass().getSimpleName();
        }
        return message.replaceAll("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+", "Bearer [REDACTED]");
    }
}
